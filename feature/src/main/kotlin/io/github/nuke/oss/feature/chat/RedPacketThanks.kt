package io.github.nuke.oss.feature.chat

import io.github.nuke.oss.capability.client.CapResult
import io.github.nuke.oss.capability.model.Conversations
import io.github.nuke.oss.capability.model.Element
import io.github.nuke.oss.capability.spec.message.SendMessage
import io.github.nuke.oss.feature.api.FeatureScope
import io.github.nuke.oss.feature.chat.OpenRedPackets.Kind
import io.github.nuke.oss.feature.common.accountNow
import io.github.nuke.oss.feature.common.isUncertain
import io.github.nuke.oss.host.storage.RecordBook
import io.github.nuke.oss.host.storage.RecordBook.Outcome
import io.github.nuke.oss.i18n.R
import io.github.nuke.oss.i18n.Strings

/** Sends one of the user's texts to the chat that a red packet came from; an amount can stand in for [AMOUNT]. */
internal class RedPacketThanks(private val scope: FeatureScope, private val now: () -> Long = System::currentTimeMillis) {
    private val last = HashMap<String, Long>()

    /** Not on the main thread. Goes through [post], so that nothing is sent once the feature is off. */
    fun send(kind: Kind, chat: String, amount: String) {
        val peer = Conversations.peerOf(chat) ?: return
        val text = textsFor(kind, chat).filter(String::isNotBlank).randomOrNull()?.replace(AMOUNT, amount) ?: return
        val account = scope.accountNow() ?: return
        if (!mark(chat)) return
        scope.post(scope.config[OpenRedPackets.replyDelayMs] + scope.randomDelay()) {
            scope.background {
                if (scope.accountNow() != account) return@background
                val records = RecordBook(scope.folder)
                val title = Strings.get(R.string.notice_red_packet_thanks)
                when (val result = scope.caps.newCall(SendMessage, SendMessage.Request(peer, Element.Text(text))).execute()) {
                    is CapResult.Ok -> records.add(title, Outcome.DONE, text)
                    is CapResult.Err -> records.add(title, if (result.error.isUncertain) Outcome.UNKNOWN else Outcome.FAILED, result.error.message)
                }
            }
        }
    }

    private fun textsFor(kind: Kind, chat: String): List<String> = when {
        // The phrase is the user's message already.
        kind == Kind.PASSWORD -> emptyList()
        kind == Kind.EXCLUSIVE -> scope.config[OpenRedPackets.exclusiveReplies]
        Conversations.isGroup(chat) -> scope.config[OpenRedPackets.groupReplies]
        else -> scope.config[OpenRedPackets.privateReplies]
    }

    /** False while the last thanks in this chat are too recent: somebody may send many packets in a row. */
    @Synchronized private fun mark(chat: String): Boolean {
        val now = now()
        val pause = scope.config[OpenRedPackets.replyPauseMinutes] * 60_000L
        if (last[chat]?.let { now - it < pause } == true) return false
        last[chat] = now
        return true
    }

    private companion object {
        const val AMOUNT = "{amount}"
    }
}
