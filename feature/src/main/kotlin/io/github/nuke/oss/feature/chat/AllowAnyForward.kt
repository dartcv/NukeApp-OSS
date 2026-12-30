package io.github.nuke.oss.feature.chat

import io.github.nuke.oss.feature.api.FeatureEntry
import io.github.nuke.oss.feature.api.FeatureScope
import io.github.nuke.oss.feature.api.mapResult
import io.github.nuke.oss.query.defs.ChatQueries
import io.github.nuke.oss.runtime.annotation.Category
import io.github.nuke.oss.runtime.annotation.Feature
import io.github.nuke.oss.runtime.annotation.Requires

/** Every message can be forwarded. */
@Feature(id = "chat.allow_any_forward", category = Category.CHAT, hotToggle = true)
@Requires(queries = [ChatQueries.CanForward::class, ChatQueries.ForwardName::class])
object AllowAnyForward : FeatureEntry {
    override fun FeatureScope.install() {
        val name = queries.method(ChatQueries.ForwardName).apply { isAccessible = true }
        val all = queries.methods(ChatQueries.CanForward).filterNot { it.isBridge || it.isSynthetic }
        // Those that take nothing ask about the action itself, not about a message.
        val checks = if (all.distinctBy { it.name }.size == 1) all else all.filter { it.parameterCount > 0 }
        // Another name would be another question about the message.
        check(checks.distinctBy { it.name }.size == 1) { "The action has several checks: $all" }
        // Douyin's build puts several actions into one class, which tells them apart by a number.
        mapResult<Boolean>(*checks.toTypedArray()) { own -> own || name.invoke(receiver) == FORWARD }
    }

    private const val FORWARD = "forward"
}
