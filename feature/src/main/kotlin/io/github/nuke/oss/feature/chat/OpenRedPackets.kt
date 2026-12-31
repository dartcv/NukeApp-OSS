package io.github.nuke.oss.feature.chat

import io.github.nuke.oss.capability.model.Conversations
import io.github.nuke.oss.capability.spec.account.GetAccount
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
import io.github.nuke.oss.host.reflect.Members
import io.github.nuke.oss.query.defs.ChatQueries
import io.github.nuke.oss.query.defs.MessageQueries
import io.github.nuke.oss.runtime.annotation.Category
import io.github.nuke.oss.runtime.annotation.Feature
import io.github.nuke.oss.runtime.annotation.Requires
import io.github.nuke.oss.runtime.hook.Outcome
import io.github.nuke.oss.runtime.log.Log
import java.lang.reflect.Modifier
import kotlin.random.Random

/** Opens the red packets that arrive in chats, with Douyin's own request. */
@Feature(id = "chat.open_red_packets", category = Category.CHAT_EXTRAS, hotToggle = true)
@Requires(queries = [MessageQueries.Incoming::class, ChatQueries.RedPacketApi::class], capabilities = [GetAccount::class])
object OpenRedPackets : FeatureEntry {
    enum class Mode { UNLISTED, LISTED }

    /** WISH are those of the holidays; OTHER is what Douyin adds later or says too little about. */
    enum class Kind { LUCKY, EQUAL, PRIVATE, EXCLUSIVE, PASSWORD, WISH, FACE_TO_FACE, OTHER }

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

    /** What the server calls the ways in which a packet is over. */
    private val OVER = listOf("is_over_due", "is_all_recv", "is_recall")

    override fun FeatureScope.install() {
        val api = queries.method(ChatQueries.RedPacketApi).declaringClass.declaredMethods
            .single { it.name == "LIZ" && it.parameterCount == 0 && Modifier.isStatic(it.modifiers) }.apply { isAccessible = true }
        // Douyin fetches messages again when a chat is opened.
        val seen = MessageIds(512)
        after(MessageQueries.Incoming) {
            val message = ChatMessage((outcome as? Outcome.Returned)?.value ?: return@after)
            val chat = message.conversation ?: return@after
            val packet = args[2]?.let { RedPacket.of(it, Conversations.isGroup(chat)) } ?: return@after
            if (!isWanted(packet, message, chat) || message.id <= 0 || !isRecent(message) || !seen.add(message)) return@after
            post(delayOf(packet.kind)) {
                background { take(api.invoke(null)!!, packet, message.id) }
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
        return config[delay] + Random.nextLong(config[randomDelayMs] + 1L)
    }

    private fun FeatureScope.take(api: Any, packet: RedPacket, messageId: Long) {
        if (packet.receivers.isNotEmpty() && accountNow() !in packet.receivers) return
        // The server sends the pass phrase to the chat in the user's name when it is asked for the packet, even for one that is over.
        if (packet.kind == Kind.PASSWORD && !canBeTaken(api, packet.order)) return
        Members.call(open(api, packet.order, messageId), "subscribe")
    }

    /** False too when the server does not tell. */
    private fun canBeTaken(api: Any, order: String): Boolean {
        val answer = try {
            Members.call(checkNotNull(Members.call(api, "getRedPacketInfo", order)) { "Douyin made no request" }, "blockingFirst")
        } catch (e: ReflectiveOperationException) {
            throw e
        } catch (e: Exception) {
            // Its message may have what the server said about the packet.
            Log.w("red_packet_info_failed error=${e.javaClass.name}")
            null
        }
        val info = answer?.let { Members.serializedOrNull(it, "info") } ?: return false
        return OVER.all { Members.serializedOrNull(info, it) == false } && (Members.serializedOrNull(info, "cur_user_recv_amount") as? Number)?.toLong() == 0L
    }

    /** 0 and "0" mean an ordinary packet; the last is the version of the client's side. */
    private fun open(api: Any, order: String, messageId: Long): Any =
        checkNotNull(Members.call(api, "openRedPacket", order, "0", messageId, 0, 0, "8.0.6")) { "Douyin made no request" }
}
