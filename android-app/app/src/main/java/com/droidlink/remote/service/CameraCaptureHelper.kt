package com.droidlink.remote.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Base64
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

object CameraCaptureHelper {

    private val streaming = AtomicBoolean(false)
    private var streamCamera: CameraDevice? = null
    private var streamReader: ImageReader? = null
    private var streamThread: HandlerThread? = null
    private var lastStreamFrameAt = 0L
    @Volatile private var lastStreamFront = false
    @Volatile private var lastFrameCallback: ((String) -> Unit)? = null
    @Volatile private var lastErrorCallback: ((String) -> Unit)? = null
    @Volatile var torchOn: Boolean = false
        private set

    fun isStreaming(): Boolean = streaming.get()

    fun setTorch(context: Context, enabled: Boolean): Boolean {
        return try {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val backId = manager.cameraIdList.firstOrNull { id ->
                val chars = manager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK &&
                    (chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true)
            } ?: return false
            manager.setTorchMode(backId, enabled)
            torchOn = enabled
            true
        } catch (_: Exception) {
            false
        }
    }

    fun stopLiveStream() {
        streaming.set(false)
        try { streamReader?.setOnImageAvailableListener(null, null) } catch (_: Exception) {}
        try { streamCamera?.close() } catch (_: Exception) {}
        try { streamReader?.close() } catch (_: Exception) {}
        try { streamThread?.quitSafely() } catch (_: Exception) {}
        streamCamera = null
        streamReader = null
        streamThread = null
    }

    fun startLiveStream(
        context: Context,
        useFront: Boolean,
        onFrameBase64: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            onError("Hedef cihazda Kamera izni verilmemiş!")
            return
        }

        stopLiveStream()
        lastStreamFront = useFront
        lastFrameCallback = onFrameBase64
        lastErrorCallback = onError
        streaming.set(true)

        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val wantedFacing = if (useFront) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val cameraId = manager.cameraIdList.firstOrNull { id ->
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == wantedFacing
        } ?: manager.cameraIdList.firstOrNull()

        if (cameraId == null) {
            streaming.set(false)
            onError("Kamera bulunamadı")
            return
        }

        val sensorOrient = manager.getCameraCharacteristics(cameraId)
            .get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0

        val thread = HandlerThread("DroidLinkCamStream").apply { start() }
        val handler = Handler(thread.looper)
        val reader = ImageReader.newInstance(480, 360, ImageFormat.YUV_420_888, 2)
        streamThread = thread
        streamReader = reader

        reader.setOnImageAvailableListener({ r ->
            val img = try { r.acquireLatestImage() } catch (_: Exception) { null } ?: return@setOnImageAvailableListener
            try {
                if (!streaming.get()) return@setOnImageAvailableListener
                val now = System.currentTimeMillis()
                if (now - lastStreamFrameAt < 110L) return@setOnImageAvailableListener
                lastStreamFrameAt = now

                val jpeg = yuvToRotatedJpeg(img, sensorOrient, useFront, 50)
                if (jpeg != null) {
                    onFrameBase64(Base64.encodeToString(jpeg, Base64.NO_WRAP))
                }
            } catch (_: Exception) {
            } finally {
                try { img.close() } catch (_: Exception) {}
            }
        }, handler)

        try {
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (!streaming.get()) {
                        camera.close()
                        return
                    }
                    streamCamera = camera
                    try {
                        val surface = reader.surface
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    if (!streaming.get()) return
                                    try {
                                        val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                            addTarget(surface)
                                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                                        }
                                        session.setRepeatingRequest(req.build(), null, handler)
                                    } catch (e: Exception) {
                                        onError("Canlı kamera başlatılamadı: ${e.message}")
                                        stopLiveStream()
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    onError("Kamera akışı yapılandırılamadı")
                                    stopLiveStream()
                                }
                            },
                            handler
                        )
                    } catch (e: Exception) {
                        onError("Kamera akışı hatası: ${e.message}")
                        stopLiveStream()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    stopLiveStream()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    onError("Kamera hata kodu: $error")
                    stopLiveStream()
                }
            }, handler)
        } catch (e: SecurityException) {
            onError("Kamera izni reddedildi")
            stopLiveStream()
        } catch (e: Exception) {
            onError("Kamera açılamadı: ${e.message}")
            stopLiveStream()
        }
    }

    fun captureSinglePhotoBase64(
        context: Context,
        useFront: Boolean = false,
        onResult: (String?) -> Unit,
        onError: (String) -> Unit
    ) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            onError("Hedef cihazda Kamera izni verilmemiş!")
            return
        }

        val wasStreaming = streaming.get()
        val prevFront = lastStreamFront
        val prevFrameCb = lastFrameCallback
        val prevErrCb = lastErrorCallback
        if (wasStreaming) stopLiveStream()

        val wantedFacing = if (useFront) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }

        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = manager.cameraIdList.firstOrNull { id ->
            val facing = manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.LENS_FACING)
            facing == wantedFacing
        } ?: manager.cameraIdList.firstOrNull()

        if (cameraId == null) {
            onError("Kamera bulunamadı")
            if (wasStreaming && prevFrameCb != null && prevErrCb != null) {
                startLiveStream(context, prevFront, prevFrameCb, prevErrCb)
            }
            return
        }

        val sensorOrient = manager.getCameraCharacteristics(cameraId)
            .get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0

        val thread = HandlerThread("DroidLinkCam").apply { start() }
        val handler = Handler(thread.looper)
        val reader = ImageReader.newInstance(640, 480, ImageFormat.JPEG, 1)
        val cleanedUp = AtomicBoolean(false)

        var cameraRef: CameraDevice? = null

        fun cleanupAndResume() {
            if (!cleanedUp.compareAndSet(false, true)) return
            try { reader.setOnImageAvailableListener(null, null) } catch (_: Exception) {}
            try { cameraRef?.close() } catch (_: Exception) {}
            try { reader.close() } catch (_: Exception) {}
            try { thread.quitSafely() } catch (_: Exception) {}
            if (wasStreaming && prevFrameCb != null && prevErrCb != null) {
                Handler(Looper.getMainLooper()).postDelayed({
                    startLiveStream(context.applicationContext, prevFront, prevFrameCb, prevErrCb)
                }, 350L)
            }
        }

        reader.setOnImageAvailableListener({ r ->
            val img = try { r.acquireLatestImage() } catch (_: Exception) { null }
            try {
                if (img != null) {
                    val buf = img.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bmp != null) {
                        val rotated = rotateBitmap(bmp, sensorOrient, useFront)
                        val out = ByteArrayOutputStream()
                        rotated.compress(Bitmap.CompressFormat.JPEG, 60, out)
                        rotated.recycle()
                        onResult(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                    } else {
                        onResult(null)
                    }
                } else {
                    onResult(null)
                }
            } catch (e: Exception) {
                onError("Fotoğraf işleme hatası: ${e.message}")
            } finally {
                try { img?.close() } catch (_: Exception) {}
                cleanupAndResume()
            }
        }, handler)

        try {
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraRef = camera
                    try {
                        val surface = reader.surface
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    try {
                                        val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                                            addTarget(surface)
                                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                        }
                                        session.capture(req.build(), null, handler)
                                    } catch (e: Exception) {
                                        onError("Çekim hatası: ${e.message}")
                                        cleanupAndResume()
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    onError("Kamera oturumu açılamadı")
                                    cleanupAndResume()
                                }
                            },
                            handler
                        )
                    } catch (e: Exception) {
                        onError("Kamera hatası: ${e.message}")
                        cleanupAndResume()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    cleanupAndResume()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    onError("Kamera hata kodu: $error")
                    cleanupAndResume()
                }
            }, handler)
        } catch (e: SecurityException) {
            onError("Kamera izni reddedildi")
            cleanupAndResume()
        } catch (e: Exception) {
            onError("Kamera açılamadı: ${e.message}")
            cleanupAndResume()
        }
    }

    private fun yuv420ToNv21(image: Image): ByteArray {
        val width = image.width
        val height = image.height
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride

        val nv21 = ByteArray(width * height * 3 / 2)
        var pos = 0

        if (yPixelStride == 1 && yRowStride == width && yBuf.remaining() >= width * height) {
            yBuf.get(nv21, 0, width * height)
            pos = width * height
        } else {
            val rowData = ByteArray(yRowStride)
            for (row in 0 until height) {
                yBuf.position(row * yRowStride)
                val len = minOf(yRowStride, yBuf.remaining())
                yBuf.get(rowData, 0, len)
                if (yPixelStride == 1) {
                    System.arraycopy(rowData, 0, nv21, pos, minOf(width, len))
                } else {
                    for (col in 0 until width) {
                        val idx = col * yPixelStride
                        if (idx < len) nv21[pos + col] = rowData[idx]
                    }
                }
                pos += width
            }
        }

        val chromaHeight = height / 2
        val chromaWidth = width / 2
        val uRowData = ByteArray(uRowStride)
        val vRowData = ByteArray(vRowStride)

        for (row in 0 until chromaHeight) {
            val uRowOffset = row * uRowStride
            val vRowOffset = row * vRowStride
            if (uRowOffset >= uBuf.limit() || vRowOffset >= vBuf.limit()) break
            uBuf.position(uRowOffset)
            vBuf.position(vRowOffset)
            val uLen = minOf(uRowStride, uBuf.remaining())
            val vLen = minOf(vRowStride, vBuf.remaining())
            uBuf.get(uRowData, 0, uLen)
            vBuf.get(vRowData, 0, vLen)

            for (col in 0 until chromaWidth) {
                val vIdx = col * vPixelStride
                val uIdx = col * uPixelStride
                nv21[pos++] = if (vIdx < vLen) vRowData[vIdx] else 0
                nv21[pos++] = if (uIdx < uLen) uRowData[uIdx] else 0
            }
        }
        return nv21
    }

    private fun yuvToRotatedJpeg(image: Image, sensorOrient: Int, mirror: Boolean, quality: Int): ByteArray? {
        val nv21 = yuv420ToNv21(image)

        val yuv = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
        val rawOut = ByteArrayOutputStream()
        yuv.compressToJpeg(Rect(0, 0, image.width, image.height), quality, rawOut)
        val rawBytes = rawOut.toByteArray()

        if (sensorOrient == 0 && !mirror) return rawBytes

        val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null
        val rotated = rotateBitmap(bmp, sensorOrient, mirror)
        val out = ByteArrayOutputStream()
        rotated.compress(Bitmap.CompressFormat.JPEG, quality, out)
        rotated.recycle()
        return out.toByteArray()
    }

    private fun rotateBitmap(bmp: Bitmap, degrees: Int, mirror: Boolean): Bitmap {
        if (degrees == 0 && !mirror) return bmp
        val m = Matrix().apply {
            if (degrees != 0) postRotate(degrees.toFloat())
            if (mirror) postScale(-1f, 1f)
        }
        val res = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (res !== bmp) bmp.recycle()
        return res
    }
}
