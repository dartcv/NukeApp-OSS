package io.github.nuke.oss.feature.chat

import io.github.nuke.oss.feature.chat.OpenRedPackets.Kind
import io.github.nuke.oss.host.reflect.Members
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A red packet as its message describes it. [receivers] has user ids, and only an exclusive one names any. */
internal class RedPacket private constructor(val order: String, val kind: Kind, val phrase: String, val receivers: List<String>) {
    companion object {
        /** The message_type of packets, and that of those with a style of their own, which their aweType tells apart. */
        private const val PLAIN = 74
        private const val STYLED = 140
        private val STYLES = 14_000..14_002

        /** Of a message from the server; null when it has no packet, or one that cannot be taken by asking for it. */
        fun of(raw: Any, isGroup: Boolean): RedPacket? {
            val type = Members.fieldOrNull(raw, "message_type")
            if (type != PLAIN && type != STYLED) return null
            val content = try {
                JSONObject(Members.fieldOrNull(raw, "content") as? String ?: return null)
            } catch (_: JSONException) {
                return null
            }
            if (type == STYLED && content.optInt("aweType") !in STYLES) return null
            val order = content.optString("order_no").ifEmpty { return null }
            val phrase = content.optString("open_command")
            val kind = kindOf(content.optString("open_mode"), content.optInt("redpacket_type", -1), phrase, isGroup) ?: return null
            return RedPacket(order, kind, phrase, idsOf(content.optString("recv_user_ids")))
        }

        /** The numbers are those of Douyin's enums for open_mode and redpacket_type. */
        private fun kindOf(mode: String, type: Int, phrase: String, isGroup: Boolean): Kind? = when {
            // They want a voice message or a photo first.
            mode == "2" || mode == "3" -> null
            mode == "1" || type == 3 || type == 6 || phrase.isNotEmpty() -> Kind.PASSWORD
            else -> when (type) {
                0 -> Kind.LUCKY
                1 -> Kind.EQUAL
                2, 5, 68, 69 -> Kind.WISH
                7 -> Kind.FACE_TO_FACE
                // They want one in return.
                66, 67 -> null
                99 -> Kind.PRIVATE
                107 -> Kind.EXCLUSIVE
                -1 -> if (isGroup) Kind.LUCKY else Kind.PRIVATE
                else -> Kind.OTHER
            }
        }

        /** A list in a text. */
        private fun idsOf(text: String): List<String> = try {
            JSONArray(text).let { ids -> (0 until ids.length()).map(ids::getString) }
        } catch (_: JSONException) {
            emptyList()
        }
    }
}
