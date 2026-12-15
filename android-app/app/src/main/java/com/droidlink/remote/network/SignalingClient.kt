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
    private val onConnectionLost: (() -> Unit)? = null,
    private val onConnectFailed: ((String) -> Unit)? = null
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
    @Volatile private var connectingSinceAt = 0L
    @Volatile private var disconnectedSinceAt = 0L
    private val frameQueued = AtomicBoolean(false)
    private val controlExecutor = Executors.newSingleThreadExecutor()
    private val frameExecutor = Executors.newSingleThreadExecutor()

    fun isConnected(): Boolean = !closed.get() && (mqttClient?.isConnected == true)

    fun isConnecting(): Boolean = connecting && (System.currentTimeMillis() - connectingSinceAt < 20_000L)

    fun currentBrokerUrl(): String = activeBrokerUrl

    fun disconnectedDurationMs(): Long {
        if (isConnected()) return 0L
        val since = disconnectedSinceAt
        return if (since > 0L) System.currentTimeMillis() - since else 0L
    }

    fun reconnectIfNeeded(forceRecreate: Boolean = false) {
        val pin = lastPin ?: return
        if (closed.get() || isConnected()) return
        if (isConnecting()) return

        val client = mqttClient
        if (!forceRecreate && client != null && disconnectedDurationMs() < 12_000L) {
            try {
                client.reconnect()
                return
            } catch (_: Exception) {
            }
        }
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
            if (closed.get() || isConnecting()) return@execute
            connecting = true
            connectingSinceAt = System.currentTimeMillis()
            closeCurrentClient(sendBye = false)
            if (closed.get()) {
                connecting = false
                return@execute
            }
            var newClient: MqttClient? = null
            try {
                val label = brokerLabel(cleanBroker)
                onStatusChange("$label sunucusuna bağlanılıyor...")
                val box = CryptoBox(cleanPin)
                val topic = "droidlink/v17/room/${box.roomId}"
                crypto = box
                activeTopic = topic

                val client = MqttClient(cleanBroker, clientId, MemoryPersistence())
                newClient = client
                val options = MqttConnectOptions().apply {
                    isCleanSession = true
                    isAutomaticReconnect = true
                    connectionTimeout = 12
                    keepAliveInterval = 25
                    maxInflight = 200
                }

                client.setCallback(object : MqttCallbackExtended {
                    override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                        disconnectedSinceAt = 0L
                        if (closed.get() || controlExecutor.isShutdown) return
                        controlExecutor.execute {
                            if (closed.get()) return@execute
                            var subscribed = false
                            var lastErr: Exception? = null
                            for (attempt in 1..3) {
                                try {
                                    client.subscribe(topic, 1)
                                    subscribed = true
                                    break
                                } catch (e: Exception) {
                                    lastErr = e
                                    try { Thread.sleep(250L * attempt) } catch (_: InterruptedException) { break }
                                }
                            }
                            if (subscribed) {
                                onStatusChange(
                                    if (reconnect) "$label bağlantısı yenilendi · Karşı cihaz bekleniyor"
                                    else "$label sunucusuna bağlandı · Karşı cihaz bekleniyor"
                                )
                                sendBlocking(JSONObject().apply {
                                    put("type", "peer-joined")
                                    put("role", activeRole)
                                }, qosLevel = 1)
                            } else {
                                disconnectedSinceAt = System.currentTimeMillis()
                                onStatusChange("Kanal abonelik hatası: ${lastErr?.message ?: "Bilinmiyor"}")
                                onConnectFailed?.invoke(cleanBroker)
                            }
                        }
                    }

                    override fun connectionLost(cause: Throwable?) {
                        if (!closed.get()) {
                            if (disconnectedSinceAt == 0L) {
                                disconnectedSinceAt = System.currentTimeMillis()
                            }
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
                disconnectedSinceAt = 0L
            } catch (e: Exception) {
                mqttClient = null
                if (disconnectedSinceAt == 0L) {
                    disconnectedSinceAt = System.currentTimeMillis()
                }
                try { newClient?.close(true) } catch (_: Exception) {}
                onStatusChange("Bağlantı hatası (${brokerLabel(cleanBroker)}): ${e.message ?: "Bilinmiyor"}")
                onConnectFailed?.invoke(cleanBroker)
            } finally {
                connecting = false
                connectingSinceAt = 0L
            }
        }
    }

    fun sendBlocking(payload: JSONObject, qosLevel: Int = 1): Boolean {
        if (closed.get()) return false
        val topic = activeTopic ?: return false
        val client = mqttClient ?: return false
        val box = crypto ?: return false
        return try {
            val copy = JSONObject(payload.toString())
            copy.put("senderId", clientId)
            val msg = MqttMessage(box.encrypt(copy.toString().toByteArray(Charsets.UTF_8))).apply {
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

    class BrokerProbe(
        private val brokerUrl: String,
        private val box: CryptoBox,
        private val onPeerFound: (String) -> Unit
    ) {
        private val probeId = "dlprobe_${UUID.randomUUID().toString().take(8)}"
        private val stopped = AtomicBoolean(false)
        private val found = AtomicBoolean(false)
        @Volatile private var client: MqttClient? = null
        private val exec = Executors.newSingleThreadExecutor()

        fun start() {
            if (stopped.get() || exec.isShutdown) return
            exec.execute {
                if (stopped.get()) return@execute
                var c: MqttClient? = null
                try {
                    val topic = "droidlink/v17/room/${box.roomId}"
                    c = MqttClient(brokerUrl, probeId, MemoryPersistence())
                    client = c
                    val opts = MqttConnectOptions().apply {
                        isCleanSession = true
                        isAutomaticReconnect = false
                        connectionTimeout = 6
                        keepAliveInterval = 15
                    }
                    c.setCallback(object : MqttCallbackExtended {
                        override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                            if (stopped.get()) return
                            try {
                                c.subscribe(topic, 1)
                                val join = JSONObject()
                                    .put("type", "peer-joined")
                                    .put("role", "controller")
                                    .put("senderId", probeId)
                                val ping = JSONObject()
                                    .put("type", "PING")
                                    .put("ts", System.currentTimeMillis())
                                    .put("senderId", probeId)
                                c.publish(topic, MqttMessage(box.encrypt(join.toString().toByteArray(Charsets.UTF_8))).apply { qos = 1 })
                                c.publish(topic, MqttMessage(box.encrypt(ping.toString().toByteArray(Charsets.UTF_8))).apply { qos = 0 })
                            } catch (_: Exception) {
                            }
                        }

                        override fun connectionLost(cause: Throwable?) {}

                        override fun messageArrived(topic: String?, message: MqttMessage?) {
                            if (stopped.get() || found.get()) return
                            val bytes = message?.payload ?: return
                            try {
                                val json = JSONObject(String(box.decrypt(bytes), Charsets.UTF_8))
                                val sid = json.optString("senderId")
                                val type = json.optString("type")
                                if (sid == probeId || sid.startsWith("dlprobe_")) return
                                if (type != "peer-bye" && found.compareAndSet(false, true)) {
                                    onPeerFound(brokerUrl)
                                }
                            } catch (_: Exception) {
                            }
                        }

                        override fun deliveryComplete(token: IMqttDeliveryToken?) {}
                    })
                    c.connect(opts)
                } catch (_: Exception) {
                    try { c?.close(true) } catch (_: Exception) {}
                }
            }
        }

        fun close() {
            if (!stopped.compareAndSet(false, true)) return
            exec.execute {
                val c = client
                client = null
                if (c != null) {
                    try { if (c.isConnected) c.disconnectForcibly(200, 200) } catch (_: Exception) {}
                    try { c.close(true) } catch (_: Exception) {}
                }
                exec.shutdown()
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

        fun brokerLabel(url: String): String =
            BROKERS.firstOrNull { it.url == url }?.label
                ?: url.removePrefix("ssl://").removePrefix("tcp://").substringBefore(":")

        fun nextBrokerAfter(currentUrl: String): String {
            val idx = BROKERS.indexOfFirst { it.url == currentUrl }
            return if (idx >= 0) {
                BROKERS[(idx + 1) % BROKERS.size].url
            } else {
                BROKERS.first().url
            }
        }
    }
}
