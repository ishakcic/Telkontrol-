package com.droidlink.remote.network

import com.droidlink.remote.BuildConfig
import com.droidlink.remote.security.CryptoBox
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class BrokerPreset(val id: String, val label: String, val url: String)

class SignalingClient(
    private val onMessage: (JSONObject) -> Unit,
    private val onStatusChange: (String) -> Unit,
    private val onConnectionLost: (() -> Unit)? = null,
    private val onConnectFailed: ((String) -> Unit)? = null,
    private val onLanStateChange: ((Boolean) -> Unit)? = null
) {
    @Volatile private var activeBrokerUrl: String = DEFAULT_BROKER
    @Volatile private var mqttClient: MqttClient? = null
    private val clientId = "dlv18_${UUID.randomUUID().toString().take(8)}"
    @Volatile private var pubTopic: String? = null
    @Volatile private var subTopic: String? = null
    @Volatile private var crypto: CryptoBox? = null
    @Volatile private var activeRole: String = "controller"
    @Volatile private var lastPin: String? = null
    @Volatile private var lanTransport: LanDirectTransport? = null

    private val closed = AtomicBoolean(false)
    private val generation = AtomicLong(0L)
    @Volatile private var connecting = false
    @Volatile private var connectingSinceAt = 0L
    @Volatile private var disconnectedSinceAt = 0L
    private val frameQueued = AtomicBoolean(false)
    private val controlExecutor = Executors.newSingleThreadExecutor()
    private val frameExecutor = Executors.newSingleThreadExecutor()

    fun isConnected(): Boolean = !closed.get() && ((mqttClient?.isConnected == true) || isLanConnected())

    fun isMqttConnected(): Boolean = !closed.get() && (mqttClient?.isConnected == true)

    fun isLanConnected(): Boolean = !closed.get() && (lanTransport?.isConnected() == true)

    fun isConnecting(): Boolean = connecting && (System.currentTimeMillis() - connectingSinceAt < 18_000L)

    fun currentBrokerUrl(): String = activeBrokerUrl

    fun connectionModeLabel(): String = when {
        isLanConnected() -> "LAN P2P (Doğrudan)"
        isMqttConnected() -> "${brokerLabel(activeBrokerUrl)} (Bulut)"
        else -> brokerLabel(activeBrokerUrl)
    }

    fun disconnectedDurationMs(): Long {
        if (isMqttConnected()) return 0L
        val since = disconnectedSinceAt
        return if (since > 0L) System.currentTimeMillis() - since else 0L
    }

    fun reconnectIfNeeded(forceRecreate: Boolean = false) {
        val pin = lastPin ?: return
        if (closed.get() || isMqttConnected()) return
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
        val gen = generation.incrementAndGet()

        if (controlExecutor.isShutdown) return
        controlExecutor.execute {
            if (closed.get() || gen != generation.get()) return@execute
            connecting = true
            connectingSinceAt = System.currentTimeMillis()
            closeCurrentClient(sendBye = false)
            if (closed.get() || gen != generation.get()) {
                connecting = false
                return@execute
            }
            var newClient: MqttClient? = null
            try {
                val label = brokerLabel(cleanBroker)
                onStatusChange("$label sunucusuna bağlanılıyor...")
                val box = CryptoBox(cleanPin)
                val base = "droidlink/v18/room/${box.roomId}"
                val pTopic = if (role == "target") "$base/s2c" else "$base/c2s"
                val sTopic = if (role == "target") "$base/c2s" else "$base/s2c"
                crypto = box
                pubTopic = pTopic
                subTopic = sTopic

                setupLanTransport(box, role)

                val client = MqttClient(cleanBroker, clientId, MemoryPersistence())
                newClient = client
                val lwtPayload = box.encrypt(
                    JSONObject()
                        .put("type", "peer-bye")
                        .put("role", role)
                        .put("senderId", clientId)
                        .toString()
                        .toByteArray(Charsets.UTF_8)
                )
                val options = MqttConnectOptions().apply {
                    isCleanSession = true
                    isAutomaticReconnect = true
                    connectionTimeout = 10
                    keepAliveInterval = 20
                    maxInflight = 200
                    setWill(pTopic, lwtPayload, 1, false)
                }

                client.setCallback(object : MqttCallbackExtended {
                    override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                        if (closed.get() || gen != generation.get() || controlExecutor.isShutdown) return
                        disconnectedSinceAt = 0L
                        controlExecutor.execute {
                            if (closed.get() || gen != generation.get()) return@execute
                            var subscribed = false
                            var lastErr: Exception? = null
                            for (attempt in 1..3) {
                                try {
                                    client.subscribe(sTopic, 1)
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
                                sendBlocking(buildHandshake("peer-joined", activeRole), qosLevel = 1)
                            } else {
                                disconnectedSinceAt = System.currentTimeMillis()
                                onStatusChange("Kanal abonelik hatası: ${lastErr?.message ?: "Bilinmiyor"}")
                                onConnectFailed?.invoke(cleanBroker)
                            }
                        }
                    }

                    override fun connectionLost(cause: Throwable?) {
                        if (!closed.get() && gen == generation.get()) {
                            if (disconnectedSinceAt == 0L) {
                                disconnectedSinceAt = System.currentTimeMillis()
                            }
                            if (!isLanConnected()) {
                                onConnectionLost?.invoke()
                                onStatusChange("Ağ bekleniyor, otomatik bağlanacak...")
                            }
                        }
                    }

                    override fun messageArrived(topic: String?, message: MqttMessage?) {
                        if (closed.get() || gen != generation.get()) return
                        val bytes = message?.payload ?: return
                        val box2 = crypto ?: return
                        try {
                            val json = JSONObject(String(box2.decrypt(bytes), Charsets.UTF_8))
                            if (json.optString("senderId") == clientId) return
                            handleIncomingPacket(json)
                        } catch (_: Exception) {
                        }
                    }

                    override fun deliveryComplete(token: IMqttDeliveryToken?) {}
                })

                mqttClient = client
                client.connect(options)
                disconnectedSinceAt = 0L
            } catch (e: Exception) {
                if (gen == generation.get()) {
                    mqttClient = null
                    if (disconnectedSinceAt == 0L) {
                        disconnectedSinceAt = System.currentTimeMillis()
                    }
                    try { newClient?.close(true) } catch (_: Exception) {}
                    if (!isLanConnected()) {
                        onStatusChange("Bağlantı hatası (${brokerLabel(cleanBroker)}): ${e.message ?: "Bilinmiyor"}")
                        onConnectFailed?.invoke(cleanBroker)
                    }
                } else {
                    try { newClient?.close(true) } catch (_: Exception) {}
                }
            } finally {
                if (gen == generation.get()) {
                    connecting = false
                    connectingSinceAt = 0L
                }
            }
        }
    }

    private fun setupLanTransport(box: CryptoBox, role: String) {
        try { lanTransport?.close() } catch (_: Exception) {}
        val lan = LanDirectTransport(
            box = box,
            onMessage = { json -> handleIncomingPacket(json) },
            onStateChange = { connected, peerIp ->
                onLanStateChange?.invoke(connected)
                if (connected) {
                    onStatusChange("LAN P2P doğrudan bağlantı aktif (${peerIp ?: "Yerel Ağ"})")
                } else if (isMqttConnected()) {
                    onStatusChange("${brokerLabel(activeBrokerUrl)} (Bulut) kanalına geçildi")
                }
            }
        )
        lanTransport = lan
        if (role == "target") {
            lan.startServer()
        }
    }

    private fun handleIncomingPacket(json: JSONObject) {
        if (activeRole == "controller") {
            val port = json.optInt("lanPort", 0)
            val ipsArr = json.optJSONArray("lanIps")
            if (port > 0 && ipsArr != null && ipsArr.length() > 0 && !isLanConnected()) {
                val ips = buildList {
                    for (i in 0 until ipsArr.length()) {
                        val ip = ipsArr.optString(i).trim()
                        if (ip.isNotEmpty()) add(ip)
                    }
                }
                if (ips.isNotEmpty()) {
                    lanTransport?.connectToPeer(ips, port)
                }
            }
        }
        onMessage(json)
    }

    private fun attachLanMetadata(obj: JSONObject) {
        obj.put("appVersion", BuildConfig.VERSION_NAME)
        obj.put("proto", PROTOCOL_VERSION)
        if (activeRole == "target") {
            val port = lanTransport?.localPort ?: 0
            if (port > 0) {
                obj.put("lanPort", port)
                obj.put("lanIps", LanDirectTransport.getLocalIpv4Addresses())
            }
        }
    }

    private fun buildHandshake(type: String, role: String): JSONObject =
        JSONObject().apply {
            put("type", type)
            put("role", role)
            attachLanMetadata(this)
        }

    fun sendBlocking(payload: JSONObject, qosLevel: Int = 1): Boolean {
        if (closed.get()) return false
        val copy = JSONObject(payload.toString())
        copy.put("senderId", clientId)
        val t = copy.optString("type")
        if (t == "peer-joined" || t == "peer-ack" || t == "PONG") {
            attachLanMetadata(copy)
        }

        // Önce LAN P2P bağlantısı varsa doğrudan yerel ağdan gönder
        val lan = lanTransport
        if (lan != null && lan.isConnected()) {
            if (lan.sendBlocking(copy)) {
                return true
            }
        }

        val topic = pubTopic ?: return false
        val client = mqttClient ?: return false
        val box = crypto ?: return false
        return try {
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
        val type = payload.optString("type")
        val isFrame = type == "SCREEN_FRAME" || type == "CAMERA_FRAME"

        // LAN P2P aktifse doğrudan LAN üzerinden gönder
        val lan = lanTransport
        if (lan != null && lan.isConnected()) {
            val copy = JSONObject(payload.toString())
            copy.put("senderId", clientId)
            if (type == "peer-joined" || type == "peer-ack" || type == "PONG") {
                attachLanMetadata(copy)
            }
            lan.sendAsync(copy, isFrame)
            return
        }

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
        generation.incrementAndGet()
        if (!frameExecutor.isShutdown) frameExecutor.shutdownNow()
        if (sendBye && isLanConnected()) {
            try {
                lanTransport?.sendBlocking(JSONObject().put("type", "peer-bye").put("senderId", clientId))
            } catch (_: Exception) {}
        }
        try { lanTransport?.close() } catch (_: Exception) {}
        lanTransport = null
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
                val topic = pubTopic
                val box = crypto
                if (topic != null && box != null) {
                    val bye = JSONObject().put("type", "peer-bye").put("senderId", clientId)
                    val msg = MqttMessage(box.encrypt(bye.toString().toByteArray(Charsets.UTF_8))).apply {
                        qos = 1
                    }
                    old.publish(topic, msg)
                }
            } catch (_: Exception) {
            }
        }
        mqttClient = null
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
                    val base = "droidlink/v18/room/${box.roomId}"
                    val c2sTopic = "$base/c2s"
                    val s2cTopic = "$base/s2c"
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
                                c.subscribe(s2cTopic, 1)
                                val join = JSONObject()
                                    .put("type", "peer-joined")
                                    .put("role", "controller")
                                    .put("appVersion", BuildConfig.VERSION_NAME)
                                    .put("proto", PROTOCOL_VERSION)
                                    .put("senderId", probeId)
                                val ping = JSONObject()
                                    .put("type", "PING")
                                    .put("ts", System.currentTimeMillis())
                                    .put("senderId", probeId)
                                c.publish(c2sTopic, MqttMessage(box.encrypt(join.toString().toByteArray(Charsets.UTF_8))).apply { qos = 1 })
                                c.publish(c2sTopic, MqttMessage(box.encrypt(ping.toString().toByteArray(Charsets.UTF_8))).apply { qos = 0 })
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
        const val PROTOCOL_VERSION = 18
        const val DEFAULT_BROKER = "ssl://broker.hivemq.com:8883"
        val BROKERS = listOf(
            BrokerPreset("hivemq", "HiveMQ", "ssl://broker.hivemq.com:8883"),
            BrokerPreset("emqx", "EMQX", "ssl://broker.emqx.io:8883"),
            BrokerPreset("hivemq_wss", "HiveMQ WSS", "wss://broker.hivemq.com:8884/mqtt"),
            BrokerPreset("emqx_wss", "EMQX WSS", "wss://broker.emqx.io:8084/mqtt"),
            BrokerPreset("mosquitto", "Mosquitto", "ssl://test.mosquitto.org:8883")
        )

        fun brokerLabel(url: String): String =
            BROKERS.firstOrNull { it.url == url }?.label
                ?: url.removePrefix("ssl://").removePrefix("wss://").removePrefix("ws://").removePrefix("tcp://").substringBefore(":")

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
