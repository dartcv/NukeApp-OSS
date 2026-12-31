package io.github.nuke.oss.feature.chat

import io.github.nuke.oss.feature.api.FeatureEntry
import io.github.nuke.oss.feature.api.FeatureScope
import io.github.nuke.oss.feature.api.after
import io.github.nuke.oss.feature.api.enumOption
import io.github.nuke.oss.feature.api.intOption
import io.github.nuke.oss.feature.api.peerListOption
import io.github.nuke.oss.feature.api.stringListOption
import io.github.nuke.oss.host.reflect.Members
import io.github.nuke.oss.query.defs.ChatQueries
import io.github.nuke.oss.query.defs.MessageQueries
import io.github.nuke.oss.runtime.annotation.Category
import io.github.nuke.oss.runtime.annotation.Feature
import io.github.nuke.oss.runtime.annotation.Requires
import io.github.nuke.oss.runtime.hook.Outcome
import io.github.nuke.oss.runtime.log.Log
import java.lang.reflect.Modifier
import org.json.JSONException
import org.json.JSONObject

/** Opens the red packets that arrive in chats, with Douyin's own request. */
@Feature(id = "chat.open_red_packets", category = Category.CHAT_EXTRAS, hotToggle = true)
@Requires(queries = [MessageQueries.Incoming::class, ChatQueries.RedPacketApi::class])
object OpenRedPackets : FeatureEntry {
    enum class Mode { UNLISTED, LISTED }

    val mode = enumOption(Mode.UNLISTED)

    /** Each mode has its own list, so that changing the mode loses neither. */
    val skippedChats = peerListOption()
    val allowedChats = peerListOption()
    val skippedWords = stringListOption()
    val delayMs = intOption(500, 0..60_000)

    /** A packet can be taken for a day. */
    val maxAgeMinutes = intOption(10, 1..24 * 60)

    private const val RED_PACKET = 74

    /** An open_mode of Douyin's. */
    private const val PASSWORD = "1"

    /** What the server calls the ways in which a packet is over. */
    private val OVER = listOf("is_over_due", "is_all_recv", "is_recall")

    override fun FeatureScope.install() {
        val api = queries.method(ChatQueries.RedPacketApi).declaringClass.declaredMethods
            .single { it.name == "LIZ" && it.parameterCount == 0 && Modifier.isStatic(it.modifiers) }.apply { isAccessible = true }
        // Douyin fetches messages again when a chat is opened.
        val seen = MessageIds(512)
        after(MessageQueries.Incoming) {
            val message = ChatMessage((outcome as? Outcome.Returned)?.value ?: return@after)
            val packet = args[2]?.let { wanted(it, message.conversation ?: return@after) } ?: return@after
            if (message.id <= 0 || !isRecent(message) || !seen.add(message)) return@after
            post(config[delayMs].toLong()) {
                background { take(api.invoke(null)!!, packet, message.id) }
            }
        }
    }

    private class Packet(val order: String, val hasPassword: Boolean)

    /** Of a message without a time nobody knows. */
    private fun FeatureScope.isRecent(message: ChatMessage): Boolean {
        val sentAt = message.createdAt ?: return false
        return System.currentTimeMillis() - sentAt <= config[maxAgeMinutes] * 60_000L
    }

    private fun take(api: Any, packet: Packet, messageId: Long) {
        // The server sends the pass phrase to the chat in the user's name when it is asked for the packet, even for one that is over.
        if (packet.hasPassword && !canBeTaken(api, packet.order)) return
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

    /** Of a message from the server, when its packet is to be opened. */
    private fun FeatureScope.wanted(raw: Any, chat: String): Packet? {
        if (Members.fieldOrNull(raw, "message_type") != RED_PACKET) return null
        val isWanted = if (config[mode] == Mode.LISTED) chat in config[allowedChats] else chat !in config[skippedChats]
        if (!isWanted) return null
        val packet = try {
            JSONObject(Members.fieldOrNull(raw, "content") as? String ?: return null)
        } catch (_: JSONException) {
            return null
        }
        val words = packet.optString("open_command")
        val order = packet.optString("order_no")
        if (order.isEmpty() || config[skippedWords].any { word -> word.isNotBlank() && word in words }) return null
        return Packet(order, hasPassword = words.isNotEmpty() || packet.optString("open_mode") == PASSWORD)
    }
}
