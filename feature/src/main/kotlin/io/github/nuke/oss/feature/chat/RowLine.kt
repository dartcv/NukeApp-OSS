package io.github.nuke.oss.feature.chat

import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.view.ViewGroupOverlay
import android.widget.TextView
import io.github.nuke.oss.feature.common.dp
import io.github.nuke.oss.host.reflect.Members
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Main thread. A line of text below a message. The room for it comes from the padding, or from [extend] in rows that ignore
 * theirs. Several features may have one in the same row: the first stands highest.
 */
internal class RowLine(row: ViewGroup, private val isDrawn: Boolean, text: String) : RowOverlay(row) {
    /** Where the line may go from and to; null hides it. */
    var sides: () -> Pair<Int, Int>? = { row.paddingLeft to maxOf(row.paddingLeft, row.width - row.paddingRight) }
    val label = TextView(row.context).apply {
        textSize = 11f
        isSingleLine = true
        context.dp(3f).toInt().let { setPadding(it, it, it, it) }
    }
    private val padding = row.paddingBottom
    private var height = 0
    private var isShown = true

    init {
        write(text)
    }

    /** In a drawn row this may change; the row has to be laid out again. */
    fun write(text: String) {
        label.text = text
        label.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        height = label.measuredHeight
    }

    override fun show() {
        LINES.getOrPut(row, ::ArrayList) += WeakReference(this)
        if (!isDrawn) row.setPadding(row.paddingLeft, row.paddingTop, row.paddingRight, padding + height)
        super.show()
    }

    override fun attach(overlay: ViewGroupOverlay) = overlay.add(label)

    override fun detach(overlay: ViewGroupOverlay) = overlay.remove(label)

    override fun place() {
        val (left, right) = sides() ?: return
        val later = LINES[row].orEmpty().mapNotNull { it.get() }.dropWhile { it !== this }.drop(1)
        val top = maxOf(0, row.height - padding - height - later.filter { it.isShown }.sumOf { it.height })
        label.measure(MeasureSpec.makeMeasureSpec(maxOf(0, right - left), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        label.layout(left, top, right, top + height)
    }

    /** After a drawn row has measured itself. */
    fun extend() {
        if (!isDrawn) return
        isShown = sides() != null
        label.visibility = if (isShown) View.VISIBLE else View.INVISIBLE
        if (!isShown) return
        val taller = minOf(row.measuredHeight + height, View.MEASURED_SIZE_MASK) or (row.measuredHeightAndState and View.MEASURED_STATE_MASK)
        Members.call(row, "setMeasuredDimension", row.measuredWidthAndState, taller)
    }

    override fun remove() {
        LINES[row]?.removeAll { it.get().let { line -> line == null || line === this } }
        if (!isDrawn && row.paddingBottom == padding + height) row.setPadding(row.paddingLeft, row.paddingTop, row.paddingRight, padding)
        super.remove()
    }

    private companion object {
        /** From top to bottom, of all features. */
        val LINES = WeakHashMap<View, MutableList<WeakReference<RowLine>>>()
    }
}
