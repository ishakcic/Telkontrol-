package com.droidlink.remote.network

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.projection.MediaProjection
import com.droidlink.remote.service.SavedDevices
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * WebRTC P2P motoru (v2.2.9):
 * - SurfaceViewRenderer ile sıfır gecikmeli donanım hızlandırmalı ekran & kamera video akışı
 * - İki yönlü şifreli AudioTrack (ortam dinleme + bas-konuş)
 * - RtpSender.setParameters ile anlık bitrate/FPS kontrolü
 * - ICE Restart, STUN/TURN bağlantı testi ve gerçek zamanlı RTCStats
 */
class WebRtcManager(
    context: Context,
    private val isTarget: Boolean,
    private val sendSignaling: (JSONObject) -> Unit,
    private val onDataMessage: (JSONObject) -> Unit,
    private val onStateChange: (connected: Boolean, label: String) -> Unit,
    private val onRemoteVideoState: ((active: Boolean) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor()
    private val closed = AtomicBoolean(false)

    @Volatile private var eglBase: EglBase? = null
    @Volatile private var factory: PeerConnectionFactory? = null
    @Volatile private var audioDeviceModule: JavaAudioDeviceModule? = null
    @Volatile private var peerConnection: PeerConnection? = null
    @Volatile private var dataChannel: DataChannel? = null

    @Volatile private var videoSource: VideoSource? = null
    @Volatile private var localVideoTrack: VideoTrack? = null
    @Volatile private var audioSource: AudioSource? = null
    @Volatile private var localAudioTrack: AudioTrack? = null

    @Volatile private var activeCapturer: VideoCapturer? = null
    @Volatile private var surfaceHelper: SurfaceTextureHelper? = null

    @Volatile private var remoteVideoTrack: VideoTrack? = null
    @Volatile private var remoteAudioTrack: AudioTrack? = null
    private val rendererLock = Any()
    @Volatile private var remoteRenderer: SurfaceViewRenderer? = null
    @Volatile private var attachedSinkTrack: VideoTrack? = null
    @Volatile private var remoteAudioMuted = true
    @Volatile private var currentQualityProfile = "AUTO"

    private val pendingIce = CopyOnWriteArrayList<IceCandidate>()
    @Volatile private var remoteDescSet = false
    @Volatile private var dataChannelOpen = false
    @Volatile private var iceConnected = false
    @Volatile private var iceRestartAttempts = 0

    @Volatile private var prevBytesReceived = 0L
    @Volatile private var prevStatsAt = 0L

    init {
        executor.execute { initFactory() }
    }

    private fun initFactory() {
        if (closed.get()) return
        try {
            ensureGlobalInit(appContext)
            val egl = EglBase.create()
            eglBase = egl
            val adm = JavaAudioDeviceModule.builder(appContext)
                .setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                .createAudioDeviceModule()
            audioDeviceModule = adm
            val encoderFactory = DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)
            val decoderFactory = DefaultVideoDecoderFactory(egl.eglBaseContext)
            factory = PeerConnectionFactory.builder()
                .setAudioDeviceModule(adm)
                .setVideoEncoderFactory(encoderFactory)
                .setVideoDecoderFactory(decoderFactory)
                .createPeerConnectionFactory()
        } catch (_: Exception) {
        }
    }

    fun getEglContext(): EglBase.Context? = eglBase?.eglBaseContext

    fun isDataChannelOpen(): Boolean = !closed.get() && dataChannelOpen && dataChannel?.state() == DataChannel.State.OPEN

    fun isConnected(): Boolean = !closed.get() && (isDataChannelOpen() || iceConnected)

    fun hasRemoteVideoTrack(): Boolean = !closed.get() && remoteVideoTrack != null

    fun isAudioStreamActive(): Boolean {
        if (closed.get()) return false
        val localActive = try { localAudioTrack?.enabled() == true } catch (_: Exception) { false }
        val remoteActive = remoteAudioTrack != null && !remoteAudioMuted
        return localActive || remoteActive
    }

    fun getBufferedAmount(): Long = try {
        dataChannel?.bufferedAmount() ?: 0L
    } catch (_: Exception) {
        0L
    }

    fun attachRemoteRenderer(renderer: SurfaceViewRenderer) {
        synchronized(rendererLock) {
            val track = remoteVideoTrack
            if (remoteRenderer === renderer && attachedSinkTrack === track) return
            val prevRenderer = remoteRenderer
            if (prevRenderer != null && prevRenderer !== renderer) {
                try { attachedSinkTrack?.removeSink(prevRenderer) } catch (_: Exception) {}
            }
            remoteRenderer = renderer
            if (track != null) {
                try { track.removeSink(renderer) } catch (_: Exception) {}
                try {
                    track.addSink(renderer)
                    attachedSinkTrack = track
                } catch (_: Exception) {
                    attachedSinkTrack = null
                }
            } else {
                attachedSinkTrack = null
            }
        }
    }

    fun detachRemoteRenderer(renderer: SurfaceViewRenderer) {
        synchronized(rendererLock) {
            if (remoteRenderer === renderer) {
                remoteRenderer = null
                attachedSinkTrack = null
            }
            try { remoteVideoTrack?.removeSink(renderer) } catch (_: Exception) {}
        }
    }

    fun captureRendererSnapshot(onBitmap: (Bitmap?) -> Unit) {
        val r = remoteRenderer
        if (r == null) {
            onBitmap(null)
            return
        }
        try {
            lateinit var listener: EglRenderer.FrameListener
            listener = EglRenderer.FrameListener { bmp ->
                try { r.removeFrameListener(listener) } catch (_: Exception) {}
                onBitmap(bmp)
            }
            r.addFrameListener(listener, 1.0f)
        } catch (_: Exception) {
            onBitmap(null)
        }
    }

    fun setMicEnabled(enabled: Boolean) {
        if (closed.get() || executor.isShutdown) return
        executor.execute {
            try { localAudioTrack?.setEnabled(enabled) } catch (_: Exception) {}
        }
    }

    fun setRemoteAudioEnabled(enabled: Boolean) {
        remoteAudioMuted = !enabled
        if (closed.get() || executor.isShutdown) return
        executor.execute {
            try { remoteAudioTrack?.setEnabled(enabled) } catch (_: Exception) {}
        }
    }

    @Volatile private var lastAbrAdjustAt = 0L
    @Volatile private var lastAbrMaxBps = 0

    fun applyAdaptiveBitrate(rttMs: Int, currentKbps: Int) {
        if (currentQualityProfile != "AUTO" || !isTarget || closed.get() || executor.isShutdown) return
        val now = System.currentTimeMillis()
        if (now - lastAbrAdjustAt < 4000L) return
        val targetMaxBps = when {
            rttMs in 260..10_000 -> 650_000
            rttMs in 150..259 -> 1_300_000
            currentKbps in 1..450 -> 1_100_000
            rttMs in 1..60 && currentKbps > 1500 -> 4_000_000
            else -> 2_600_000
        }
        val targetFps = when {
            targetMaxBps <= 700_000 -> 15
            targetMaxBps <= 1_400_000 -> 24
            else -> 30
        }
        if (kotlin.math.abs(targetMaxBps - lastAbrMaxBps) < 250_000) return
        lastAbrAdjustAt = now
        lastAbrMaxBps = targetMaxBps
        executor.execute {
            val pc = peerConnection ?: return@execute
            val sender = pc.senders.firstOrNull { it.track()?.kind() == "video" } ?: return@execute
            try {
                val params = sender.parameters
                params.degradationPreference = RtpParameters.DegradationPreference.BALANCED
                params.encodings?.forEach { enc ->
                    enc.minBitrateBps = (targetMaxBps / 5).coerceAtLeast(120_000)
                    enc.maxBitrateBps = targetMaxBps
                    enc.maxFramerate = targetFps
                }
                sender.parameters = params
            } catch (_: Exception) {
            }
        }
    }

    fun setVideoQualityProfile(profile: String) {
        currentQualityProfile = profile
        if (closed.get() || executor.isShutdown) return
        executor.execute {
            applyVideoQualityProfileInternal(profile)
        }
    }

    private fun applyVideoQualityProfileInternal(profile: String) {
        val pc = peerConnection ?: return
        val sender = pc.senders.firstOrNull { it.track()?.kind() == "video" } ?: return
        try {
            val params = sender.parameters
            val (minBitrate, maxBitrate, maxFps) = when (profile) {
                "LOW" -> Triple(120_000, 600_000, 15)
                "MEDIUM" -> Triple(250_000, 1_800_000, 30)
                "HIGH" -> Triple(400_000, 4_500_000, 60)
                else -> Triple(300_000, 3_000_000, 30)
            }
            params.degradationPreference = RtpParameters.DegradationPreference.BALANCED
            params.encodings?.forEach { enc ->
                enc.minBitrateBps = minBitrate
                enc.maxBitrateBps = maxBitrate
                enc.maxFramerate = maxFps
                enc.scaleResolutionDownBy = 1.0
            }
            sender.parameters = params
        } catch (_: Exception) {
        }
    }

    fun restartIce() {
        if (closed.get() || executor.isShutdown) return
        executor.execute {
            iceRestartAttempts = 0
            val pc = peerConnection ?: return@execute
            try {
                pc.restartIce()
                if (!isTarget) {
                    startOfferInternal(iceRestart = true)
                }
            } catch (_: Exception) {
            }
        }
    }

    fun startOffer(iceRestart: Boolean = false) {
        if (closed.get() || executor.isShutdown) return
        executor.execute { startOfferInternal(iceRestart) }
    }

    private fun startOfferInternal(iceRestart: Boolean) {
        if (closed.get()) return
        createPeerConnectionIfNeeded(createChannel = !isTarget)
        val pc = peerConnection ?: return
        val state = pc.signalingState()
        if (state != PeerConnection.SignalingState.STABLE) {
            if (!iceRestart && !isDataChannelOpen() && !iceConnected && state == PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
                pc.setLocalDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        if (!closed.get() && !executor.isShutdown) {
                            executor.execute { startOfferInternal(false) }
                        }
                    }
                }, SessionDescription(SessionDescription.Type.ROLLBACK, ""))
            }
            return
        }
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", if (isTarget) "false" else "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            if (iceRestart) {
                mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
            }
        }
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                if (sdp == null || closed.get()) return
                pc.setLocalDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        sendSignaling(JSONObject().apply {
                            put("type", "RTC_OFFER")
                            put("sdp", sdp.description)
                        })
                    }
                }, sdp)
            }
        }, constraints)
    }

    fun handleSignaling(msg: JSONObject) {
        if (closed.get() || executor.isShutdown) return
        val type = msg.optString("type")
        executor.execute {
            if (closed.get()) return@execute
            when (type) {
                "RTC_OFFER" -> {
                    val sdpStr = msg.optString("sdp")
                    if (sdpStr.isEmpty()) return@execute
                    createPeerConnectionIfNeeded(createChannel = false)
                    val pc = peerConnection ?: return@execute
                    val applyRemoteOffer = {
                        val offer = SessionDescription(SessionDescription.Type.OFFER, sdpStr)
                        pc.setRemoteDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() {
                            remoteDescSet = true
                            flushPendingIce()
                            val constraints = MediaConstraints().apply {
                                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", if (isTarget) "false" else "true"))
                                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                            }
                            pc.createAnswer(object : SimpleSdpObserver() {
                                override fun onCreateSuccess(ans: SessionDescription?) {
                                    if (ans == null || closed.get()) return
                                    pc.setLocalDescription(object : SimpleSdpObserver() {
                                        override fun onSetSuccess() {
                                            sendSignaling(JSONObject().apply {
                                                put("type", "RTC_ANSWER")
                                                put("sdp", ans.description)
                                            })
                                        }
                                    }, ans)
                                }
                            }, constraints)
                        }
                    }, offer)
                    }
                    if (pc.signalingState() == PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
                        if (isTarget) {
                            pc.setLocalDescription(object : SimpleSdpObserver() {
                                override fun onSetSuccess() { applyRemoteOffer() }
                            }, SessionDescription(SessionDescription.Type.ROLLBACK, ""))
                        }
                    } else {
                        applyRemoteOffer()
                    }
                }
                "RTC_ANSWER" -> {
                    val sdpStr = msg.optString("sdp")
                    if (sdpStr.isEmpty()) return@execute
                    val pc = peerConnection ?: return@execute
                    if (pc.signalingState() != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) return@execute
                    val answer = SessionDescription(SessionDescription.Type.ANSWER, sdpStr)
                    pc.setRemoteDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() {
                            remoteDescSet = true
                            flushPendingIce()
                        }
                    }, answer)
                }
                "RTC_ICE" -> {
                    val sdpMid = msg.optString("sdpMid")
                    val idx = msg.optInt("sdpMLineIndex", 0)
                    val cand = msg.optString("candidate")
                    if (cand.isEmpty()) return@execute
                    val ice = IceCandidate(sdpMid, idx, cand)
                    val pc = peerConnection
                    if (pc != null && remoteDescSet) {
                        pc.addIceCandidate(ice)
                    } else {
                        pendingIce.add(ice)
                    }
                }
            }
        }
    }

    fun startScreenVideoCapture(
        projectionData: Intent,
        width: Int,
        height: Int,
        fps: Int = 24,
        onProjectionStop: () -> Unit,
        onError: (String) -> Unit = {}
    ) {
        if (!isTarget || closed.get() || executor.isShutdown) return
        executor.execute {
            if (closed.get()) return@execute
            stopVideoCaptureInternal()
            val f = factory ?: run {
                onError("WebRTC motoru henüz hazır değil")
                return@execute
            }
            val egl = eglBase ?: run {
                onError("EGL bağlamı başlatılamadı")
                return@execute
            }
            try {
                val vs = ensureLocalVideoTrack(f) ?: run {
                    onError("Video kanalı oluşturulamadı")
                    return@execute
                }
                localVideoTrack?.setEnabled(true)
                val helper = SurfaceTextureHelper.create("WebRtcScreenThread", egl.eglBaseContext)
                surfaceHelper = helper
                val stoppedOnce = AtomicBoolean(false)
                val capturer = ScreenCapturerAndroid(projectionData, object : MediaProjection.Callback() {
                    override fun onStop() {
                        if (stoppedOnce.compareAndSet(false, true)) {
                            onProjectionStop()
                        }
                    }
                })
                activeCapturer = capturer
                capturer.initialize(helper, appContext, vs.capturerObserver)
                val alignedW = ((width / 16) * 16).coerceAtLeast(320)
                val alignedH = ((height / 16) * 16).coerceAtLeast(320)
                capturer.startCapture(alignedW, alignedH, fps.coerceIn(5, 60))
            } catch (e: Exception) {
                stopVideoCaptureInternal()
                onError("Ekran yakalama hatası: ${e.message ?: "Bilinmiyor"}")
            }
        }
    }

    fun startCameraVideoCapture(useFront: Boolean, onError: (String) -> Unit) {
        if (!isTarget || closed.get() || executor.isShutdown) return
        executor.execute {
            if (closed.get()) return@execute
            stopVideoCaptureInternal()
            val f = factory ?: return@execute
            val egl = eglBase ?: return@execute
            try {
                val enumerator = Camera2Enumerator(appContext)
                val deviceName = enumerator.deviceNames.firstOrNull { name ->
                    if (useFront) enumerator.isFrontFacing(name) else enumerator.isBackFacing(name)
                } ?: enumerator.deviceNames.firstOrNull()
                if (deviceName == null) {
                    onError("Kamera bulunamadı")
                    return@execute
                }
                val vs = ensureLocalVideoTrack(f) ?: return@execute
                localVideoTrack?.setEnabled(true)
                val helper = SurfaceTextureHelper.create("WebRtcCamThread", egl.eglBaseContext)
                surfaceHelper = helper
                val capturer = enumerator.createCapturer(deviceName, null)
                if (capturer == null) {
                    onError("Kamera yakalayıcısı başlatılamadı")
                    return@execute
                }
                activeCapturer = capturer
                capturer.initialize(helper, appContext, vs.capturerObserver)
                capturer.startCapture(640, 480, 24)
            } catch (e: Exception) {
                stopVideoCaptureInternal()
                onError("Kamera hatası: ${e.message ?: "Bilinmiyor"}")
            }
        }
    }

    fun changeScreenCaptureFormat(width: Int, height: Int, fps: Int) {
        if (!isTarget || closed.get() || executor.isShutdown) return
        executor.execute {
            try {
                val alignedW = ((width / 16) * 16).coerceAtLeast(320)
                val alignedH = ((height / 16) * 16).coerceAtLeast(320)
                activeCapturer?.changeCaptureFormat(alignedW, alignedH, fps.coerceIn(5, 60))
            } catch (_: Exception) {
            }
        }
    }

    fun stopVideoCapture() {
        if (executor.isShutdown) return
        executor.execute { stopVideoCaptureInternal() }
    }

    private fun ensureLocalVideoTrack(f: PeerConnectionFactory): VideoSource? {
        if (videoSource == null) {
            val vs = f.createVideoSource(true)
            videoSource = vs
            val vt = f.createVideoTrack("droidlink-screen", vs)
            vt.setEnabled(true)
            localVideoTrack = vt
        }
        val pc = peerConnection
        val vt = localVideoTrack
        if (pc != null && vt != null && pc.senders.none { it.track()?.id() == vt.id() }) {
            try { pc.addTrack(vt, listOf("droidlink-stream")) } catch (_: Exception) {}
        }
        return videoSource
    }

    private fun stopVideoCaptureInternal() {
        try { localVideoTrack?.setEnabled(false) } catch (_: Exception) {}
        try { activeCapturer?.stopCapture() } catch (_: Exception) {}
        try { activeCapturer?.dispose() } catch (_: Exception) {}
        activeCapturer = null
        try { surfaceHelper?.dispose() } catch (_: Exception) {}
        surfaceHelper = null
    }

    fun collectStats(onStats: (iceType: String, bitrateKbps: Int, width: Int, height: Int, fps: Int) -> Unit) {
        val pc = peerConnection ?: return
        if (closed.get()) return
        try {
            pc.getStats { report ->
                val statsMap = report.statsMap
                var iceType = ""
                var activeLocalId = ""
                for ((_, s) in statsMap) {
                    if (s.type == "candidate-pair" && s.members["state"] == "succeeded") {
                        val nominated = s.members["nominated"] as? Boolean ?: false
                        if (nominated || activeLocalId.isEmpty()) {
                            activeLocalId = s.members["localCandidateId"] as? String ?: ""
                        }
                    }
                }
                if (activeLocalId.isNotEmpty()) {
                    val candType = statsMap[activeLocalId]?.members?.get("candidateType") as? String ?: ""
                    iceType = when (candType) {
                        "host" -> "LAN"
                        "srflx", "prflx" -> "P2P"
                        "relay" -> "TURN"
                        else -> ""
                    }
                }
                var w = 0
                var h = 0
                var fps = 0
                var kbps = 0
                val now = System.currentTimeMillis()
                for ((_, s) in statsMap) {
                    if (s.type == "inbound-rtp" && s.members["kind"] == "video") {
                        w = (s.members["frameWidth"] as? Number)?.toInt() ?: 0
                        h = (s.members["frameHeight"] as? Number)?.toInt() ?: 0
                        fps = (s.members["framesPerSecond"] as? Number)?.toInt() ?: 0
                        val bytes = (s.members["bytesReceived"] as? Number)?.toLong() ?: 0L
                        if (prevStatsAt > 0L && now > prevStatsAt && bytes >= prevBytesReceived) {
                            val dtSec = (now - prevStatsAt) / 1000.0
                            kbps = (((bytes - prevBytesReceived) * 8.0 / 1000.0) / dtSec).toInt()
                        }
                        prevBytesReceived = bytes
                        prevStatsAt = now
                        break
                    }
                }
                onStats(iceType, kbps, w, h, fps)
            }
        } catch (_: Exception) {
        }
    }

    fun sendData(payload: JSONObject): Boolean {
        if (closed.get()) return false
        val dc = dataChannel ?: return false
        if (dc.state() != DataChannel.State.OPEN) return false
        return try {
            val bytes = payload.toString().toByteArray(Charsets.UTF_8)
            dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
        } catch (_: Exception) {
            false
        }
    }

    fun resetPeerConnection() {
        if (closed.get() || executor.isShutdown) return
        executor.execute { closePeerConnectionInternal() }
    }

    private fun createPeerConnectionIfNeeded(createChannel: Boolean) {
        if (peerConnection != null) return
        val f = factory ?: return
        remoteDescSet = false
        pendingIce.clear()

        val iceServers = buildIceServers(appContext)
        val cfg = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        }

        val pc = f.createPeerConnection(cfg, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate?) {
                if (candidate == null || closed.get()) return
                sendSignaling(JSONObject().apply {
                    put("type", "RTC_ICE")
                    put("sdpMid", candidate.sdpMid ?: "")
                    put("sdpMLineIndex", candidate.sdpMLineIndex)
                    put("candidate", candidate.sdp)
                })
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        iceConnected = true
                        iceRestartAttempts = 0
                        onStateChange(true, "WebRTC P2P Aktif")
                    }
                    PeerConnection.IceConnectionState.FAILED -> {
                        iceConnected = false
                        if (!isDataChannelOpen()) {
                            onStateChange(false, "WebRTC P2P engellendi · Yeniden deneniyor")
                        }
                        if (!isTarget && iceRestartAttempts < 2 && !closed.get()) {
                            iceRestartAttempts++
                            restartIce()
                        }
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED,
                    PeerConnection.IceConnectionState.CLOSED -> {
                        iceConnected = false
                        if (!isDataChannelOpen()) {
                            onStateChange(false, "WebRTC yeniden bağlanıyor...")
                        }
                    }
                    else -> {}
                }
            }

            override fun onDataChannel(dc: DataChannel?) {
                if (dc != null) attachDataChannel(dc)
            }

            override fun onTrack(transceiver: RtpTransceiver?) {
                val track = transceiver?.receiver?.track() ?: return
                when (track) {
                    is VideoTrack -> attachRemoteVideoTrack(track)
                    is AudioTrack -> attachRemoteAudioTrack(track)
                }
            }

            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                val track = receiver?.track() ?: return
                when (track) {
                    is VideoTrack -> attachRemoteVideoTrack(track)
                    is AudioTrack -> attachRemoteAudioTrack(track)
                }
            }

            override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
            override fun onAddStream(stream: MediaStream?) {}
            override fun onRemoveStream(stream: MediaStream?) {}
            override fun onRenegotiationNeeded() {}
        }) ?: return

        peerConnection = pc

        if (isTarget) {
            ensureLocalVideoTrack(f)
            applyVideoQualityProfileInternal(currentQualityProfile)
        }

        try {
            val asrc = audioSource ?: f.createAudioSource(MediaConstraints()).also { audioSource = it }
            val atrack = localAudioTrack ?: f.createAudioTrack("droidlink-audio", asrc).also {
                it.setEnabled(false)
                localAudioTrack = it
            }
            pc.addTrack(atrack, listOf("droidlink-stream"))
        } catch (_: Exception) {
        }

        if (createChannel) {
            val init = DataChannel.Init().apply { ordered = true }
            val dc = pc.createDataChannel("droidlink-data", init)
            if (dc != null) attachDataChannel(dc)
        }
    }

    private fun attachRemoteVideoTrack(track: VideoTrack) {
        synchronized(rendererLock) {
            if (remoteVideoTrack === track) return
            val r = remoteRenderer
            if (r != null) {
                try { remoteVideoTrack?.removeSink(r) } catch (_: Exception) {}
                try {
                    track.addSink(r)
                    attachedSinkTrack = track
                } catch (_: Exception) {
                    attachedSinkTrack = null
                }
            }
            remoteVideoTrack = track
            track.setEnabled(true)
        }
        onRemoteVideoState?.invoke(true)
    }

    private fun attachRemoteAudioTrack(track: AudioTrack) {
        remoteAudioTrack = track
        track.setEnabled(!remoteAudioMuted)
    }

    private fun attachDataChannel(dc: DataChannel) {
        dataChannel = dc
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}
            override fun onStateChange() {
                val open = dc.state() == DataChannel.State.OPEN
                dataChannelOpen = open
                if (open) {
                    onStateChange(true, "WebRTC P2P Aktif")
                } else if (dc.state() == DataChannel.State.CLOSED) {
                    onStateChange(false, "WebRTC kanalı kapandı")
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer?) {
                val buf = buffer?.data ?: return
                val bytes = ByteArray(buf.remaining())
                buf.get(bytes)
                try {
                    val json = JSONObject(String(bytes, Charsets.UTF_8))
                    onDataMessage(json)
                } catch (_: Exception) {
                }
            }
        })
    }

    private fun flushPendingIce() {
        val pc = peerConnection ?: return
        if (!remoteDescSet) return
        val copy = pendingIce.toList()
        pendingIce.clear()
        copy.forEach { pc.addIceCandidate(it) }
    }

    private fun closePeerConnectionInternal() {
        dataChannelOpen = false
        iceConnected = false
        remoteDescSet = false
        pendingIce.clear()
        synchronized(rendererLock) {
            val r = remoteRenderer
            if (r != null) {
                try { remoteVideoTrack?.removeSink(r) } catch (_: Exception) {}
            }
            attachedSinkTrack = null
            remoteVideoTrack = null
        }
        remoteAudioTrack = null
        onRemoteVideoState?.invoke(false)
        try { dataChannel?.unregisterObserver() } catch (_: Exception) {}
        try { dataChannel?.close() } catch (_: Exception) {}
        dataChannel = null
        try { peerConnection?.close() } catch (_: Exception) {}
        try { peerConnection?.dispose() } catch (_: Exception) {}
        peerConnection = null
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        executor.execute {
            stopVideoCaptureInternal()
            closePeerConnectionInternal()
            try { localVideoTrack?.dispose() } catch (_: Exception) {}
            localVideoTrack = null
            try { videoSource?.dispose() } catch (_: Exception) {}
            videoSource = null
            try { localAudioTrack?.dispose() } catch (_: Exception) {}
            localAudioTrack = null
            try { audioSource?.dispose() } catch (_: Exception) {}
            audioSource = null
            try { factory?.dispose() } catch (_: Exception) {}
            factory = null
            try { audioDeviceModule?.release() } catch (_: Exception) {}
            audioDeviceModule = null
            try { eglBase?.release() } catch (_: Exception) {}
            eglBase = null
            executor.shutdown()
        }
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }

    companion object {
        @Volatile private var globalInited = false

        private fun ensureGlobalInit(ctx: Context) {
            if (globalInited) return
            synchronized(this) {
                if (globalInited) return
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(ctx)
                        .setEnableInternalTracer(false)
                        .createInitializationOptions()
                )
                globalInited = true
            }
        }

        fun buildIceServers(ctx: Context): List<PeerConnection.IceServer> {
            val list = mutableListOf(
                PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer()
            )
            val turnUrl = SavedDevices.getTurnUrl(ctx)
            if (turnUrl.isNotEmpty()) {
                val b = PeerConnection.IceServer.builder(turnUrl)
                val user = SavedDevices.getTurnUser(ctx)
                val pass = SavedDevices.getTurnPass(ctx)
                if (user.isNotEmpty()) b.setUsername(user)
                if (pass.isNotEmpty()) b.setPassword(pass)
                list.add(b.createIceServer())
            }
            return list
        }

        fun testStunTurn(ctx: Context, onResult: (ok: Boolean, detail: String) -> Unit) {
            val appCtx = ctx.applicationContext
            val exec = Executors.newSingleThreadExecutor()
            exec.execute {
                var pc: PeerConnection? = null
                var f: PeerConnectionFactory? = null
                try {
                    ensureGlobalInit(appCtx)
                    f = PeerConnectionFactory.builder().createPeerConnectionFactory()
                    val foundTypes = CopyOnWriteArrayList<String>()
                    val cfg = PeerConnection.RTCConfiguration(buildIceServers(appCtx)).apply {
                        sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                    }
                    pc = f.createPeerConnection(cfg, object : PeerConnection.Observer {
                        override fun onIceCandidate(c: IceCandidate?) {
                            val sdp = c?.sdp ?: return
                            when {
                                " typ host " in sdp -> if (!foundTypes.contains("LAN")) foundTypes.add("LAN")
                                " typ srflx " in sdp -> if (!foundTypes.contains("STUN")) foundTypes.add("STUN")
                                " typ relay " in sdp -> if (!foundTypes.contains("TURN")) foundTypes.add("TURN")
                            }
                        }
                        override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
                        override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
                        override fun onIceConnectionChange(p0: PeerConnection.IceConnectionState?) {}
                        override fun onIceConnectionReceivingChange(p0: Boolean) {}
                        override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
                        override fun onAddStream(p0: MediaStream?) {}
                        override fun onRemoveStream(p0: MediaStream?) {}
                        override fun onDataChannel(p0: DataChannel?) {}
                        override fun onRenegotiationNeeded() {}
                        override fun onAddTrack(p0: RtpReceiver?, p1: Array<out MediaStream>?) {}
                    })
                    pc?.createDataChannel("test", DataChannel.Init())
                    pc?.createOffer(object : SimpleSdpObserver() {
                        override fun onCreateSuccess(sdp: SessionDescription?) {
                            if (sdp != null) pc?.setLocalDescription(SimpleSdpObserver(), sdp)
                        }
                    }, MediaConstraints())
                    Thread.sleep(3200L)
                    val summary = if (foundTypes.isEmpty()) {
                        onResult(false, "Hiçbir ICE adayı toplanamadı (ağ/güvenlik duvarı engeli)")
                        return@execute
                    } else {
                        "Hazır: ${foundTypes.joinToString(" + ")}"
                    }
                    onResult(foundTypes.contains("STUN") || foundTypes.contains("TURN"), summary)
                } catch (e: Exception) {
                    onResult(false, "Test hatası: ${e.message ?: "Bilinmiyor"}")
                } finally {
                    try { pc?.close() } catch (_: Exception) {}
                    try { pc?.dispose() } catch (_: Exception) {}
                    try { f?.dispose() } catch (_: Exception) {}
                    exec.shutdown()
                }
            }
        }
    }
}
