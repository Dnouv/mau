package dev.mau.assistant.device

import dev.mau.assistant.core.Brand

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import dev.mau.assistant.control.AgentBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * Mau's eyes and hands. Only acts when the agent calls it during a task; it never acts on its own
 * from accessibility events. While a task runs, a floating STOP pill is shown (accessibility overlay,
 * no extra permission needed).
 */
class AgentA11yService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
        android.util.Log.i("MauA11y", "service connected")
    }

    override fun onDestroy() {
        hideOverlay()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    // ---- observation --------------------------------------------------------------
    fun screenSize(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        val b = wm.currentWindowMetrics.bounds
        return b.width() to b.height()
    }

    fun activePackage(): String = rootInActiveWindow?.packageName?.toString() ?: "unknown"

    fun observe(): ScreenState {
        val (w, h) = screenSize()
        return ScreenParser.parse(windows ?: emptyList(), packageName, w, h, activePackage())
    }

    /** JPEG of the screen, scaled to [maxHeight]. Null on secure (FLAG_SECURE) screens or errors. */
    suspend fun screenshotJpeg(maxHeight: Int = 1280, quality: Int = 70): Pair<ByteArray, Int>? {
        val bmp = screenshotBitmap() ?: return null
        val scale = if (bmp.height > maxHeight) maxHeight.toFloat() / bmp.height else 1f
        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), maxHeight, true) else bmp
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray() to scaled.width
    }

    /** Full-resolution screenshot (STOP pill hidden while capturing). */
    suspend fun screenshotBitmap(): Bitmap? {
        withContext(Dispatchers.Main) { overlay?.alpha = 0f }
        delay(60)
        val bmp: Bitmap? = suspendCancellableCoroutine { cont ->
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                    val soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    result.hardwareBuffer.close()
                    if (cont.isActive) cont.resume(soft)
                }
                override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resume(null) }
            })
        }
        withContext(Dispatchers.Main) { overlay?.alpha = 1f }
        return bmp
    }

    // ---- actions ----------------------------------------------------------------------
    /** Prefer the node's own click (robust to layout shifts); fall back to a tap gesture. */
    suspend fun click(el: Element, long: Boolean = false): Boolean {
        var n: AccessibilityNodeInfo? = el.node
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var hops = 0
        while (n != null && hops < 4) {
            if ((if (long) n.isLongClickable else n.isClickable) && n.performAction(action)) return true
            n = n.parent; hops++
        }
        return if (long) longPress(el.centerX, el.centerY) else tap(el.centerX, el.centerY)
    }

    suspend fun tap(x: Int, y: Int) = gesture(Path().apply { moveTo(x.toFloat(), y.toFloat()) }, 60)
    suspend fun longPress(x: Int, y: Int) = gesture(Path().apply { moveTo(x.toFloat(), y.toFloat()) }, 700)
    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long = 350) =
        gesture(Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }, ms)

    private suspend fun gesture(path: Path, ms: Long): Boolean = suspendCancellableCoroutine { cont ->
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(true) }
            override fun onCancelled(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(false) }
        }, null)
        if (!ok && cont.isActive) cont.resume(false)
    }

    /** Types into [el] (or the focused input). Unicode-safe, unlike adb `input text`. */
    suspend fun setText(el: Element?, text: String, append: Boolean = false): Boolean {
        var target = el?.node
        if (target == null || !target.isEditable) {
            el?.let { click(it) }
            delay(350)
            target = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: target
        }
        target ?: return false
        val value = if (append) (target.text?.toString() ?: "") + text else text
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun pressEnter(): Boolean {
        val f = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    fun back() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun recents() = performGlobalAction(GLOBAL_ACTION_RECENTS)

    // ---- STOP overlay -------------------------------------------------------------
    private var overlay: LinearLayout? = null
    private var overlayText: TextView? = null

    @SuppressLint("SetTextI18n")
    fun showOverlay(status: String) = mainExecutor.execute {
        val wm = getSystemService(WindowManager::class.java)
        if (overlay == null) {
            val dp = resources.displayMetrics.density
            val bg = GradientDrawable().apply { cornerRadius = 24 * dp; setColor(Color.argb(225, 20, 28, 45)) }
            overlayText = TextView(this).apply { setTextColor(Color.WHITE); textSize = 12f; maxLines = 1; setPadding((10 * dp).toInt(), 0, (8 * dp).toInt(), 0) }
            val stop = TextView(this).apply {
                text = "■ STOP"; setTextColor(Color.rgb(255, 120, 120)); textSize = 13f
                setPadding((10 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
                setOnClickListener { AgentBus.stopAll("Stopped from overlay") }
            }
            overlay = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = bg
                addView(overlayText); addView(stop)
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; x = (4 * dp).toInt() }
            runCatching { wm.addView(overlay, lp) }
        }
        overlayText?.text = "${Brand.name} · ${status.take(28)}"
    }

    // ---- floating cards (important messages, autopilot notices) -------------------------------
    private var card: LinearLayout? = null

    /** Hides the floating card only if it is still the one shown under [tag] (so we never hide a newer card). */
    fun hideCard(tag: String) = mainExecutor.execute { if (cardTag == tag) hideCardNow() }

    @Volatile private var cardTag = ""

    fun showCard(title: String, body: String, buttons: List<Pair<String, () -> Unit>>, autoHideMs: Long = 15_000, tag: String = "") = mainExecutor.execute {
        hideCardNow()
        cardTag = tag
        val wm = getSystemService(WindowManager::class.java)
        val dp = resources.displayMetrics.density
        val pad = (14 * dp).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = 20 * dp; setColor(Color.argb(245, 24, 30, 48)); setStroke((1.5f * dp).toInt(), Color.rgb(94, 234, 212)) }
            setPadding(pad, pad, pad, (8 * dp).toInt())
            elevation = 12 * dp
        }
        root.addView(TextView(this).apply { text = title; setTextColor(Color.WHITE); textSize = 15f; setTypeface(typeface, android.graphics.Typeface.BOLD) })
        root.addView(TextView(this).apply { text = body; setTextColor(Color.rgb(220, 225, 235)); textSize = 13.5f; maxLines = 6; setPadding(0, (4 * dp).toInt(), 0, (6 * dp).toInt()) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        (buttons + ("✕" to {})).forEach { (label, action) ->
            row.addView(TextView(this).apply {
                text = label; textSize = 13.5f; setTextColor(if (label == "✕") Color.rgb(170, 175, 190) else Color.rgb(94, 234, 212))
                setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                setOnClickListener { runCatching(action); hideCardNow() }
            })
        }
        root.addView(row)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP; y = (56 * dp).toInt(); horizontalMargin = 0.03f }
        runCatching { wm.addView(root, lp); card = root }.onFailure { android.util.Log.w("MauA11y", "showCard failed", it) }
        if (autoHideMs > 0) root.postDelayed({ if (card === root) hideCardNow() }, autoHideMs)
    }

    private fun hideCardNow() {
        card?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        card = null
    }

    fun hideOverlay() = mainExecutor.execute {
        overlay?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        overlay = null; overlayText = null
    }

    companion object {
        @Volatile var instance: AgentA11yService? = null
    }
}
