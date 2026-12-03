package dev.mau.assistant.device

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** One interesting on-screen node, numbered for the model. Same shape as the Python spike's screen.py. */
class Element(
    var id: Int,
    val cls: String,
    val text: String,
    val desc: String,
    val resId: String,
    val bounds: Rect,
    val clickable: Boolean,
    val longClickable: Boolean,
    val scrollable: Boolean,
    val editable: Boolean,
    val checkable: Boolean,
    val checked: Boolean,
    val selected: Boolean,
    val focused: Boolean,
    val node: AccessibilityNodeInfo?,
) {
    val centerX get() = bounds.centerX()
    val centerY get() = bounds.centerY()
    val label: String get() = (text.ifBlank { desc.ifBlank { resId.substringAfterLast('/') } }).trim()
    val area get() = bounds.width().toLong() * bounds.height()

    fun render(): String = buildString {
        append("[$id] ${cls.substringAfterLast('.')}")
        if (text.isNotBlank()) append(" \"${clip(text)}\"")
        if (desc.isNotBlank() && desc != text) append(" desc=\"${clip(desc)}\"")
        if (text.isBlank() && desc.isBlank() && resId.isNotBlank()) append(" id=${resId.substringAfterLast('/')}")
        val flags = listOfNotNull(
            "click".takeIf { clickable }, "longclick".takeIf { longClickable }, "scroll".takeIf { scrollable },
            "edit".takeIf { editable }, (if (checked) "checked" else "unchecked").takeIf { checkable },
            "selected".takeIf { selected }, "focused".takeIf { focused },
        )
        if (flags.isNotEmpty()) append(" {${flags.joinToString(",")}}")
        append(" @($centerX,$centerY)")
    }

    private fun clip(s: String, n: Int = 80): String {
        val one = s.split(Regex("\\s+")).joinToString(" ")
        return if (one.length <= n) one else one.take(n - 1) + "…"
    }
}

data class ScreenState(val pkg: String, val width: Int, val height: Int, val elements: List<Element>) {
    fun render(): String = "App: $pkg | screen ${width}x$height px | ${elements.size} elements\n" +
        elements.joinToString("\n") { it.render() }

    /** Smallest clickable element containing the point (what a tap would hit). */
    fun elementAt(x: Int, y: Int): Element? {
        val hits = elements.filter { it.bounds.contains(x, y) }
        return (hits.filter { it.clickable }.ifEmpty { hits }).minByOrNull { it.area }
    }
}

object ScreenParser {
    fun parse(windows: List<AccessibilityWindowInfo>, ownPkg: String, width: Int, height: Int, activePkg: String): ScreenState {
        val out = ArrayList<Element>()
        // Bottom-most window first so dialogs/sheets (higher layers) come last in each row group.
        for (w in windows.sortedBy { it.layer }) {
            if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD || w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue
            val root = w.root ?: continue
            if (root.packageName?.toString() == ownPkg) continue
            walk(root, out, width, height, 0)
        }
        out.sortWith(compareBy({ it.bounds.top }, { it.bounds.left }))
        out.forEachIndexed { i, e -> e.id = i + 1 }
        return ScreenState(activePkg, width, height, out)
    }

    private fun walk(n: AccessibilityNodeInfo, out: MutableList<Element>, w: Int, h: Int, depth: Int) {
        if (depth > 60 || !n.isVisibleToUser) return
        val r = Rect().also { n.getBoundsInScreen(it) }
        r.intersect(0, 0, w, h)
        if (r.width() >= 4 && r.height() >= 4) {
            val cls = n.className?.toString() ?: ""
            val text = n.text?.toString() ?: ""
            val desc = n.contentDescription?.toString() ?: ""
            val el = Element(
                0, cls, text, desc, n.viewIdResourceName ?: "", r,
                n.isClickable, n.isLongClickable, n.isScrollable, n.isEditable || cls.endsWith("EditText"),
                n.isCheckable, n.isChecked, n.isSelected, n.isFocused, n,
            )
            if (el.clickable || el.longClickable || el.scrollable || el.editable || el.checkable || text.isNotBlank() || desc.isNotBlank()) {
                out.add(el)
            }
        }
        for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, out, w, h, depth + 1) }
    }
}
