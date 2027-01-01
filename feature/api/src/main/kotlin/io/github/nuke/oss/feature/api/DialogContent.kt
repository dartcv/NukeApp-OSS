package io.github.nuke.oss.feature.api

/**
 * What a dialog in Douyin shows; the module's page draws it (docs/10 section 11). All texts are ready to be read. They may
 * come from a chat, so none of this goes into a log.
 */
class DialogContent(
    val title: String,
    val text: String = "",
    /** To choose from: one by a tap, which is the answer, or with a [limit] up to so many, which the buttons get. */
    val items: List<String> = emptyList(),
    val limit: Int = 0,
    /** Values to search and copy; [note] stands below them. */
    val sections: List<DetailSection> = emptyList(),
    val note: String = "",
    /** From left to right. */
    val buttons: List<DialogButton>,
    val onItem: (Int) -> Unit = {},
    /** The user closed it, or tapped a button without an action. */
    val onCancel: () -> Unit = {},
    /** A bar from 0 to 1 under the text while work is under way; null hides it. */
    val progress: Float? = null,
) {
    /** What the page tells: the place of a button, or null for a tap on the one item in [chosen]. */
    fun answer(button: Int?, chosen: List<Int>) {
        require(chosen.size <= maxOf(1, limit) && chosen.all { it in items.indices }) { "The dialog has no such items" }
        if (button == null) return onItem(chosen.single())
        val onTap = buttons[button].onTap ?: return onCancel()
        onTap(chosen)
    }
}

class DialogButton(val text: String, val isMain: Boolean = false, val onTap: ((chosen: List<Int>) -> Unit)? = null)

data class DetailRow(val label: String, val value: String)
data class DetailSection(val title: String, val rows: List<DetailRow>)

/** A dialog on the screen. Main thread. */
interface OpenDialog {
    fun setText(text: String)

    /** Moves the progress bar, 0 to 1. */
    fun setProgress(progress: Float)

    /** Takes it away without an answer; nothing of its content is called. */
    fun close()
}
