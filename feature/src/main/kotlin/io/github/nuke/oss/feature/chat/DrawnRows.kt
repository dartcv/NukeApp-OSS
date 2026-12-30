package io.github.nuke.oss.feature.chat

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroupOverlay
import io.github.nuke.oss.feature.api.FeatureScope
import io.github.nuke.oss.feature.common.onCloseUi
import io.github.nuke.oss.feature.common.retry
import io.github.nuke.oss.query.defs.ChatScreenQueries
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap

/**
 * Main thread. The rows that an engine of Douyin's own draws into one view each. No part of such a message is a view, so
 * what a feature adds is a [RowOverlay], and Douyin tells where the bubble is.
 */
internal class DrawnRows(private val view: Class<*>, private val partOf: Method) {
    private val contents = WeakHashMap<Class<*>, Field>()

    operator fun contains(row: View): Boolean = view.isInstance(row)

    /** The bubble in the row of [holder]; null before Douyin has put it there, and where there is none, such as in a date. */
    fun bubbleOf(holder: Any): Rect? {
        val content = contents.getOrPut(holder.javaClass) { contentOf(holder.javaClass) }.get(holder) ?: return null
        return partOf.invoke(content, ChatScreenQueries.BUBBLE) as Rect?
    }

    private fun contentOf(holder: Class<*>): Field = generateSequence(holder) { it.superclass }.flatMap { it.declaredFields.asSequence() }
        .first { it.type == partOf.declaringClass && !Modifier.isStatic(it.modifiers) }.apply { isAccessible = true }
}

/** Null where Douyin draws no rows, or not in a way that is known. */
internal fun FeatureScope.drawnRows(): DrawnRows? {
    if (!isAvailable(ChatScreenQueries.MeasureDrawnRow) || !isAvailable(ChatScreenQueries.PartOfDrawnRow)) return null
    return DrawnRows(queries.method(ChatScreenQueries.MeasureDrawnRow).declaringClass, queries.method(ChatScreenQueries.PartOfDrawnRow).apply { isAccessible = true })
}

/** Lays [row] out for what it shows from now on, and again if the bubble comes later than that. */
internal fun FeatureScope.layOutAgain(rows: DrawnRows, holder: Any, row: View) {
    row.requestLayout()
    if (rows.bubbleOf(holder) == null) retry(attempts = 10, delayMs = 100) { (rows.bubbleOf(holder) != null).also { if (it) row.requestLayout() } }
}

/** Main thread. Something over a row, where Douyin does not find it among the children. It finds its place after each layout. */
internal abstract class RowOverlay(protected val row: ViewGroup) {
    private val onLayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }

    open fun show() {
        attach(row.overlay)
        row.addOnLayoutChangeListener(onLayout)
        row.requestLayout()
        place()
    }

    open fun remove() {
        row.removeOnLayoutChangeListener(onLayout)
        detach(row.overlay)
        row.requestLayout()
        row.invalidate()
    }

    protected abstract fun attach(overlay: ViewGroupOverlay)
    protected abstract fun detach(overlay: ViewGroupOverlay)
    protected abstract fun place()
}

/** The overlays of one feature, one for a row at most; they go with the feature. Only their rows keep them, which they know. */
internal class RowOverlays<T : RowOverlay>(scope: FeatureScope) {
    private val all = WeakHashMap<Any, WeakReference<T>>()

    init {
        scope.onCloseUi { all.keys.toList().forEach(::remove) }
    }

    operator fun get(row: Any?): T? = all[row]?.get()

    fun show(row: ViewGroup, overlay: T): T {
        remove(row)
        all[row] = WeakReference(overlay)
        return overlay.also { it.show() }
    }

    fun remove(row: Any) {
        all.remove(row)?.get()?.remove()
    }
}
