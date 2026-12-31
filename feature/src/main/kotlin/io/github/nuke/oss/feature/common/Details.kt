package io.github.nuke.oss.feature.common

import io.github.nuke.oss.feature.api.DetailSection
import io.github.nuke.oss.feature.api.DialogButton
import io.github.nuke.oss.feature.api.DialogContent
import io.github.nuke.oss.feature.api.FeatureScope
import io.github.nuke.oss.i18n.R
import io.github.nuke.oss.i18n.Strings

internal fun List<DetailSection>.asText(): String = joinToString("\n\n") { section -> "[${section.title}]\n" + section.rows.joinToString("\n") { "${it.label}: ${it.value}" } }

/** Main thread. Shows [sections] with a search. The buttons copy or save everything, whatever the search shows. [note] stands at the end. */
internal fun FeatureScope.showDetails(title: Int, sections: List<DetailSection>, note: String?, onSave: (String) -> Unit) {
    ui.dialog {
        val copy = DialogButton(Strings.get(R.string.notice_copy_all), isMain = true) {
            ui.toast(if (ui.activity?.copyText(sections.asText()) == true) R.string.notice_copied else R.string.notice_copy_failed)
        }
        val save = DialogButton(Strings.get(R.string.notice_save)) { onSave(sections.asText()) }
        DialogContent(Strings.get(title), sections = sections, note = note.orEmpty(), buttons = listOf(cancel(), save, copy))
    }
}
