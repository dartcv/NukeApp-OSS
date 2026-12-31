package io.github.nuke.oss.feature.chat

import io.github.nuke.oss.feature.chat.OpenRedPackets.Kind
import io.github.nuke.oss.host.reflect.Members
import io.github.nuke.oss.i18n.R
import io.github.nuke.oss.i18n.Strings
import io.github.nuke.oss.runtime.log.Log
import java.lang.reflect.Method

/** Douyin's own requests about red packets, which [api] gives access to; docs/12 says what the answers mean. Waits for the network. */
internal class RedPacketServer(private val api: Method) {
    sealed interface Result {
        /** The user got these [cents]. */
        data class Taken(val cents: Long) : Result

        /** The user had taken it before. */
        data object Had : Result
        data class Missed(val reason: String) : Result

        /** It may have been taken. */
        data class Unclear(val reason: String) : Result
    }

    fun take(packet: RedPacket, messageId: Long): Result {
        val api = checkNotNull(api.invoke(null))
        // The server sends the pass phrase to the chat in the user's name when it is asked for the packet, even for one that is over.
        if (packet.kind == Kind.PASSWORD) endOf(api, packet.order)?.let { return it }
        // 0 and "0" mean an ordinary packet; the last is the version of the client's side.
        val answer = ask(Members.call(api, "openRedPacket", packet.order, "0", messageId, 0, 0, "8.0.6"))
        return resultOf(answer.getOrElse { return Result.Unclear(it.message ?: it.javaClass.name) })
    }

    /** Null while the packet can be taken. One of which the server tells nothing counts as over. */
    private fun endOf(api: Any, order: String): Result? {
        val info = ask(Members.call(api, "getRedPacketInfo", order)).getOrNull()?.let { read(it, "info") }
        val flags = listOf("is_recall" to R.string.notice_red_packet_recalled, "is_all_recv" to R.string.notice_red_packet_gone, "is_over_due" to R.string.notice_red_packet_expired)
            .map { (name, reason) -> info?.let { read(it, name) } as? Boolean to reason }
        val cents = info?.let(::centsOf)
        return when {
            cents == null || flags.any { it.first == null } -> Result.Missed(Strings.get(R.string.notice_red_packet_unchecked))
            cents > 0 -> Result.Had
            else -> flags.firstOrNull { it.first == true }?.let { Result.Missed(Strings.get(it.second)) }
        }
    }

    private fun resultOf(answer: Any): Result {
        val status = (read(answer, "open_status") as? Number)?.toInt()
        val message = listOf("biz_msg", "status_msg").firstNotNullOfOrNull { name -> (read(answer, name) as? String)?.ifBlank { null } }
        val cents = read(answer, "info")?.let(::centsOf) ?: 0
        return when {
            status == 1 && cents > 0 -> Result.Taken(cents)
            status == 2 -> Result.Had
            status == 4 -> Result.Missed(Strings.get(R.string.notice_red_packet_gone))
            status == 5 -> Result.Missed(Strings.get(R.string.notice_red_packet_expired))
            status == 3 || status == 6 -> Result.Missed(message ?: "open_status=$status")
            // After a success without money Douyin wants the user to confirm something.
            else -> Result.Unclear(message ?: "open_status=$status")
        }
    }

    private fun centsOf(info: Any): Long? = (read(info, "cur_user_recv_amount") as? Number)?.toLong()

    private fun read(model: Any, name: String): Any? = Members.serializedOrNull(model, name)

    /** The first answer of an Observable. */
    private fun ask(request: Any?): kotlin.Result<Any> {
        checkNotNull(request) { "Douyin made no request" }
        return try {
            kotlin.Result.success(checkNotNull(Members.call(request, "blockingFirst")) { "Douyin's server gave no answer" })
        } catch (e: ReflectiveOperationException) {
            throw e
        } catch (e: Exception) {
            // It wraps what went wrong. The message may have what the server said about the packet, so it stays out of the log.
            val cause = e.cause ?: e
            Log.w("red_packet_request_failed error=${cause.javaClass.name}")
            kotlin.Result.failure(cause)
        }
    }
}
