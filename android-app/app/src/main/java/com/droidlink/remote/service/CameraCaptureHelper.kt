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

    fun isStreaming(): Boolean = streaming.get()

    fun stopLiveStream() {
        streaming.set(false)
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
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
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
                img.close()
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
            return
        }

        val sensorOrient = manager.getCameraCharacteristics(cameraId)
            .get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0

        val thread = HandlerThread("DroidLinkCam").apply { start() }
        val handler = Handler(thread.looper)
        val reader = ImageReader.newInstance(640, 480, ImageFormat.JPEG, 1)

        var cameraRef: CameraDevice? = null

        fun cleanup() {
            try { cameraRef?.close() } catch (_: Exception) {}
            try { reader.close() } catch (_: Exception) {}
            try { thread.quitSafely() } catch (_: Exception) {}
        }

        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage()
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
                img?.close()
                cleanup()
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
                                        cleanup()
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    onError("Kamera oturumu açılamadı")
                                    cleanup()
                                }
                            },
                            handler
                        )
                    } catch (e: Exception) {
                        onError("Kamera hatası: ${e.message}")
                        cleanup()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    cleanup()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    onError("Kamera hata kodu: $error")
                    cleanup()
                }
            }, handler)
        } catch (e: SecurityException) {
            onError("Kamera izni reddedildi")
            cleanup()
        } catch (e: Exception) {
            onError("Kamera açılamadı: ${e.message}")
            cleanup()
        }
    }

    private fun yuvToRotatedJpeg(image: Image, sensorOrient: Int, mirror: Boolean, quality: Int): ByteArray? {
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val ySize = yPlane.buffer.remaining()
        val uSize = uPlane.buffer.remaining()
        val vSize = vPlane.buffer.remaining()

        val nv21 = ByteArray(ySize + uSize + vSize)
        yPlane.buffer.get(nv21, 0, ySize)
        vPlane.buffer.get(nv21, ySize, vSize)
        uPlane.buffer.get(nv21, ySize + vSize, uSize)

        val yuv = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
        val rawOut = ByteArrayOutputStream()
        yuv.compressToJpeg(Rect(0, 0, image.width, image.height), quality, rawOut)
        val rawBytes = rawOut.toByteArray()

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
