package io.github.nuke.oss.feature.danmaku

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import android.widget.TextView
import io.github.nuke.oss.feature.api.FeatureEntry
import io.github.nuke.oss.feature.api.FeatureScope
import io.github.nuke.oss.feature.api.before
import io.github.nuke.oss.feature.common.ObjectSearch
import io.github.nuke.oss.feature.common.ask
import io.github.nuke.oss.feature.common.copyText
import io.github.nuke.oss.feature.common.dp
import io.github.nuke.oss.feature.common.tree
import io.github.nuke.oss.host.reflect.Members
import io.github.nuke.oss.i18n.R
import io.github.nuke.oss.i18n.Strings
import io.github.nuke.oss.query.defs.DanmakuQueries
import io.github.nuke.oss.runtime.annotation.Category
import io.github.nuke.oss.runtime.annotation.Feature
import io.github.nuke.oss.runtime.annotation.Requires
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicReference

/** Adds "More" to what opens after a tap on a danmaku. It shows all that Douyin knows of it. */
@Feature(id = "danmaku.more_info", category = Category.DANMAKU, hotToggle = true)
@Requires(queries = [DanmakuQueries.Danmaku::class, DanmakuQueries.TapDanmaku::class, DanmakuQueries.Popover::class])
object MoreInfo : FeatureEntry {

    private const val TAG = "nuke:danmaku_more"
    private val USER = Regex("""\b(?:userId|user_id)=([^,)\s]+)""")

    override fun FeatureScope.install() {
        val danmaku = ObjectSearch(queries.clazz(DanmakuQueries.Danmaku))
        val tap = queries.method(DanmakuQueries.TapDanmaku)
        val taps = tap.declaringClass.declaredMethods.filter { it.name == tap.name && it.parameterCount > 0 && !it.isSynthetic }
        val show = queries.clazz(DanmakuQueries.Popover).declaredMethods.filter { method ->
            method.name == "show" && method.parameterCount == 3 && !method.isSynthetic &&
                method.parameterTypes.drop(1) == listOf(Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
        }
        check(taps.isNotEmpty() && show.isNotEmpty()) { "The bubble of a danmaku cannot be followed" }
        // Of the danmaku that the user touched last.
        val last = AtomicReference<String?>()
        before(*taps.toTypedArray()) { last.set((0 until args.size).firstNotNullOfOrNull { danmaku.find(args[it]) }?.let(::textOf)) }
        before(*show.toTypedArray()) {
            // It measures itself in there.
            ((receiver as? PopupWindow)?.contentView ?: receiver as? View)?.let { addEntry(it) { tell(last.get()) } }
        }
    }

    private fun FeatureScope.addEntry(bubble: View, onTap: () -> Unit) {
        val text = bubble.tree().firstOrNull { it.javaClass.simpleName == "DuxTextView" } ?: return
        val row = text.parent as? ViewGroup ?: return
        if (row.findViewWithTag<View>(TAG) != null) return
        val entry = TextView(row.context).apply {
            tag = TAG
            this.text = Strings.get(R.string.notice_danmaku_more)
            gravity = Gravity.CENTER
            setTextColor(-1)
            context.dp(5f).toInt().let { setPadding(it, 0, it, 0) }
            setOnClickListener { post(action = onTap) }
        }
        row.addView(entry, row.indexOfChild(text))
    }

    private fun FeatureScope.tell(printed: String?) {
        if (printed == null) return ui.toast(R.string.notice_danmaku_unknown)
        ask(R.string.notice_danmaku_title, printed, R.string.notice_danmaku_copy) { ui.activity?.copyText(userOf(printed) ?: printed) }
    }

    /**
     * As Douyin prints it. Since 41.7.0 that has the values without their names; those come from the description that the
     * danmaku's JSON is read with, which has them in the same order.
     */
    internal fun textOf(danmaku: Any): String {
        val printed = (Members.callOrNull(danmaku, "getObjects") as? Array<*>)?.toList() ?: return danmaku.toString()
        // The first one is the name of the class.
        val values = printed.drop(1)
        val names = namesOf(danmaku.javaClass)?.takeIf { it.size == values.size } ?: return danmaku.toString()
        return names.zip(values).joinToString(prefix = "${printed.first()}(", postfix = ")") { (name, value) -> "$name=$value" }
    }

    private fun namesOf(type: Class<*>): List<String>? {
        val companion = type.declaredFields.firstOrNull { it.name == "Companion" && Modifier.isStatic(it.modifiers) }?.apply { isAccessible = true }?.get(null)
        val description = companion?.let { Members.callOrNull(it, "serializer") }?.let { Members.callOrNull(it, "getDescriptor") } ?: return null
        val count = Members.callOrNull(description, "getElementsCount") as? Int ?: return null
        return List(count) { Members.callOrNull(description, "getElementName", it) as? String ?: return null }
    }

    internal fun userOf(printed: String): String? = USER.find(printed)?.groupValues?.get(1)
}
