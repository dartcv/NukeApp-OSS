package io.github.nuke.oss.assembly

import android.app.Activity
import android.app.Application
import io.github.nuke.oss.feature.api.DialogContent
import io.github.nuke.oss.feature.api.OpenDialog
import io.github.nuke.oss.feature.api.runtime.Surroundings
import io.github.nuke.oss.host.ui.HostScreen
import io.github.nuke.oss.host.ui.Screen
import io.github.nuke.oss.ui.UiEnvironment
import io.github.nuke.oss.ui.show
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** What features get in Douyin's process; [files] holds one folder per feature. */
internal class HostSurroundings(application: Application, private val files: File) : Surroundings {
    override val screen: Screen = HostScreen(application)

    /** Without work there are no threads. */
    private val workers = ThreadPoolExecutor(WORKERS, WORKERS, 10, TimeUnit.SECONDS, LinkedBlockingQueue()) { Thread(it, "nuke-worker") }
        .apply { allowCoreThreadTimeOut(true) }

    override fun folder(id: String): File = File(files, id).apply { mkdirs() }

    override fun dialog(activity: Activity, content: DialogContent, run: (() -> Unit) -> Unit, onGone: () -> Unit): OpenDialog =
        checkNotNull(UiEnvironment.current) { "Only the main process shows dialogs" }.show(activity, content, run, onGone)

    override fun background(action: () -> Unit) = workers.execute(action)

    private companion object {
        const val WORKERS = 4
    }
}
