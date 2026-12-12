package com.droidlink.remote.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class RemoteControlAccessibilityService : AccessibilityService() {

    private val bgExecutor = Executors.newSingleThreadExecutor()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        onReady?.invoke()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        instance = null
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        bgExecutor.shutdownNow()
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
                                    val targetW = 360
                                    val targetH = (soft.height * targetW / soft.width.coerceAtLeast(1)).coerceAtLeast(1)
                                    val scaled = Bitmap.createScaledBitmap(soft, targetW, targetH, true)
                                    soft.recycle()
                                    val out = ByteArrayOutputStream()
                                    scaled.compress(Bitmap.CompressFormat.JPEG, 44, out)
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

    fun performTap(xRatio: Float, yRatio: Float) {
        val metrics = resources.displayMetrics
        val x = xRatio.coerceIn(0f, 1f) * metrics.widthPixels
        val y = yRatio.coerceIn(0f, 1f) * metrics.heightPixels
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun performSwipe(x1Ratio: Float, y1Ratio: Float, x2Ratio: Float, y2Ratio: Float, durationMs: Long = 280L) {
        val metrics = resources.displayMetrics
        val x1 = x1Ratio.coerceIn(0f, 1f) * metrics.widthPixels
        val y1 = y1Ratio.coerceIn(0f, 1f) * metrics.heightPixels
        val x2 = x2Ratio.coerceIn(0f, 1f) * metrics.widthPixels
        val y2 = y2Ratio.coerceIn(0f, 1f) * metrics.heightPixels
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
        return setText(node, currentText(node) + text)
    }

    fun deleteLast(): Boolean {
        val node = findInputNode() ?: return false
        if (node.isPassword) return false
        val cur = currentText(node)
        return if (cur.isEmpty()) true else setText(node, cur.dropLast(1))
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
