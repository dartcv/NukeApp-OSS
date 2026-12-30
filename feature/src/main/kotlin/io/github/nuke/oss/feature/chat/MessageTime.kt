package io.github.nuke.oss.feature.chat

import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import io.github.nuke.oss.feature.api.FeatureEntry
import io.github.nuke.oss.feature.api.FeatureScope
import io.github.nuke.oss.feature.api.after
import io.github.nuke.oss.feature.api.stringOption
import io.github.nuke.oss.feature.common.AddedViews
import io.github.nuke.oss.feature.common.colorOf
import io.github.nuke.oss.feature.common.dateText
import io.github.nuke.oss.query.defs.ChatScreenQueries
import io.github.nuke.oss.runtime.annotation.Category
import io.github.nuke.oss.runtime.annotation.Feature
import io.github.nuke.oss.runtime.annotation.Optional
import io.github.nuke.oss.runtime.annotation.Requires
import io.github.nuke.oss.runtime.hook.Outcome

/** Writes below every message when it was sent. */
@Feature(id = "chat.message_time", category = Category.CHAT, hotToggle = true)
@Requires(queries = [ChatScreenQueries.Message::class, ChatScreenQueries.Adapter::class, ChatScreenQueries.CreateRow::class, ChatScreenQueries.BindRow::class])
@Optional(queries = [ChatScreenQueries.MeasureDrawnRow::class, ChatScreenQueries.PartOfDrawnRow::class])
object MessageTime : FeatureEntry {

    val format = stringOption(maxLength = 64)
    val color = stringOption(maxLength = 9)

    private const val TAG = "nuke:message_time"

    override fun FeatureScope.install() {
        val added = AddedViews(this)
        val drawn = drawnRows()
        val lines = RowOverlays<RowLine>(this)
        if (drawn != null) after(ChatScreenQueries.MeasureDrawnRow) { if (outcome is Outcome.Returned) lines[receiver]?.extend() }
        watchHolders { holder, row, message ->
            val isDrawn = drawn != null && row in drawn && row is ViewGroup
            val text = message.createdAt?.let { dateText(it, config[format].ifBlank { "yyyy-MM-dd HH:mm:ss" }) }
            if (text == null) {
                if (isDrawn) lines.remove(row)
                return@watchHolders
            }
            val label = if (isDrawn) {
                val line = lines[row]?.apply { write(text) } ?: lines.show(row, RowLine(row, isDrawn = true, text))
                line.sides = { drawn.bubbleOf(holder)?.let { if (message.isOwn) 0 to it.right else it.left to row.width } }
                layOutAgain(drawn, holder, row)
                line.label
            } else {
                val column = Bubble.of(row)?.column ?: return@watchHolders
                column.findViewWithTag(TAG) ?: TextView(column.context).also {
                    it.tag = TAG
                    it.textSize = 11f
                    added.add(it, column)
                }.apply { this.text = text }
            }
            label.setTextColor(colorOf(config[color]) ?: Color.GRAY)
            label.gravity = if (message.isOwn) Gravity.END else Gravity.START
        }
    }
}
