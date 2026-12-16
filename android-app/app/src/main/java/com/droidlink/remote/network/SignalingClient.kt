package com.droidlink.remote.network

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import com.droidlink.remote.BuildConfig
import com.droidlink.remote.security.CryptoBox
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import org.webrtc.EglBase
import org.webrtc.SurfaceViewRenderer
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class BrokerPreset(val id: String, val label: String, val url: String)

class SignalingClient(
    private val context: Context,
    private val onMessage: (JSONObject) -> Unit,
    private val onStatusChange: (String) -> Unit,
    private val onConnectionLost: (() -> Unit)? = null,
    private val onConnectFailed: ((String) -> Unit)? = null,
    private val onRtcStateChange: ((Boolean, String) -> Unit)? = null,
    private val onRemoteVideoState: ((Boolean) -> Unit)? = null
) {
    @Volatile private var activeBrokerUrl: String = DEFAULT_BROKER
    @Volatile private var mqttClient: MqttClient? = null
    @Volatile private var clientId: String = newClientId()
    @Volatile private var pubTopic: String? = null
    @Volatile private var subTopic: String? = null
    @Volatile private var crypto: CryptoBox? = null
    @Volatile private var activeRole: String = "controller"
    @Volatile private var lastPin: String? = null
    @Volatile private var webRtc: WebRtcManager? = null
    @Volatile private var lastOfferAt = 0L

    private val closed = AtomicBoolean(false)
    private val generation = AtomicLong(0L)
    @Volatile private var connecting = false
    @Volatile private var connectingSinceAt = 0L
    @Volatile private var disconnectedSinceAt = 0L
    private val frameQueued = AtomicBoolean(false)
    private val controlExecutor = Executors.newSingleThreadExecutor()
    private val frameExecutor = Executors.newSingleThreadExecutor()

    private fun newClientId(): String = "dl217_${UUID.randomUUID().toString().take(8)}"

    fun isConnected(): Boolean = !closed.get() && ((mqttClient?.isConnected == true) || isRtcConnected())

    fun isMqttConnected(): Boolean = !closed.get() && (mqttClient?.isConnected == true)

    fun isRtcConnected(): Boolean = !closed.get() && (webRtc?.isConnected() == true)

    fun hasRemoteVideoTrack(): Boolean = !closed.get() && (webRtc?.hasRemoteVideoTrack() == true)

    fun isAudioStreamActive(): Boolean = !closed.get() && (webRtc?.isAudioStreamActive() == true)

    fun isDataChannelOpen(): Boolean = !closed.get() && (webRtc?.isDataChannelOpen() == true)

    fun isConnecting(): Boolean = connecting && (System.currentTimeMillis() - connectingSinceAt < 18_000L)

    fun currentBrokerUrl(): String = activeBrokerUrl

    fun connectionModeLabel(): String = when {
        isRtcConnected() -> "WebRTC P2P"
        isMqttConnected() -> "${brokerLabel(activeBrokerUrl)} (Sinyalleşme)"
        else -> brokerLabel(activeBrokerUrl)
    }

    fun disconnectedDurationMs(): Long {
        if (isMqttConnected()) return 0L
        val since = disconnectedSinceAt
        return if (since > 0L) System.currentTimeMillis() - since else 0L
    }

    fun getEglContext(): EglBase.Context? = webRtc?.getEglContext()

    fun attachRemoteRenderer(renderer: SurfaceViewRenderer) {
        webRtc?.attachRemoteRenderer(renderer)
    }

    fun detachRemoteRenderer(renderer: SurfaceViewRenderer) {
        webRtc?.detachRemoteRenderer(renderer)
    }

    fun captureRendererSnapshot(onBitmap: (Bitmap?) -> Unit) {
        val rtc = webRtc
        if (rtc == null) {
            onBitmap(null)
            return
        }
        rtc.captureRendererSnapshot(onBitmap)
    }

    fun startScreenVideoCapture(
        projectionData: Intent,
        width: Int,
        height: Int,
        fps: Int = 24,
        onProjectionStop: () -> Unit,
        onError: (String) -> Unit = {}
    ) {
        webRtc?.startScreenVideoCapture(projectionData, width, height, fps, onProjectionStop, onError)
    }

    fun startCameraVideoCapture(useFront: Boolean, onError: (String) -> Unit) {
        webRtc?.startCameraVideoCapture(useFront, onError)
    }

    fun changeScreenCaptureFormat(width: Int, height: Int, fps: Int) {
        webRtc?.changeScreenCaptureFormat(width, height, fps)
    }

    fun stopVideoCapture() {
        webRtc?.stopVideoCapture()
    }

    fun setMicEnabled(enabled: Boolean) {
        webRtc?.setMicEnabled(enabled)
    }

    fun setRemoteAudioEnabled(enabled: Boolean) {
        webRtc?.setRemoteAudioEnabled(enabled)
    }

    fun setVideoQualityProfile(profile: String) {
        webRtc?.setVideoQualityProfile(profile)
    }

    fun applyAdaptiveBitrate(rttMs: Int, currentKbps: Int) {
        webRtc?.applyAdaptiveBitrate(rttMs, currentKbps)
    }

    fun switchBroker(newBrokerUrl: String) {
        val pin = lastPin ?: return
        val clean = newBrokerUrl.trim().ifEmpty { DEFAULT_BROKER }
        if (clean == activeBrokerUrl && isMqttConnected()) return
        connect(pin, activeRole, clean)
    }

    fun restartIce() {
        webRtc?.restartIce()
    }

    fun collectStats(onStats: (iceType: String, bitrateKbps: Int, width: Int, height: Int, fps: Int) -> Unit) {
        webRtc?.collectStats(onStats)
    }

    fun getBufferedAmount(): Long = webRtc?.getBufferedAmount() ?: 0L

    fun reconnectIfNeeded(forceRecreate: Boolean = false) {
        val pin = lastPin ?: return
        if (closed.get() || isMqttConnected()) return
        if (isConnecting()) return
        if (controlExecutor.isShutdown) return

        val client = mqttClient
        if (!forceRecreate && client != null && disconnectedDurationMs() < 8_000L) {
            controlExecutor.execute {
                if (closed.get() || isMqttConnected() || isConnecting()) return@execute
                try {
                    client.reconnect()
                } catch (_: Exception) {
                    connect(pin, activeRole, activeBrokerUrl)
                }
            }
            return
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
                val cid = newClientId()
                clientId = cid
                val label = brokerLabel(cleanBroker)
                onStatusChange("$label sinyalleşmesine bağlanılıyor...")
                val box = CryptoBox(cleanPin)
                val base = "droidlink/v217/room/${box.roomId}"
                val pTopic = if (role == "target") "$base/s2c" else "$base/c2s"
                val sTopic = if (role == "target") "$base/c2s" else "$base/s2c"
                crypto = box
                pubTopic = pTopic
                subTopic = sTopic

                setupWebRtc(role)

                val client = MqttClient(cleanBroker, cid, MemoryPersistence())
                newClient = client
                val lwtPayload = box.encrypt(
                    JSONObject()
                        .put("type", "peer-bye")
                        .put("role", role)
                        .put("senderId", cid)
                        .toString()
                        .toByteArray(Charsets.UTF_8)
                )
                val options = MqttConnectOptions().apply {
                    isCleanSession = true
                    isAutomaticReconnect = true
                    connectionTimeout = 10
                    keepAliveInterval = 15
                    maxInflight = 100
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
                                    if (isRtcConnected()) "WebRTC P2P Aktif"
                                    else if (reconnect) "$label bağlantısı yenilendi · Karşı cihaz bekleniyor"
                                    else "$label sinyalleşmesi hazır · Karşı cihaz bekleniyor"
                                )
                                sendSignalingOnly(buildHandshake("peer-joined", activeRole), qosLevel = 1)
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
                            if (!isRtcConnected()) {
                                onConnectionLost?.invoke()
                                onStatusChange("Sinyalleşme yenileniyor...")
                            }
                            if (!controlExecutor.isShutdown) {
                                controlExecutor.execute {
                                    try { Thread.sleep(1500L) } catch (_: InterruptedException) { return@execute }
                                    if (!closed.get() && gen == generation.get() && !isMqttConnected() && !isConnecting()) {
                                        reconnectIfNeeded(forceRecreate = false)
                                    }
                                }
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
                            handleIncomingSignaling(json)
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
                    if (!isRtcConnected()) {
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

    private fun setupWebRtc(role: String) {
        try { webRtc?.close() } catch (_: Exception) {}
        webRtc = WebRtcManager(
            context = context,
            isTarget = role == "target",
            sendSignaling = { sig ->
                sendSignalingOnly(sig, qosLevel = 1)
            },
            onDataMessage = { json ->
                onMessage(json)
            },
            onStateChange = { connected, label ->
                onRtcStateChange?.invoke(connected, label)
                if (connected) {
                    onStatusChange("WebRTC P2P Aktif · Doğrudan Tünel")
                }
            },
            onRemoteVideoState = { active ->
                onRemoteVideoState?.invoke(active)
            }
        )
    }

    private fun handleIncomingSignaling(json: JSONObject) {
        val type = json.optString("type")
        if (type == "RTC_OFFER" || type == "RTC_ANSWER" || type == "RTC_ICE") {
            webRtc?.handleSignaling(json)
            return
        }
        if (type == "peer-bye") {
            webRtc?.resetPeerConnection()
        }
        if (activeRole == "controller" && (type == "peer-joined" || type == "peer-ack" || type == "PONG")) {
            val now = System.currentTimeMillis()
            if (!isDataChannelOpen() && now - lastOfferAt > 5000L) {
                lastOfferAt = now
                webRtc?.startOffer()
            }
        }
        onMessage(json)
    }

    private fun buildHandshake(type: String, role: String): JSONObject =
        JSONObject().apply {
            put("type", type)
            put("role", role)
            put("appVersion", BuildConfig.VERSION_NAME)
            put("proto", PROTOCOL_VERSION)
        }

    private fun sendSignalingOnly(payload: JSONObject, qosLevel: Int = 1): Boolean {
        if (closed.get()) return false
        val topic = pubTopic ?: return false
        val client = mqttClient ?: return false
        val box = crypto ?: return false
        return try {
            val copy = JSONObject(payload.toString())
            copy.put("senderId", clientId)
            val msg = MqttMessage(box.encrypt(copy.toString().toByteArray(Charsets.UTF_8))).apply {
                qos = qosLevel
            }
            if (!client.isConnected) false else {
                client.publish(topic, msg)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    fun sendBlocking(payload: JSONObject, qosLevel: Int = 1): Boolean {
        if (closed.get()) return false
        val type = payload.optString("type")
        val copy = JSONObject(payload.toString()).apply {
            put("senderId", clientId)
            if (type == "peer-joined" || type == "peer-ack") {
                put("appVersion", BuildConfig.VERSION_NAME)
                put("proto", PROTOCOL_VERSION)
            }
        }

        val isSignalingOnly = type == "peer-joined" || type == "peer-ack" || type == "peer-bye" || type.startsWith("RTC_")
        val rtc = webRtc
        if (!isSignalingOnly && rtc != null && rtc.isDataChannelOpen()) {
            if (rtc.sendData(copy)) return true
        }

        return sendSignalingOnly(copy, qosLevel)
    }

    fun sendSignal(payload: JSONObject, qosLevel: Int = 0) {
        if (closed.get()) return
        val type = payload.optString("type")
        val isFrame = type == "SCREEN_FRAME" || type == "CAMERA_FRAME"
        val isSignalingOnly = type == "peer-joined" || type == "peer-ack" || type == "peer-bye" || type.startsWith("RTC_")

        val rtc = webRtc
        if (!isSignalingOnly && rtc != null && rtc.isDataChannelOpen()) {
            if (isFrame) {
                if (frameExecutor.isShutdown || !frameQueued.compareAndSet(false, true)) return
                try {
                    frameExecutor.execute {
                        try {
                            if (!closed.get()) rtc.sendData(payload)
                        } finally {
                            frameQueued.set(false)
                        }
                    }
                } catch (_: Exception) {
                    frameQueued.set(false)
                }
            } else {
                if (controlExecutor.isShutdown) return
                try {
                    controlExecutor.execute {
                        if (!closed.get()) rtc.sendData(payload)
                    }
                } catch (_: Exception) {}
            }
            return
        }

        if (isFrame) {
            if (!isMqttConnected()) return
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
        try { webRtc?.close() } catch (_: Exception) {}
        webRtc = null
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
                    val base = "droidlink/v217/room/${box.roomId}"
                    val c2sTopic = "$base/c2s"
                    val s2cTopic = "$base/s2c"
                    c = MqttClient(brokerUrl, probeId, MemoryPersistence())
                    client = c
                    val opts = MqttConnectOptions().apply {
                        isCleanSession = true
                        isAutomaticReconnect = false
                        connectionTimeout = 5
                        keepAliveInterval = 15
                    }
                    c.setCallback(object : MqttCallbackExtended {
                        override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                            if (stopped.get()) return
                            try {
                                c.subscribe(s2cTopic, 1)
                                val probe = JSONObject()
                                    .put("type", "PROBE")
                                    .put("role", "controller")
                                    .put("appVersion", BuildConfig.VERSION_NAME)
                                    .put("proto", PROTOCOL_VERSION)
                                    .put("senderId", probeId)
                                c.publish(c2sTopic, MqttMessage(box.encrypt(probe.toString().toByteArray(Charsets.UTF_8))).apply { qos = 1 })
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
            val c = client
            client = null
            exec.shutdownNow()
            if (c != null) {
                Thread {
                    try { if (c.isConnected) c.disconnectForcibly(100, 100) } catch (_: Exception) {}
                    try { c.close(true) } catch (_: Exception) {}
                }.start()
            }
        }
    }

    companion object {
        const val PROTOCOL_VERSION = 217
        const val DEFAULT_BROKER = "wss://broker.hivemq.com:8884/mqtt"
        val BROKERS = listOf(
            BrokerPreset("hivemq", "HiveMQ", "wss://broker.hivemq.com:8884/mqtt"),
            BrokerPreset("emqx", "EMQX", "wss://broker.emqx.io:8084/mqtt")
        )

        fun brokerLabel(url: String): String =
            BROKERS.firstOrNull { it.url == url }?.label
                ?: url.removePrefix("wss://").removePrefix("ws://").removePrefix("ssl://").removePrefix("tcp://").substringBefore(":")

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
