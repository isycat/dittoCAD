package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How the platform makes the dittoCAD running now the opener of dittoCAD's files on a double click, and tells whether it is. */
interface FileOpeners {
    /** Whether the dittoCAD running now opens [EXTENSIONS] files on a double click already. */
    fun opensThem(): Boolean

    /** Makes the dittoCAD running now open [EXTENSIONS] files on a double click. */
    fun takeThem()

    companion object {
        /** The files dittoCAD offers to open: its documents, STEP files in either spelling, and STEP files that carry a document. */
        val EXTENSIONS = listOf(FileForm.PART.extension, FileForm.STEP.extension, "stp", FileForm.STEPX.extension)
    }
}

/**
 * dittoCAD's offer, as it starts, to open its documents' files ([FileOpeners.EXTENSIONS]) when they are double-clicked,
 * with the dittoCAD running now: made only where the platform can be asked ([openers]), the user has not turned it off
 * ([offering], kept in [preferences] and shown in Settings) and it does not open them already. The window shows it in a
 * bar under its title bar ([FileTypesBar]). The platform is asked [away] from the window, as it reads and writes the system's settings.
 */
class FileTypesOffer(
    private val preferences: Preferences,
    private val openers: FileOpeners?,
    private val away: CoroutineDispatcher = Dispatchers.Default,
) {
    /** What the bar asks. */
    val question = "Make this dittoCAD open ${FileOpeners.EXTENSIONS.dropLast(1).joinToString(", ") { ".$it" }} and " +
        ".${FileOpeners.EXTENSIONS.last()} files when you double-click them?"

    /** Whether the offer is made at all, as Settings shows it; on at first. */
    var offering: Boolean by mutableStateOf(preferences[OFFER_FILE_TYPES] != "off")
        private set

    /** Whether the platform can be asked, so Settings shows the choice. */
    val possible: Boolean get() = openers != null

    /** Whether the offer stands, for the bar to show. */
    var asking: Boolean by mutableStateOf(false)
        private set

    /** Whether "Don't ask again" is ticked: either answer then turns the offer off for good. */
    var dontAskAgain: Boolean by mutableStateOf(false)

    /** Whether the files are being taken now, the bar's buttons waiting meanwhile. */
    var working: Boolean by mutableStateOf(false)
        private set

    /** Why taking them failed, which the bar shows in place of the question; null while it has not. */
    var failure: String? by mutableStateOf(null)
        private set

    /** Has the offer made, or not, from now on. */
    fun offering(offer: Boolean) {
        offering = offer
        preferences[OFFER_FILE_TYPES] = if (offer) "on" else "off"
        if (!offer) asking = false
    }

    /** Looks whether to make the offer, and makes it. */
    suspend fun look() {
        val openers = openers ?: return
        if (!offering) return
        val opens = withContext(away) { runCatching { openers.opensThem() }.getOrDefault(false) }
        if (!opens && offering) asking = true
    }

    /** Takes the files; or [failure] says why not. */
    suspend fun accept() {
        val openers = openers ?: return
        if (working) return
        working = true
        // The system can refuse for its own reasons, as a registry an administrator locked: they are said, never thrown.
        val taken = withContext(away) { runCatching { openers.takeThem() } }
        working = false
        taken.onSuccess {
            if (dontAskAgain) offering(false)
            asking = false
            failure = null
        }.onFailure { failed ->
            failure = "Could not make dittoCAD open its files: ${failed.message ?: failed::class.simpleName}"
        }
    }

    /** Puts the offer aside: until the next start, or for good where "Don't ask again" is ticked. */
    fun decline() {
        if (dontAskAgain) offering(false)
        asking = false
        failure = null
    }

    private companion object {
        const val OFFER_FILE_TYPES = "offer-file-types"
    }
}
