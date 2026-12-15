package com.droidlink.remote.network

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.projection.MediaProjection
import com.droidlink.remote.service.SavedDevices
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * WebRTC P2P motoru:
 * - Donanım hızlandırmalı VP8/H.264 ekran video akışı (MediaProjection -> ScreenCapturerAndroid)
 * - Şifreli (DTLS/SCTP) DataChannel üzerinden dokunma, klavye, telemetri, dosya ve bildirim aktarımı
 * - STUN + isteğe bağlı TURN ile aynı ağda LAN P2P, farklı ağlarda/VPN'de WAN/Relay tüneli
 */
class WebRtcManager(
    context: Context,
    private val isTarget: Boolean,
    private val sendSignaling: (JSONObject) -> Unit,
    private val onDataMessage: (JSONObject) -> Unit,
    private val onRemoteVideoFrame: ((Bitmap) -> Unit)? = null,
    private val onStateChange: (connected: Boolean, label: String) -> Unit
) {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor()
    private val frameDecodeExecutor = Executors.newSingleThreadExecutor()
    private val closed = AtomicBoolean(false)
    private val frameBusy = AtomicBoolean(false)

    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    @Volatile private var peerConnection: PeerConnection? = null
    @Volatile private var dataChannel: DataChannel? = null
    @Volatile private var videoSource: VideoSource? = null
    @Volatile private var videoTrack: VideoTrack? = null
    @Volatile private var screenCapturer: ScreenCapturerAndroid? = null
    @Volatile private var surfaceHelper: SurfaceTextureHelper? = null
    @Volatile private var remoteVideoTrack: VideoTrack? = null

    private val pendingIce = CopyOnWriteArrayList<IceCandidate>()
    @Volatile private var remoteDescSet = false
    @Volatile private var dataChannelOpen = false
    @Volatile private var iceConnected = false

    private val videoSink = VideoSink { frame ->
        if (closed.get() || onRemoteVideoFrame == null) return@VideoSink
        if (!frameBusy.compareAndSet(false, true)) return@VideoSink
        val rotation = frame.rotation
        val i420 = try {
            frame.buffer.toI420()
        } catch (_: Exception) {
            frameBusy.set(false)
            null
        }
        if (i420 == null) {
            frameBusy.set(false)
            return@VideoSink
        }
        if (frameDecodeExecutor.isShutdown) {
            i420.release()
            frameBusy.set(false)
            return@VideoSink
        }
        try {
            val w = i420.width
            val h = i420.height
            val nv21 = i420ToNv21(i420, w, h)
            i420.release()
            frameDecodeExecutor.execute {
                try {
                    val yuv = YuvImage(nv21, ImageFormat.NV21, w, h, null)
                    val out = ByteArrayOutputStream()
                    yuv.compressToJpeg(Rect(0, 0, w, h), 80, out)
                    val raw = out.toByteArray()
                    val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size)
                    if (bmp != null) {
                        val finalBmp = if (rotation != 0) {
                            val m = Matrix().apply { postRotate(rotation.toFloat()) }
                            val rot = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                            if (rot !== bmp) bmp.recycle()
                            rot
                        } else {
                            bmp
                        }
                        onRemoteVideoFrame.invoke(finalBmp)
                    }
                } catch (_: Exception) {
                } finally {
                    frameBusy.set(false)
                }
            }
        } catch (_: Exception) {
            try { i420.release() } catch (_: Exception) {}
            frameBusy.set(false)
        }
    }

    init {
        executor.execute {
            initFactory()
        }
    }

    private fun initFactory() {
        if (closed.get()) return
        try {
            ensureGlobalInit(appContext)
            val egl = EglBase.create()
            eglBase = egl
            val encoderFactory = DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)
            val decoderFactory = DefaultVideoDecoderFactory(egl.eglBaseContext)
            factory = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(encoderFactory)
                .setVideoDecoderFactory(decoderFactory)
                .createPeerConnectionFactory()
        } catch (_: Exception) {
        }
    }

    fun isDataChannelOpen(): Boolean = !closed.get() && dataChannelOpen && dataChannel?.state() == DataChannel.State.OPEN

    fun isConnected(): Boolean = !closed.get() && (isDataChannelOpen() || iceConnected)

    fun startOffer() {
        if (closed.get() || executor.isShutdown) return
        executor.execute {
            if (closed.get()) return@execute
            createPeerConnectionIfNeeded(createChannel = true)
            val pc = peerConnection ?: return@execute
            val constraints = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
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
                    val offer = SessionDescription(SessionDescription.Type.OFFER, sdpStr)
                    pc.setRemoteDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() {
                            remoteDescSet = true
                            flushPendingIce()
                            val constraints = MediaConstraints().apply {
                                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
                                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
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
                "RTC_ANSWER" -> {
                    val sdpStr = msg.optString("sdp")
                    if (sdpStr.isEmpty()) return@execute
                    val pc = peerConnection ?: return@execute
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

    fun startScreenVideoCapture(projectionData: Intent, width: Int, height: Int, fps: Int = 24, onProjectionStop: () -> Unit) {
        if (!isTarget || closed.get() || executor.isShutdown) return
        executor.execute {
            if (closed.get()) return@execute
            stopScreenVideoCaptureInternal()
            val f = factory ?: return@execute
            val egl = eglBase ?: return@execute
            try {
                if (videoSource == null) {
                    val vs = f.createVideoSource(true)
                    videoSource = vs
                    val vt = f.createVideoTrack("droidlink-screen", vs)
                    vt.setEnabled(true)
                    videoTrack = vt
                    peerConnection?.addTrack(vt, listOf("droidlink-stream"))
                }
                val vs = videoSource ?: return@execute
                val helper = SurfaceTextureHelper.create("WebRtcScreenThread", egl.eglBaseContext)
                surfaceHelper = helper
                val capturer = ScreenCapturerAndroid(projectionData, object : MediaProjection.Callback() {
                    override fun onStop() {
                        onProjectionStop()
                    }
                })
                screenCapturer = capturer
                capturer.initialize(helper, appContext, vs.capturerObserver)
                capturer.startCapture(width.coerceAtLeast(360), height.coerceAtLeast(360), fps.coerceIn(10, 30))
                if (peerConnection != null) {
                    // Yeni video track eklendiğinde renegotiate et
                    startOffer()
                }
            } catch (_: Exception) {
                stopScreenVideoCaptureInternal()
            }
        }
    }

    fun stopScreenVideoCapture() {
        if (executor.isShutdown) return
        executor.execute { stopScreenVideoCaptureInternal() }
    }

    private fun stopScreenVideoCaptureInternal() {
        try { screenCapturer?.stopCapture() } catch (_: Exception) {}
        try { screenCapturer?.dispose() } catch (_: Exception) {}
        screenCapturer = null
        try { surfaceHelper?.dispose() } catch (_: Exception) {}
        surfaceHelper = null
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
        executor.execute {
            closePeerConnectionInternal()
        }
    }

    private fun createPeerConnectionIfNeeded(createChannel: Boolean) {
        if (peerConnection != null) return
        val f = factory ?: return
        remoteDescSet = false
        pendingIce.clear()

        val iceServers = buildIceServers()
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
                        onStateChange(true, "WebRTC P2P Aktif")
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED,
                    PeerConnection.IceConnectionState.FAILED,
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
                val track = transceiver?.receiver?.track() as? VideoTrack ?: return
                attachRemoteVideoTrack(track)
            }

            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                val track = receiver?.track() as? VideoTrack ?: return
                attachRemoteVideoTrack(track)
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
            val vt = videoTrack ?: run {
                val vs = f.createVideoSource(true)
                videoSource = vs
                f.createVideoTrack("droidlink-screen", vs).also {
                    it.setEnabled(true)
                    videoTrack = it
                }
            }
            try {
                pc.addTrack(vt, listOf("droidlink-stream"))
            } catch (_: Exception) {
            }
        }

        if (createChannel) {
            val init = DataChannel.Init().apply { ordered = true }
            val dc = pc.createDataChannel("droidlink-data", init)
            if (dc != null) attachDataChannel(dc)
        }
    }

    private fun attachRemoteVideoTrack(track: VideoTrack) {
        if (remoteVideoTrack === track) return
        try { remoteVideoTrack?.removeSink(videoSink) } catch (_: Exception) {}
        remoteVideoTrack = track
        track.setEnabled(true)
        track.addSink(videoSink)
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

    private fun buildIceServers(): List<PeerConnection.IceServer> {
        val list = mutableListOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer()
        )
        val turnUrl = SavedDevices.getTurnUrl(appContext)
        if (turnUrl.isNotEmpty()) {
            val b = PeerConnection.IceServer.builder(turnUrl)
            val user = SavedDevices.getTurnUser(appContext)
            val pass = SavedDevices.getTurnPass(appContext)
            if (user.isNotEmpty()) b.setUsername(user)
            if (pass.isNotEmpty()) b.setPassword(pass)
            list.add(b.createIceServer())
        }
        return list
    }

    private fun closePeerConnectionInternal() {
        dataChannelOpen = false
        iceConnected = false
        remoteDescSet = false
        pendingIce.clear()
        try { remoteVideoTrack?.removeSink(videoSink) } catch (_: Exception) {}
        remoteVideoTrack = null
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
            stopScreenVideoCaptureInternal()
            closePeerConnectionInternal()
            try { videoTrack?.dispose() } catch (_: Exception) {}
            videoTrack = null
            try { videoSource?.dispose() } catch (_: Exception) {}
            videoSource = null
            try { factory?.dispose() } catch (_: Exception) {}
            factory = null
            try { eglBase?.release() } catch (_: Exception) {}
            eglBase = null
            executor.shutdown()
        }
        frameDecodeExecutor.shutdownNow()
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

        private fun i420ToNv21(i420: VideoFrame.I420Buffer, width: Int, height: Int): ByteArray {
            val ySize = width * height
            val chromaH = (height + 1) / 2
            val chromaW = (width + 1) / 2
            val nv21 = ByteArray(ySize + chromaW * chromaH * 2)

            val yBuf = i420.dataY
            val uBuf = i420.dataU
            val vBuf = i420.dataV
            val yStride = i420.strideY
            val uStride = i420.strideU
            val vStride = i420.strideV

            var pos = 0
            for (row in 0 until height) {
                yBuf.position(row * yStride)
                yBuf.get(nv21, pos, width)
                pos += width
            }
            for (row in 0 until chromaH) {
                val uRow = row * uStride
                val vRow = row * vStride
                for (col in 0 until chromaW) {
                    nv21[pos++] = vBuf.get(vRow + col)
                    nv21[pos++] = uBuf.get(uRow + col)
                }
            }
            return nv21
        }
    }
}
