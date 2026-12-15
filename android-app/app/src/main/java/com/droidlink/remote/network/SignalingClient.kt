package com.droidlink.remote.network

import com.droidlink.remote.security.CryptoBox
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class BrokerPreset(val id: String, val label: String, val url: String)

class SignalingClient(
    private val onMessage: (JSONObject) -> Unit,
    private val onStatusChange: (String) -> Unit,
    private val onConnectionLost: (() -> Unit)? = null
) {
    @Volatile private var activeBrokerUrl: String = DEFAULT_BROKER
    @Volatile private var mqttClient: MqttClient? = null
    private val clientId = "dlv17_${UUID.randomUUID().toString().take(8)}"
    @Volatile private var activeTopic: String? = null
    @Volatile private var crypto: CryptoBox? = null
    @Volatile private var activeRole: String = "controller"
    @Volatile private var lastPin: String? = null
    private val closed = AtomicBoolean(false)
    @Volatile private var connecting = false
    private val frameQueued = AtomicBoolean(false)
    private val controlExecutor = Executors.newSingleThreadExecutor()
    private val frameExecutor = Executors.newSingleThreadExecutor()

    fun isConnected(): Boolean = !closed.get() && (mqttClient?.isConnected == true)

    fun reconnectIfNeeded() {
        val pin = lastPin ?: return
        if (closed.get() || connecting || isConnected()) return
        connect(pin, activeRole, activeBrokerUrl)
    }

    fun connect(roomPin: String, role: String, broker: String = DEFAULT_BROKER) {
        val cleanPin = roomPin.filter { !it.isWhitespace() }
        val cleanBroker = broker.trim().ifEmpty { DEFAULT_BROKER }
        lastPin = cleanPin
        activeRole = role
        activeBrokerUrl = cleanBroker
        closed.set(false)

        if (controlExecutor.isShutdown) return
        controlExecutor.execute {
            if (closed.get() || connecting) return@execute
            connecting = true
            closeCurrentClient(sendBye = false)
            if (closed.get()) {
                connecting = false
                return@execute
            }
            var newClient: MqttClient? = null
            try {
                onStatusChange("Sunucuya bağlanılıyor...")
                val box = CryptoBox(cleanPin)
                val topic = "droidlink/v17/room/${box.roomId}"
                crypto = box
                activeTopic = topic

                val client = MqttClient(cleanBroker, clientId, MemoryPersistence())
                newClient = client
                val options = MqttConnectOptions().apply {
                    isCleanSession = true
                    isAutomaticReconnect = true
                    connectionTimeout = 15
                    keepAliveInterval = 30
                    maxInflight = 200
                }

                client.setCallback(object : MqttCallbackExtended {
                    override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                        if (closed.get() || controlExecutor.isShutdown) return
                        controlExecutor.execute {
                            if (closed.get()) return@execute
                            try {
                                client.subscribe(topic, 1)
                                onStatusChange(
                                    if (reconnect) "Bağlantı yenilendi · Karşı cihaz bekleniyor"
                                    else "Sunucuya bağlandı · Karşı cihaz bekleniyor"
                                )
                                sendBlocking(JSONObject().apply {
                                    put("type", "peer-joined")
                                    put("role", activeRole)
                                }, qosLevel = 1)
                            } catch (e: Exception) {
                                onStatusChange("Abone olma hatası: ${e.message ?: "Bilinmiyor"}")
                            }
                        }
                    }

                    override fun connectionLost(cause: Throwable?) {
                        if (!closed.get()) {
                            onConnectionLost?.invoke()
                            onStatusChange("Ağ bekleniyor, otomatik bağlanacak...")
                        }
                    }

                    override fun messageArrived(topic: String?, message: MqttMessage?) {
                        val bytes = message?.payload ?: return
                        val box2 = crypto ?: return
                        try {
                            val json = JSONObject(String(box2.decrypt(bytes), Charsets.UTF_8))
                            if (json.optString("senderId") == clientId) return
                            onMessage(json)
                        } catch (_: Exception) {
                        }
                    }

                    override fun deliveryComplete(token: IMqttDeliveryToken?) {}
                })

                mqttClient = client
                client.connect(options)
            } catch (e: Exception) {
                mqttClient = null
                try { newClient?.close(true) } catch (_: Exception) {}
                onStatusChange("Bağlantı hatası: ${e.message ?: "Bilinmiyor"}")
            } finally {
                connecting = false
            }
        }
    }

    fun sendBlocking(payload: JSONObject, qosLevel: Int = 1): Boolean {
        if (closed.get()) return false
        val topic = activeTopic ?: return false
        val client = mqttClient ?: return false
        val box = crypto ?: return false
        return try {
            payload.put("senderId", clientId)
            val msg = MqttMessage(box.encrypt(payload.toString().toByteArray(Charsets.UTF_8))).apply {
                qos = qosLevel
            }
            if (!client.isConnected) {
                false
            } else {
                client.publish(topic, msg)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    fun sendSignal(payload: JSONObject, qosLevel: Int = 0) {
        if (closed.get()) return
        val isFrame = payload.optString("type") == "SCREEN_FRAME" || payload.optString("type") == "CAMERA_FRAME"
        if (isFrame) {
            if (frameExecutor.isShutdown || !frameQueued.compareAndSet(false, true)) return
            try {
                frameExecutor.execute {
                    try {
                        if (!closed.get()) sendBlocking(payload, qosLevel)
                    } finally {
                        frameQueued.set(false)
                    }
                }
            } catch (_: Exception) {
                frameQueued.set(false)
            }
            return
        }

        if (controlExecutor.isShutdown) return
        try {
            controlExecutor.execute {
                if (!closed.get()) sendBlocking(payload, qosLevel)
            }
        } catch (_: Exception) {
        }
    }

    fun disconnect(sendBye: Boolean = true) {
        if (!closed.compareAndSet(false, true)) return
        if (!frameExecutor.isShutdown) frameExecutor.shutdownNow()
        if (controlExecutor.isShutdown) return
        try {
            controlExecutor.execute {
                closeCurrentClient(sendBye = sendBye)
                controlExecutor.shutdown()
            }
        } catch (_: Exception) {
        }
    }

    private fun closeCurrentClient(sendBye: Boolean) {
        val old = mqttClient
        if (sendBye && old != null && old.isConnected) {
            try {
                val topic = activeTopic
                val box = crypto
                if (topic != null && box != null) {
                    val bye = JSONObject().put("type", "peer-bye").put("senderId", clientId)
                    val msg = MqttMessage(box.encrypt(bye.toString().toByteArray(Charsets.UTF_8))).apply {
                        qos = 0
                    }
                    old.publish(topic, msg)
                }
            } catch (_: Exception) {
            }
        }
        mqttClient = null
        activeTopic = null
        crypto = null
        frameQueued.set(false)
        if (old != null) {
            try {
                if (old.isConnected) old.disconnectForcibly(300, 300)
            } catch (_: Exception) {
            }
            try {
                old.close(true)
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        const val DEFAULT_BROKER = "ssl://broker.hivemq.com:8883"
        val BROKERS = listOf(
            BrokerPreset("hivemq", "HiveMQ", "ssl://broker.hivemq.com:8883"),
            BrokerPreset("emqx", "EMQX", "ssl://broker.emqx.io:8883"),
            BrokerPreset("mosquitto", "Mosquitto", "ssl://test.mosquitto.org:8883")
        )
    }
}
