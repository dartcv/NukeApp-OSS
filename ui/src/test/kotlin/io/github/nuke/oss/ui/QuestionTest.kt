package io.github.nuke.oss.ui

import io.github.nuke.oss.feature.api.DetailRow
import io.github.nuke.oss.feature.api.DetailSection
import io.github.nuke.oss.feature.api.DialogButton
import io.github.nuke.oss.feature.api.DialogContent
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestionTest {
    private val events = ArrayList<String>()
    private val failures = ArrayList<Throwable>()

    private fun question(limit: Int = 0) = Question(
        DialogContent(
            "Title", "Text", listOf("a", "b", "c"), limit, listOf(DetailSection("S", listOf(DetailRow("L", "V")))), "Note",
            listOf(DialogButton("Cancel"), DialogButton("Take", isMain = true) { events += "take $it" }), { events += "item $it" }, { events += "cancel" },
        ),
        { action -> runCatching(action).onFailure { failures += it } }, { events += "gone" },
    )

    @Test fun anAnswerIsTheOneEnd() {
        question().apply { answer(null, listOf(2)); answer(1, emptyList()); gone(); gone() }
        assertEquals(listOf("item 2", "gone"), events)
    }

    @Test fun aButtonGetsWhatWasChosen() {
        question(limit = 2).apply { answer(1, listOf(2, 0)); gone() }
        assertEquals(listOf("take [2, 0]", "gone"), events)
    }

    @Test fun closingAndAButtonWithoutAnActionCancel() {
        question().gone()
        question().apply { answer(0, emptyList()); gone() }
        assertEquals(listOf("gone", "cancel", "cancel", "gone"), events)
    }

    @Test fun nothingIsCalledOnceItWasDropped() {
        question().apply { drop(); answer(null, listOf(0)); gone() }
        assertEquals(listOf("gone"), events)
    }

    @Test fun answersThatTheDialogDoesNotHaveAreFailures() {
        question().answer(null, listOf(3))
        question().answer(null, listOf(0, 1))
        question(limit = 1).answer(1, listOf(0, 1))
        question().answer(2, emptyList())
        assertEquals(4, failures.size)
        assertTrue(events.isEmpty())
    }

    @Test fun thePageGetsTheNewestTextAndProgress() {
        val json = question(limit = 2).apply { text = "Later"; progress = 0.5f }.toJson()
        val expected = """{"title":"Title","text":"Later","items":["a","b","c"],"limit":2,"sections":[{"title":"S","rows":[["L","V"]]}],"note":"Note","buttons":[{"text":"Cancel","main":false},{"text":"Take","main":true}],"progress":0.5}"""
        assertEquals(JSONObject(expected).toString(), json.toString())
    }
}
