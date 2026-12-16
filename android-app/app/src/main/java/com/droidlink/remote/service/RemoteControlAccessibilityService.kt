package com.droidlink.remote.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class RemoteControlAccessibilityService : AccessibilityService() {

    private val bgExecutor = Executors.newSingleThreadExecutor()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        if (SavedDevices.getSavedRole(this) == "target" &&
            SavedDevices.isAutoConnectEnabled(this) &&
            !TargetConnectionService.isRunning
        ) {
            try {
                ContextCompat.startForegroundService(this, Intent(this, TargetConnectionService::class.java))
            } catch (_: Exception) {
            }
        }
        onReady?.invoke()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        // Sistem geri bildirimi kesintisinde servis bağlantısı kopmaz; instance korunur.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
        bgExecutor.shutdownNow()
    }

    private fun getScreenDimensions(): Pair<Int, Int> {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val wm = getSystemService(WINDOW_SERVICE) as WindowManager
                val bounds = wm.currentWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width() to bounds.height()
                }
            } else {
                val dm = getSystemService(DISPLAY_SERVICE) as DisplayManager
                val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
                if (display != null) {
                    val metrics = DisplayMetrics()
                    @Suppress("DEPRECATION")
                    display.getRealMetrics(metrics)
                    if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                        return metrics.widthPixels to metrics.heightPixels
                    }
                }
            }
        } catch (_: Exception) {
        }
        val m = resources.displayMetrics
        return m.widthPixels.coerceAtLeast(1) to m.heightPixels.coerceAtLeast(1)
    }

    fun captureFallbackFrame(onBase64: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                bgExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hb = screenshot.hardwareBuffer
                        try {
                            val hwBmp = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)
                            if (hwBmp != null) {
                                val soft = hwBmp.copy(Bitmap.Config.ARGB_8888, false)
                                hwBmp.recycle()
                                if (soft != null) {
                                    val targetW = 640
                                    val targetH = (soft.height * targetW / soft.width.coerceAtLeast(1)).coerceAtLeast(1)
                                    val scaled = Bitmap.createScaledBitmap(soft, targetW, targetH, true)
                                    soft.recycle()
                                    val out = ByteArrayOutputStream()
                                    scaled.compress(Bitmap.CompressFormat.JPEG, 74, out)
                                    scaled.recycle()
                                    onBase64(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            try { hb.close() } catch (_: Exception) {}
                        }
                    }

                    override fun onFailure(errorCode: Int) {}
                }
            )
        } catch (_: Exception) {
        }
    }

    fun performTap(xRatio: Float, yRatio: Float, durationMs: Long = 60L) {
        val (w, h) = getScreenDimensions()
        val x = (xRatio.coerceIn(0f, 1f) * w).coerceIn(1f, (w - 1).coerceAtLeast(1).toFloat())
        val y = (yRatio.coerceIn(0f, 1f) * h).coerceIn(1f, (h - 1).coerceAtLeast(1).toFloat())
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(40L, 1200L))
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun performSwipe(x1Ratio: Float, y1Ratio: Float, x2Ratio: Float, y2Ratio: Float, durationMs: Long = 280L) {
        val (w, h) = getScreenDimensions()
        val maxW = (w - 1).coerceAtLeast(1).toFloat()
        val maxH = (h - 1).coerceAtLeast(1).toFloat()
        val x1 = (x1Ratio.coerceIn(0f, 1f) * w).coerceIn(1f, maxW)
        val y1 = (y1Ratio.coerceIn(0f, 1f) * h).coerceIn(1f, maxH)
        val x2 = (x2Ratio.coerceIn(0f, 1f) * w).coerceIn(1f, maxW)
        val y2 = (y2Ratio.coerceIn(0f, 1f) * h).coerceIn(1f, maxH)
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun executeSystemAction(action: String) {
        when (action) {
            "BACK" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "HOME" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "RECENTS" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "LOCK" -> performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            "POWER_MENU" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
        }
    }

    fun typeText(text: String): Boolean {
        val node = findInputNode() ?: return false
        if (node.isPassword) return false
        val cur = currentText(node)
        val selStart = node.textSelectionStart
        val selEnd = node.textSelectionEnd
        val next = if (selStart >= 0 && selEnd >= selStart && selEnd <= cur.length) {
            cur.substring(0, selStart) + text + cur.substring(selEnd)
        } else {
            cur + text
        }
        return setText(node, next)
    }

    fun deleteLast(): Boolean {
        val node = findInputNode() ?: return false
        if (node.isPassword) return false
        val cur = currentText(node)
        if (cur.isEmpty()) return true
        val selStart = node.textSelectionStart
        val selEnd = node.textSelectionEnd
        val next = when {
            selStart >= 0 && selEnd > selStart && selEnd <= cur.length ->
                cur.removeRange(selStart, selEnd)
            selStart > 0 && selStart <= cur.length ->
                cur.removeRange(selStart - 1, selStart)
            else -> cur.dropLast(1)
        }
        return setText(node, next)
    }

    fun pressEnter(): Boolean {
        val node = findInputNode() ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        } else {
            false
        }
    }

    private fun findInputNode(): AccessibilityNodeInfo? =
        rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)

    private fun currentText(node: AccessibilityNodeInfo): String =
        if (node.isShowingHintText) "" else (node.text?.toString() ?: "")

    private fun setText(node: AccessibilityNodeInfo, value: String): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    companion object {
        @Volatile
        var instance: RemoteControlAccessibilityService? = null
            private set
        @Volatile
        var onReady: (() -> Unit)? = null
    }
}
