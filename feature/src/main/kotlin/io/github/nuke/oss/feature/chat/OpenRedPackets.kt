package io.github.nuke.oss.feature.chat

import io.github.nuke.oss.capability.model.Conversations
import io.github.nuke.oss.capability.spec.account.GetAccount
import io.github.nuke.oss.capability.spec.message.SendMessage
import io.github.nuke.oss.feature.api.FeatureEntry
import io.github.nuke.oss.feature.api.FeatureScope
import io.github.nuke.oss.feature.api.after
import io.github.nuke.oss.feature.api.boolOption
import io.github.nuke.oss.feature.api.enumOption
import io.github.nuke.oss.feature.api.enumSetOption
import io.github.nuke.oss.feature.api.intOption
import io.github.nuke.oss.feature.api.peerListOption
import io.github.nuke.oss.feature.api.stringListOption
import io.github.nuke.oss.feature.common.accountNow
import io.github.nuke.oss.host.storage.RecordBook
import io.github.nuke.oss.i18n.R
import io.github.nuke.oss.i18n.Strings
import io.github.nuke.oss.query.defs.ChatQueries
import io.github.nuke.oss.query.defs.MessageQueries
import io.github.nuke.oss.runtime.annotation.Category
import io.github.nuke.oss.runtime.annotation.Feature
import io.github.nuke.oss.runtime.annotation.Optional
import io.github.nuke.oss.runtime.annotation.Requires
import io.github.nuke.oss.runtime.hook.Outcome
import java.lang.reflect.Modifier
import java.math.BigDecimal
import kotlin.random.Random

/** Opens the red packets that arrive in chats, with Douyin's own request. */
@Feature(id = "chat.open_red_packets", category = Category.CHAT_EXTRAS, hotToggle = true)
@Requires(queries = [MessageQueries.Incoming::class, ChatQueries.RedPacketApi::class], capabilities = [GetAccount::class])
@Optional(capabilities = [SendMessage::class])
object OpenRedPackets : FeatureEntry {
    enum class Mode { UNLISTED, LISTED }

    /** WISH are those of the holidays; OTHER is what Douyin adds later or says too little about. */
    enum class Kind(internal val title: Int) {
        LUCKY(R.string.option_chat_open_red_packets_kinds_lucky),
        EQUAL(R.string.option_chat_open_red_packets_kinds_equal),
        PRIVATE(R.string.option_chat_open_red_packets_kinds_private),
        EXCLUSIVE(R.string.option_chat_open_red_packets_kinds_exclusive),
        PASSWORD(R.string.option_chat_open_red_packets_kinds_password),
        WISH(R.string.option_chat_open_red_packets_kinds_wish),
        FACE_TO_FACE(R.string.option_chat_open_red_packets_kinds_face_to_face),
        OTHER(R.string.option_chat_open_red_packets_kinds_other),
    }

    val mode = enumOption(Mode.UNLISTED)

    /** Each mode has its own list, so that changing the mode loses neither. */
    val skippedChats = peerListOption()
    val allowedChats = peerListOption()
    val kinds = enumSetOption(*Kind.entries.toTypedArray())
    val ownPackets = boolOption(true)

    /** A packet can be taken for a day. */
    val maxAgeMinutes = intOption(10, 1..24 * 60)

    /** For those that others take too; the next ones wait for the user alone, and somebody has to type a pass phrase. */
    val delayMs = intOption(500, 0..60_000)
    val privateDelayMs = intOption(1_500, 0..60_000)
    val exclusiveDelayMs = intOption(1_500, 0..60_000)
    val passwordDelayMs = intOption(3_000, 0..60_000)
    val randomDelayMs = intOption(500, 0..60_000)
    val skippedWords = stringListOption()
    val tellTaken = boolOption(false)

    /** See [RedPacketThanks]. Without a text there are no thanks. */
    val groupReplies = stringListOption(20)
    val privateReplies = stringListOption(20)
    val exclusiveReplies = stringListOption(20)
    val replyDelayMs = intOption(2_000, 0..60_000)
    val replyPauseMinutes = intOption(1, 0..24 * 60)

    override fun FeatureScope.install() {
        val api = queries.method(ChatQueries.RedPacketApi).declaringClass.declaredMethods
            .single { it.name == "LIZ" && it.parameterCount == 0 && Modifier.isStatic(it.modifiers) }.apply { isAccessible = true }
        val server = RedPacketServer(api)
        val thanks = RedPacketThanks(this)
        // Douyin fetches messages again when a chat is opened.
        val seen = MessageIds(512)
        after(MessageQueries.Incoming) {
            val message = ChatMessage((outcome as? Outcome.Returned)?.value ?: return@after)
            val chat = message.conversation ?: return@after
            val packet = args[2]?.let { RedPacket.of(it, Conversations.isGroup(chat)) } ?: return@after
            if (!isWanted(packet, message, chat) || message.id <= 0 || !isRecent(message) || !seen.add(message)) return@after
            post(delayOf(packet.kind)) {
                background {
                    val amount = take(server, packet, message.id) ?: return@background
                    if (!message.isOwn) thanks.send(packet.kind, chat, amount)
                }
            }
        }
    }

    private fun FeatureScope.isWanted(packet: RedPacket, message: ChatMessage, chat: String): Boolean {
        val isListed = if (config[mode] == Mode.LISTED) chat in config[allowedChats] else chat !in config[skippedChats]
        if (!isListed || packet.kind !in config[kinds]) return false
        // Nobody can take back what is meant for somebody else.
        if (message.isOwn && (packet.kind == Kind.PRIVATE || packet.kind == Kind.EXCLUSIVE || !config[ownPackets])) return false
        return config[skippedWords].none { it.isNotBlank() && it in packet.phrase }
    }

    /** Of a message without a time nobody knows. */
    private fun FeatureScope.isRecent(message: ChatMessage): Boolean {
        val sentAt = message.createdAt ?: return false
        return System.currentTimeMillis() - sentAt <= config[maxAgeMinutes] * 60_000L
    }

    private fun FeatureScope.delayOf(kind: Kind): Long {
        val delay = when (kind) {
            Kind.PRIVATE -> privateDelayMs
            Kind.EXCLUSIVE -> exclusiveDelayMs
            Kind.PASSWORD -> passwordDelayMs
            else -> delayMs
        }
        return config[delay] + randomDelay()
    }

    /** The amount, if the user got something. */
    private fun FeatureScope.take(server: RedPacketServer, packet: RedPacket, messageId: Long): String? {
        if (packet.receivers.isNotEmpty() && accountNow() !in packet.receivers) return null
        val title = Strings.get(packet.kind.title)
        val records = RecordBook(folder)
        when (val result = server.take(packet, messageId)) {
            is RedPacketServer.Result.Taken -> {
                val amount = BigDecimal.valueOf(result.cents, 2).toPlainString()
                records.add(title, RecordBook.Outcome.DONE, Strings.get(R.string.notice_red_packet_taken, amount))
                if (config[tellTaken]) ui.toast(R.string.notice_red_packet_toast, title, amount)
                return amount
            }
            RedPacketServer.Result.Had -> Unit
            is RedPacketServer.Result.Missed -> records.add(title, RecordBook.Outcome.FAILED, result.reason)
            is RedPacketServer.Result.Unclear -> records.add(title, RecordBook.Outcome.UNKNOWN, result.reason)
        }
        return null
    }
}

/** What makes the delays differ. */
internal fun FeatureScope.randomDelay(): Long = Random.nextLong(config[OpenRedPackets.randomDelayMs] + 1L)
