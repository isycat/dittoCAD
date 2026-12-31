package dittocad.desktop

import com.isycat.editormodule.host.SessionHome
import dittocad.ui.DITTOCAD_UPDATES
import toolkit.appshell.update.Updates
import toolkit.files.FilePath
import toolkit.updates.Updater
import toolkit.updates.UpdaterConfig

/**
 * dittoCAD's own updates, from its signed releases (docs/updates.md), as the host's runner would have them: dittoCAD runs
 * its window itself ([runDittoWindow]), so it starts the updater, hands the window its question and starts anew itself.
 *
 * Only a release's build updates, and only from its one file (the portable exe): any other build, as one from a branch,
 * has no version (dittocad.revision.BUILD_VERSION), and nothing is looked for or asked. Where GitHub has no releases to show, as while the repository is
 * private, the updater finds nothing and says so in the log alone.
 *
 * [config] says where releases come from and which keys sign them, and [version] is the one that runs.
 */
internal class NewVersions(config: UpdaterConfig, private val version: String) {
    /** What the updater said before there was a log to write it in. */
    private val early = ArrayList<String>()

    @Volatile private var log: ((String) -> Unit)? = null

    private val updater = Updater(config, PROGRAM_ID, version) { line -> said(line) }

    @Synchronized
    private fun said(line: String) {
        log?.invoke(line) ?: early.add(line)
    }

    /**
     * The first thing the app does, before any window and before anything of the person's is read: a run that is only a
     * new version's look at whether it starts ends here, and a run started anew after an update waits for the one before
     * it to be gone. A version just put in place is known to run once the window has shown for a while (the window's
     * question says so), so it settles no other way.
     */
    fun start(arguments: List<String>) = updater.start(arguments, settles = null)

    /** The window's question whether to update, its choices kept in [home] and what is done told to [log]; null where nothing can be updated. */
    @Synchronized
    fun asked(home: SessionHome, log: (String) -> Unit): Updates? {
        this.log = log
        early.forEach(log)
        early.clear()
        val preferences = home.preferences ?: return null
        if (!updater.canUpdate) {
            log("no updates: dittoCAD runs from no single file, or is no release")
            return null
        }
        return Updates(updater, version, preferences)
    }

    /**
     * Once the window has closed well: this version runs, and where the person chose to update now, the new version is
     * started on the [files] that were open. Only files: dittoCAD opens no folder named at its start.
     */
    fun ended(updates: Updates?, files: List<FilePath>?) {
        updates ?: return
        updates.started()
        files?.let { open -> updates.startsAnew(open.filter { java.io.File(it.text).isFile }) }
    }

    companion object {
        /** dittoCAD's own: from its releases on GitHub, as the release this build is. */
        val OWN: NewVersions by lazy { NewVersions(DITTOCAD_UPDATES, DITTOCAD_UPDATES.version.orEmpty()) }
    }
}
