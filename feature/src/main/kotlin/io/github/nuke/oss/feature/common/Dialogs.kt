package io.github.nuke.oss.feature.common

import android.content.Context
import android.content.res.Configuration
import io.github.nuke.oss.feature.api.DialogButton
import io.github.nuke.oss.feature.api.DialogContent
import io.github.nuke.oss.feature.api.FeatureScope
import io.github.nuke.oss.i18n.R
import io.github.nuke.oss.i18n.Strings

internal val Context.isNight: Boolean get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

/** Main thread. Shows [text] with one action beside "cancel"; false when there is nothing to show it on. */
internal fun FeatureScope.ask(title: Int, text: CharSequence, action: Int, onAction: () -> Unit): Boolean = ui.dialog {
    DialogContent(Strings.get(title), text.toString(), buttons = listOf(cancel(), DialogButton(Strings.get(action), isMain = true) { onAction() }))
} != null

/** Main thread. Shows [items] to choose one of; false when there is nothing to show them on. */
internal fun FeatureScope.choose(title: Int, items: List<CharSequence>, onChoice: (Int) -> Unit): Boolean = ui.dialog {
    DialogContent(Strings.get(title), items = items.map { it.toString() }, buttons = listOf(cancel()), onItem = onChoice)
} != null

/** The same for up to [limit] of them. [onChoice] gets their places in the order of [items], and is not called for none. */
internal fun FeatureScope.chooseMany(title: Int, items: List<CharSequence>, action: Int, limit: Int, onChoice: (List<Int>) -> Unit): Boolean = ui.dialog {
    val take = DialogButton(Strings.get(action), isMain = true) { if (it.isNotEmpty()) onChoice(it.sorted()) }
    DialogContent(Strings.get(title), Strings.get(R.string.notice_choose_limit, limit), items.map { it.toString() }, limit, buttons = listOf(cancel(), take))
} != null

internal fun cancel() = DialogButton(Strings.get(R.string.web_cancel))
