package io.github.nuke.oss.feature.common

import io.github.nuke.oss.feature.FakeScope
import io.github.nuke.oss.feature.api.DetailRow
import io.github.nuke.oss.feature.api.DetailSection
import io.github.nuke.oss.i18n.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogsTest {
    private val scope = FakeScope().apply { showsDialogs = true }
    private val events = ArrayList<Any>()

    @Test fun aQuestionHasOneActionBesideCancel() {
        assertTrue(scope.ask(R.string.notice_details_none, "text", R.string.notice_save) { events += "done" })
        val dialog = scope.dialogs.single()
        assertEquals(listOf(false, true), dialog.buttons.map { it.isMain })
        dialog.answer(0, emptyList())
        assertTrue(events.isEmpty())
        dialog.answer(1, emptyList())
        assertEquals(listOf<Any>("done"), events)
    }

    @Test fun aTapChoosesOne() {
        assertTrue(scope.choose(R.string.notice_details_none, listOf("a", "b")) { events += it })
        scope.dialogs.single().answer(null, listOf(1))
        assertEquals(listOf<Any>(1), events)
    }

    @Test fun severalComeInTheOrderOfTheListAndNoneIsNoChoice() {
        assertTrue(scope.chooseMany(R.string.notice_details_none, listOf("a", "b", "c"), R.string.notice_save, limit = 2) { events.add(it) })
        val dialog = scope.dialogs.single()
        dialog.answer(1, emptyList())
        dialog.answer(1, listOf(2, 0))
        assertEquals(listOf<Any>(listOf(0, 2)), events)
    }

    @Test fun detailsAreSavedWhole() {
        val sections = listOf(DetailSection("S", listOf(DetailRow("L", "V"))))
        scope.showDetails(R.string.notice_details_none, sections, null) { events += it }
        val dialog = scope.dialogs.single()
        assertEquals(sections to "", dialog.sections to dialog.note)
        dialog.answer(1, emptyList())
        assertEquals(listOf<Any>("[S]\nL: V"), events)
    }

    @Test fun withoutAnActivityNothingIsAsked() {
        scope.showsDialogs = false
        assertFalse(scope.ask(R.string.notice_details_none, "text", R.string.notice_save) {})
        assertFalse(scope.choose(R.string.notice_details_none, listOf("a")) {})
    }
}
