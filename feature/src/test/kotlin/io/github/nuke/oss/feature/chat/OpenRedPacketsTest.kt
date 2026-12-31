package io.github.nuke.oss.feature.chat

import com.bytedance.im.core.model.Message
import io.github.nuke.oss.capability.client.CapError
import io.github.nuke.oss.capability.client.CapResult
import io.github.nuke.oss.capability.client.ErrorCode
import io.github.nuke.oss.capability.model.Element
import io.github.nuke.oss.capability.spec.account.GetAccount
import io.github.nuke.oss.capability.spec.message.SendMessage
import io.github.nuke.oss.feature.FakeScope
import io.github.nuke.oss.feature.chat.OpenRedPackets.Kind
import io.github.nuke.oss.host.storage.RecordBook
import io.github.nuke.oss.i18n.R
import io.github.nuke.oss.query.defs.ChatQueries
import io.github.nuke.oss.query.defs.MessageQueries
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fakes have the shapes of Douyin's classes; the server's answers are known by their names in JSON. */
@Suppress("unused", "UNUSED_PARAMETER", "PropertyName")
class OpenRedPacketsTest {
    private class Raw(@JvmField val message_type: Int, @JvmField val content: String?)
    private class Incoming { fun convert(a: Any?, b: Any?, raw: Any?): Message? = null }
    private class Info(
        @JvmField val is_over_due: Boolean = false, @JvmField val is_all_recv: Boolean = false, @JvmField val is_recall: Boolean = false,
        @JvmField val cur_user_recv_amount: Long = 0,
    )
    private class Answer(@JvmField val info: Any?, @JvmField val open_status: Int = 1, @JvmField val biz_msg: String? = null, @JvmField val status_msg: String? = null)
    private class Request(private val answer: () -> Any?) { fun blockingFirst(): Any? = answer() }
    private class Api(private val test: OpenRedPacketsTest) {
        fun openRedPacket(order: String, kind: String, id: Long, a: Int, b: Int, version: String) =
            Request { test.opened += "$order $kind $id $a $b $version"; test.result() }
        fun getRedPacketInfo(order: String) = Request { test.asked += order; test.info() }
    }
    private class ApiHolder { fun check() = Unit; companion object { lateinit var api: Api; @JvmStatic fun LIZ(): Any = api } }

    private val opened = ArrayList<String>()
    private val asked = ArrayList<String>()
    private var info: () -> Any? = { Answer(Info()) }
    private var result: () -> Any? = { Answer(Info(cur_user_recv_amount = 52)) }
    private var me = ME
    private var sent: () -> CapResult<Any> = { CapResult.Ok(SendMessage.Response("1", emptyList())) }
    private var next = 0L
    private val convert = Incoming::class.java.declaredMethods.first { it.name == "convert" }
    private val scope: FakeScope by lazy {
        ApiHolder.api = Api(this)
        FakeScope(mapOf(MessageQueries.Incoming to convert, ChatQueries.RedPacketApi to ApiHolder::class.java.getDeclaredMethod("check"))).apply {
            answer = { capability, _ -> if (capability === GetAccount) CapResult.Ok(GetAccount.Response(me, null, null)) else sent() }
            values[OpenRedPackets.randomDelayMs] = 0
        }.install(OpenRedPackets)
    }

    /** Tells after how many ms the packet was opened, or null. */
    private fun arrives(content: String?, chat: String = GROUP, type: Int = 74, change: Message.() -> Unit = {}): Long? {
        opened.clear()
        scope.call(convert, null, null, Raw(type, content)) {
            Message().apply { msgId = ++next; conversationId = chat; createdAt = System.currentTimeMillis() }.apply(change)
        }
        val delay = scope.posted.singleOrNull()?.first
        scope.runPosted()
        return delay.takeIf { opened.isNotEmpty() }
    }

    private fun isOpened(content: String?, chat: String = GROUP, type: Int = 74, change: Message.() -> Unit = {}) = arrives(content, chat, type, change) != null

    private fun packet(type: Int, mode: Int = 0, phrase: String = "", more: String = "") =
        """{"order_no":"o","redpacket_type":$type,"open_mode":"$mode","open_command":"$phrase"$more}"""

    @Test fun packetsAreOpenedOnce() {
        assertTrue(isOpened(packet(0)))
        assertEquals(listOf("o 0 1 0 0 8.0.6"), opened)
        assertEquals("fetched again", false, isOpened(packet(0)) { msgId = 1 })
        assertEquals("not on the server yet", false, isOpened(packet(0)) { msgId = 0 })
        assertEquals(List(4) { false }, listOf(null, "x", "{}", """{"order_no":""}""").map { isOpened(it) })
        scope.call(convert, null, null, null) { null }
    }

    @Test fun chatsAndPhrasesThatAreLeftAlone() {
        scope.values[OpenRedPackets.skippedChats] = listOf("1")
        scope.values[OpenRedPackets.allowedChats] = listOf("3")
        fun chats() = listOf("1", "2", "3").map { isOpened(packet(0), it) }
        assertEquals(listOf(false, true, true), chats())
        scope.values[OpenRedPackets.mode] = OpenRedPackets.Mode.LISTED
        assertEquals(listOf(false, false, true), chats())
        fun phrase() = isOpened(packet(0, 1, "good luck"), "3")
        scope.values[OpenRedPackets.skippedWords] = listOf(" ", "luck")
        assertEquals(false, phrase())
        scope.values[OpenRedPackets.skippedWords] = listOf("", "bad")
        assertEquals(true, phrase())
    }

    /** Douyin fetches all old messages after its data was cleared, and the server sends a pass phrase on every request (issue 70). */
    @Test fun oldPacketsAreLeftAlone() {
        fun aged(minutes: Long) = isOpened(packet(0)) { createdAt = System.currentTimeMillis() - minutes * 60_000 }
        assertEquals(listOf(true, true, false, false), listOf(-1L, 9L, 11L, 100_000L).map(::aged))
        assertEquals("without a time", false, isOpened(packet(0)) { createdAt = 0 })
        scope.values[OpenRedPackets.maxAgeMinutes] = 60
        assertEquals(listOf(true, false), listOf(59L, 61L).map(::aged))
    }

    @Test fun phrasesAreSentOnlyForPacketsThatCanBeTaken() {
        fun openedWhen(state: () -> Any?): Boolean {
            info = state
            return isOpened(packet(0, 1, "good luck"))
        }
        assertEquals(true, openedWhen { Answer(Info()) })
        val over = listOf(Info(is_over_due = true), Info(is_all_recv = true), Info(is_recall = true), Info(cur_user_recv_amount = 5), null, Any())
        assertEquals(List(6) { false }, over.map { openedWhen { Answer(it) } })
        assertEquals("nobody knows", listOf(false, false), listOf(openedWhen { null }, openedWhen { throw IllegalStateException("no network") }))
        assertEquals("a failed request does not stop the feature", true, openedWhen { Answer(Info()) })
        asked.clear()
        assertEquals("others are just opened", listOf(true, 0), listOf(isOpened(packet(0)), asked.size))
    }

    @Test fun recordsTellWhatCameOfIt() {
        fun recorded(content: String = packet(0), answer: () -> Any?): String {
            RecordBook(scope.folder).clear()
            result = answer
            arrives(content)
            return RecordBook(scope.folder).all().joinToString { "${it.outcome} ${it.title} ${it.detail}" }
        }
        val lucky = "#${R.string.option_chat_open_red_packets_kinds_lucky}"
        fun texts(vararg ids: Int) = ids.map { "FAILED $lucky #$it" }
        assertEquals("DONE $lucky #${R.string.notice_red_packet_taken} 0.52", recorded { Answer(Info(cur_user_recv_amount = 52)) })
        assertEquals("DONE $lucky #${R.string.notice_red_packet_taken} 200.00", recorded { Answer(Info(cur_user_recv_amount = 20_000)) })
        assertEquals("the user had it", "", recorded { Answer(Info(cur_user_recv_amount = 52), 2) })
        assertEquals(texts(R.string.notice_red_packet_gone, R.string.notice_red_packet_expired), listOf(4, 5).map { recorded { Answer(null, it) } })
        assertEquals("FAILED $lucky too often", recorded { Answer(null, 6, "too often", "x") })
        assertEquals("FAILED $lucky open_status=3", recorded { Answer(null, 3, " ") })
        assertEquals("no money, no answer, no network", listOf("UNKNOWN $lucky confirm", "UNKNOWN $lucky Douyin's server gave no answer", "UNKNOWN $lucky offline"),
            listOf(recorded { Answer(Info(), 1, "", "confirm") }, recorded { null }, recorded { throw RuntimeException(IOException("offline")) }))

        val password = "#${R.string.option_chat_open_red_packets_kinds_password}"
        info = { Answer(Info(is_all_recv = true, is_over_due = true)) }
        assertEquals("FAILED $password #${R.string.notice_red_packet_gone}", recorded(packet(0, 1, "x")) { null })
        info = { null }
        assertEquals("FAILED $password #${R.string.notice_red_packet_unchecked}", recorded(packet(0, 1, "x")) { null })
        info = { Answer(Info(cur_user_recv_amount = 1)) }
        assertEquals("the user had it", "", recorded(packet(0, 1, "x")) { null })
    }

    @Test fun moneyIsToldWhenWanted() {
        arrives(packet(0))
        assertEquals(emptyList<String>(), scope.toasts)
        scope.values[OpenRedPackets.tellTaken] = true
        arrives(packet(1))
        result = { Answer(null, 4) }
        arrives(packet(1))
        assertEquals(listOf("#${R.string.option_chat_open_red_packets_kinds_equal}, 0.52"), scope.toasts)
    }

    /** Delay, chat and text of the thanks for a packet. */
    private fun thanksFor(content: String, chat: String = GROUP, meanwhile: () -> Unit = {}, change: Message.() -> Unit = {}): String? {
        arrives(content, chat, change = change)
        val delay = scope.posted.singleOrNull()?.first
        meanwhile()
        scope.asked.clear()
        scope.runPosted()
        return (scope.asked.filterIsInstance<SendMessage.Request>().singleOrNull())?.let { "$delay ${it.peer.type} ${it.peer.id} ${(it.content as Element.Text).text}" }
    }

    @Test fun thanksGoToTheChat() {
        assertEquals("no text", null, thanksFor(packet(0)))
        scope.values[OpenRedPackets.groupReplies] = listOf(" ", "thanks for {amount}")
        scope.values[OpenRedPackets.privateReplies] = listOf("dear")
        scope.values[OpenRedPackets.exclusiveReplies] = listOf("for me?")
        scope.values[OpenRedPackets.replyPauseMinutes] = 0
        scope.values[OpenRedPackets.replyDelayMs] = 70
        val kinds = listOf(thanksFor(packet(0)), thanksFor(packet(99), FRIEND), thanksFor(packet(107)), thanksFor(packet(0, 1, "x")))
        assertEquals(listOf("70 GROUP 1 thanks for 0.52", "70 FRIEND $FRIEND dear", "70 GROUP 1 for me?", null), kinds)
        assertEquals("one's own", null, thanksFor(packet(0)) { isSelf = true })
        assertEquals("another account", null, thanksFor(packet(0), meanwhile = { me = "8" }))
        result = { Answer(null, 4) }
        assertEquals("nothing taken", null, thanksFor(packet(0)))
    }

    @Test fun thanksPause() {
        scope.values[OpenRedPackets.groupReplies] = listOf("thanks")
        fun thanked(chat: String = GROUP) = thanksFor(packet(0), chat) != null
        assertEquals(listOf(true, false, true, false), listOf(thanked(), thanked(), thanked("2"), thanked("2")))
        var time = 0L
        val thanks = RedPacketThanks(scope) { time }
        val sent = listOf(0L, 59_999L, 60_000L).map { time = it; thanks.send(Kind.LUCKY, "3", "1.00"); scope.posted.size.also { scope.runPosted() } }
        assertEquals(listOf(1, 0, 1), sent)
    }

    @Test fun thanksAreRecorded() {
        scope.values[OpenRedPackets.groupReplies] = listOf("thanks")
        scope.values[OpenRedPackets.replyPauseMinutes] = 0
        fun recorded(answer: CapResult<Any>): String {
            RecordBook(scope.folder).clear()
            sent = { answer }
            thanksFor(packet(0))
            return RecordBook(scope.folder).all().first().let { "${it.outcome} ${it.title} ${it.detail}" }
        }
        val title = "#${R.string.notice_red_packet_thanks}"
        assertEquals("DONE $title thanks", recorded(CapResult.Ok(SendMessage.Response("1", emptyList()))))
        assertEquals("FAILED $title no", recorded(CapResult.Err(CapError(ErrorCode.NOT_READY, "no"))))
        assertEquals("UNKNOWN $title late", recorded(CapResult.Err(CapError(ErrorCode.TIMEOUT, "late"))))
    }

    @Test fun kindsAreToldApart() {
        fun kindOf(content: String, isGroup: Boolean = true, type: Int = 74) = RedPacket.of(Raw(type, content), isGroup)?.kind
        val types = mapOf(
            0 to Kind.LUCKY, 1 to Kind.EQUAL, 2 to Kind.WISH, 3 to Kind.PASSWORD, 5 to Kind.WISH, 6 to Kind.PASSWORD, 7 to Kind.FACE_TO_FACE, 66 to null, 67 to null,
            68 to Kind.WISH, 69 to Kind.WISH, 99 to Kind.PRIVATE, 104 to Kind.OTHER, 107 to Kind.EXCLUSIVE, 500 to Kind.OTHER,
        )
        assertEquals(types, types.mapValues { kindOf(packet(it.key)) })
        assertEquals("a phrase, a voice message, a photo", listOf(Kind.PASSWORD, null, null), listOf(1, 2, 3).map { kindOf(packet(0, it)) })
        assertEquals(Kind.PASSWORD, kindOf("""{"order_no":"o","open_command":"x"}"""))
        assertEquals("no type", listOf(Kind.LUCKY, Kind.PRIVATE), listOf(true, false).map { kindOf("""{"order_no":"o"}""", it) })
        fun styled(style: Int) = kindOf(packet(68, more = ""","aweType":$style"""), type = 140)
        assertEquals(listOf(null, Kind.WISH, Kind.WISH, Kind.WISH, null), listOf(0, 14000, 14001, 14002, 14003).map(::styled))
        assertEquals("another message", null, kindOf(packet(0), type = 7))
    }

    @Test fun kindsCanBeLeftOut() {
        scope.values[OpenRedPackets.kinds] = Kind.entries.toSet() - Kind.PASSWORD
        assertEquals(listOf(true, false), listOf(isOpened(packet(0)), isOpened(packet(0, 1, "x"))))
        assertEquals(emptyList<String>(), asked)
        scope.values[OpenRedPackets.kinds] = setOf(Kind.PASSWORD)
        assertEquals(listOf(false, true), listOf(isOpened(packet(0)), isOpened(packet(0, 1, "x"))))
    }

    @Test fun eachKindHasItsDelay() {
        val delays = listOf(OpenRedPackets.delayMs to 10, OpenRedPackets.privateDelayMs to 20, OpenRedPackets.exclusiveDelayMs to 30, OpenRedPackets.passwordDelayMs to 40)
        delays.forEach { (option, ms) -> scope.values[option] = ms }
        val packets = listOf(packet(0), packet(1), packet(68), packet(99), packet(107), packet(0, 1, "x"))
        assertEquals(listOf<Long?>(10, 10, 10, 20, 30, 40), packets.map { arrives(it) })
        scope.values[OpenRedPackets.randomDelayMs] = 5
        val random = List(200) { arrives(packet(0)) }
        assertEquals((10L..15L).toList(), random.filterNotNull().distinct().sorted())
    }

    @Test fun packetsForOthers() {
        fun exclusive(vararg ids: String) = isOpened(packet(107, more = ""","recv_user_ids":"[${ids.joinToString { "\\\"$it\\\"" }}]""""))
        assertEquals(listOf(true, false, true), listOf(exclusive(ME), exclusive("8"), exclusive("8", ME)))
        assertEquals("nobody is named", true, isOpened(packet(107, more = ""","recv_user_ids":""""")))
        scope.answer = { _, _ -> CapResult.Err(CapError(ErrorCode.NOT_READY, "")) }
        assertEquals("who is logged in is not known", false, exclusive(ME))
    }

    @Test fun ownPackets() {
        fun own() = listOf(0, 1, 99, 107).map { type -> isOpened(packet(type)) { isSelf = true } }
        assertEquals("only what others get too", listOf(true, true, false, false), own())
        scope.values[OpenRedPackets.ownPackets] = false
        assertEquals(List(4) { false }, own())
    }

    private companion object {
        const val GROUP = "1"
        const val ME = "7"
        const val FRIEND = "0:1:5:7"
    }
}
