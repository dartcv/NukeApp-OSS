package io.github.nuke.oss.assembly

import android.app.Activity
import android.app.Application
import android.os.Bundle
import io.github.nuke.oss.feature.api.DialogButton
import io.github.nuke.oss.feature.api.DialogContent
import io.github.nuke.oss.i18n.R
import io.github.nuke.oss.i18n.Strings
import io.github.nuke.oss.ui.UiEnvironment
import io.github.nuke.oss.ui.show

/** Shows a [ScanNotice] inside the host. A failure here must not reach the host. */
internal class ScanDialog(
    private val environment: () -> UiEnvironment,
    /** While this says yes, the notice waits (the first-start welcome is in front). */
    private val blocked: () -> Boolean = { false },
    private val onFailure: (Throwable) -> Unit,
) : Application.ActivityLifecycleCallbacks {
    private val notice = ScanNotice<Activity>({ !it.isFinishing && !it.isDestroyed && !blocked() }, ::show)

    /** Main thread. */
    fun finished(content: ScanNotice.Content) = contained { notice.finished(content) }

    /** Main thread. Tries again after what held the notice back is gone. */
    fun recheck() = contained { notice.recheck() }

    override fun onActivityResumed(activity: Activity) = contained { notice.resumed(activity) }
    override fun onActivityPaused(activity: Activity) = notice.paused(activity)
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    private fun show(activity: Activity, content: ScanNotice.Content) {
        val result = if (content.failed == 0) Strings.get(R.string.scan_all_found) else Strings.get(R.string.scan_some_missing, content.failed)
        val environment = environment()
        val buttons = ArrayList<DialogButton>()
        environment.open?.let { open -> buttons += DialogButton(Strings.get(R.string.scan_settings)) { if (!activity.isFinishing) open(activity) } }
        if (content.restart) {
            buttons += DialogButton(Strings.get(R.string.scan_later))
            buttons += DialogButton(Strings.get(R.string.scan_restart), isMain = true) { environment.restart(activity) }
        } else {
            buttons += DialogButton(Strings.get(R.string.scan_ok), isMain = true)
        }
        val text = if (content.restart) result + "\n\n" + Strings.get(R.string.scan_restart_needed) else result
        environment.show(activity, DialogContent(Strings.get(R.string.scan_title), text, buttons = buttons), ::contained) {}
    }

    private fun contained(action: () -> Unit) {
        try {
            action()
        } catch (t: Throwable) {
            if (t is VirtualMachineError) throw t
            onFailure(t)
        }
    }
}
