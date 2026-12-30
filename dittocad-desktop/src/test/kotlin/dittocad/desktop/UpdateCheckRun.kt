package dittocad.desktop

import com.isycat.editormodule.host.SessionHome
import kotlinx.coroutines.runBlocking
import toolkit.files.FilePath
import toolkit.files.Preferences
import toolkit.updates.ReleaseFormat
import toolkit.updates.ReleaseServer
import toolkit.updates.UpdaterConfig
import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * The version a person has, in tools/deploy/update-check.py: dittoCAD's updates, as its window runs them, off the
 * check's own server and keys. `<answer> <server> <keys> <version> <preferences> [file]`, where answer is `next`
 * (For next launch), `now` (Now, then starting anew on the file, as the window does once it has closed) or `none` (only
 * look). Says on its output what it was asked, and ends with 0 where all went as asked.
 */
fun main(args: Array<String>) {
    val (answer, server, keys, version) = args
    val preferences = args[PREFERENCES]
    val versions = NewVersions(
        UpdaterConfig("isycat/dittoCAD", keys.split(','), ReleaseFormat(), version, ReleaseServer(server, server)),
        version,
    )
    versions.start(args.toList())
    val updates = versions.asked(SessionHome(Preferences(Path.of(preferences)), null, null)) { println("log: $it") }
    if (updates == null) {
        println("asked: nothing to update")
        exitProcess(if (answer == "none") 0 else 1)
    }
    runBlocking { updates.look() }
    val asked = updates.asking
    println("asked: ${asked?.version ?: "nothing"}")
    when {
        asked == null -> exitProcess(if (answer == "none") 0 else 1)
        answer == "next" -> runBlocking { updates.nextLaunch() }
        answer == "now" -> runBlocking {
            updates.now { versions.ended(updates, args.drop(OPEN_FROM).map(FilePath::of)) }
        }
    }
    println("failure: ${updates.failure ?: "none"}")
    exitProcess(if (updates.failure == null && answer != "none") 0 else 1)
}

/** Where the folder of the person's choices stands in the arguments. */
private const val PREFERENCES = 4

/** Where the files to open again stand in the arguments. */
private const val OPEN_FROM = 5
