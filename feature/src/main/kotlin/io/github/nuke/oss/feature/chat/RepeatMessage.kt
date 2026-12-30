package io.github.nuke.oss.feature.chat

import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.view.ViewGroupOverlay
import io.github.nuke.oss.feature.api.FeatureEntry
import io.github.nuke.oss.feature.api.FeatureScope
import io.github.nuke.oss.feature.api.before
import io.github.nuke.oss.feature.common.AddedViews
import io.github.nuke.oss.host.reflect.HostProxy
import io.github.nuke.oss.host.reflect.Members
import io.github.nuke.oss.i18n.R
import io.github.nuke.oss.query.defs.ChatScreenQueries
import io.github.nuke.oss.runtime.annotation.Category
import io.github.nuke.oss.runtime.annotation.Feature
import io.github.nuke.oss.runtime.annotation.Optional
import io.github.nuke.oss.runtime.annotation.Requires
import java.lang.reflect.Modifier
import java.util.UUID

/** Puts a "+1" beside every message that sends the same into the chat again. */
@Feature(id = "chat.repeat_message", category = Category.CHAT, hotToggle = true)
@Requires(
    queries = [
        ChatScreenQueries.Message::class, ChatScreenQueries.Adapter::class, ChatScreenQueries.CreateRow::class, ChatScreenQueries.BindRow::class,
        ChatScreenQueries.NewMessage::class, ChatScreenQueries.SendStep::class,
    ],
)
@Optional(queries = [ChatScreenQueries.MeasureDrawnRow::class, ChatScreenQueries.TouchDrawnRow::class, ChatScreenQueries.PartOfDrawnRow::class])
object RepeatMessage : FeatureEntry {

    private val COPIED = listOf("Content", "ConversationId", "ConversationType", "MsgType")

    override fun FeatureScope.install() {
        val send = sender()
        val added = AddedViews(this)
        val drawn = drawnRows()?.takeIf { isAvailable(ChatScreenQueries.TouchDrawnRow) }
        val overlays = RowOverlays<MarkOverlay>(this)
        if (drawn != null) before(ChatScreenQueries.TouchDrawnRow) {
            if ((args[0] as? MotionEvent)?.let { overlays[receiver]?.mark?.takes(it) } == true) returnEarly(true)
        }
        watchHolders { holder, row, message ->
            val isDrawn = drawn != null && row in drawn && row is ViewGroup
            val mark = if (isDrawn) (overlays[row] ?: overlays.show(row, MarkOverlay(row) { drawn.bubbleOf(holder) })).mark else markIn(row, added)
            mark?.isOwn = message.isOwn
            mark?.onTap = { post { send(message) } }
            if (isDrawn) layOutAgain(drawn, holder, row)
        }
    }

    /** Null for a row without a bubble. */
    private fun markIn(row: View, added: AddedViews): RepeatMark? {
        val bubble = Bubble.of(row) ?: return null
        val place = bubble.row ?: return null
        place.findViewWithTag<RepeatMark>(RepeatMark.TAG)?.let { return it }
        val column = bubble.column
        val mark = RepeatMark(row.context) { Rect(column.left, column.top, column.right, column.top + bubble.view.bottom) }
        mark.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        column.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> mark.place() }
        added.add(mark, place)
        return mark
    }

    private class MarkOverlay(row: ViewGroup, bubble: () -> Rect?) : RowOverlay(row) {
        val mark = RepeatMark(row.context, bubble).apply {
            measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
            layout(0, 0, measuredWidth, measuredHeight)
        }

        override fun attach(overlay: ViewGroupOverlay) = overlay.add(mark)
        override fun detach(overlay: ViewGroupOverlay) = overlay.remove(mark)
        override fun place() = mark.place()
    }

    /** Sends a copy of a message as Douyin sends any other. */
    internal fun FeatureScope.sender(): (ChatMessage) -> Unit {
        val step = queries.method(ChatScreenQueries.SendStep).apply { isAccessible = true }
        check(step.parameterTypes[0] == queries.clazz(ChatScreenQueries.Message) && step.parameterTypes[2].isInterface) { "Messages are sent in another way" }
        val create = queries.constructor(ChatScreenQueries.NewMessage).apply { isAccessible = true }
        val single = step.declaringClass.declaredFields.first { Modifier.isStatic(it.modifiers) && it.type == step.declaringClass }.apply { isAccessible = true }
        val listener = HostProxy.create(step.parameterTypes[2]) { method, _ -> if (method.name == "onFailure") ui.toast(R.string.notice_repeat_failed) }
        return send@{ message ->
            if (message.content == null) return@send ui.toast(R.string.notice_repeat_failed)
            val copy = create.newInstance()
            Members.call(copy, "setUuid", UUID.randomUUID().toString())
            for (name in COPIED) Members.call(copy, "set$name", message.read("get$name"))
            step.invoke(checkNotNull(single.get(null)) { "Nothing sends messages yet" }, copy, LinkedHashMap<Any?, Any?>(), listener, 0, null)
        }
    }
}
