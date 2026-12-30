package io.github.nuke.oss.feature.api.runtime

import android.app.Activity
import io.github.nuke.oss.feature.api.DialogContent
import io.github.nuke.oss.feature.api.OpenDialog
import io.github.nuke.oss.host.ui.Screen
import java.io.File

/** What the process gives every feature beside Hooks, queries and capabilities. */
interface Surroundings {
    val screen: Screen

    /** A folder for the feature [id]; it exists. */
    fun folder(id: String): File

    /** Main thread. Shows [content] over [activity]. What it calls runs in [run]; [onGone] hears once that it is gone. */
    fun dialog(activity: Activity, content: DialogContent, run: (() -> Unit) -> Unit, onGone: () -> Unit): OpenDialog

    /** Runs [action] on a thread that may wait. */
    fun background(action: () -> Unit)
}
