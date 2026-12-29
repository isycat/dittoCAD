package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.isycat.compose.ditto.BarPlace
import com.isycat.compose.ditto.CubePlace

/**
 * Where the view cube and the action bar stand over the viewport, and the settings of what stands there, kept per user
 * in [preferences] as they change.
 */
class ViewPlaces(private val preferences: Preferences) {
    private var cubeAt: CubePlace by mutableStateOf(kept() ?: CubePlace.TopRight)

    /**
     * Whether the inspector shows with nothing selected, the part or the document; hidden at first, so it stands only
     * for what is selected, the part included where it is picked (regression case 324). A setting, kept as it changes,
     * which putting the panels back where they start leaves as it is.
     */
    var inspectorAlways: Boolean by mutableStateOf(preferences[INSPECTOR_ALWAYS] == ON)
        private set

    fun inspectorAlways(always: Boolean) {
        inspectorAlways = always
        preferences[INSPECTOR_ALWAYS] = if (always) ON else null
    }

    /** Where the view cube stands; kept as it changes. */
    var cube: CubePlace
        get() = cubeAt
        set(place) {
            cubeAt = place
            preferences[CUBE] = place.key
        }

    /** Where the action bar stands: docked at an edge of the view, or where it was let go. */
    var bar: BarPlace by mutableStateOf(BarPlace(preferences[BAR]))
        private set

    /** Keeps [saved], where the action bar was let go. */
    fun keepBar(saved: String) {
        preferences[BAR] = saved
    }

    private fun kept(): CubePlace? = preferences[CUBE]?.let { kept -> CubePlace.entries.firstOrNull { it.key == kept } }

    /** Puts the view cube and the action bar back where they start. */
    fun reset() {
        cubeAt = CubePlace.TopRight
        preferences[CUBE] = null
        preferences[BAR] = null
        bar = BarPlace()
    }

    private companion object {
        const val CUBE = "panel.view-cube"
        const val BAR = "panel.action-bar"
        const val INSPECTOR_ALWAYS = "panel.inspector-always"
        const val ON = "on"
        const val OFF = "off"
    }
}

/** What a place of the view cube is kept as. */
private val CubePlace.key: String get() = when (this) {
    CubePlace.TopLeft -> "top_left"
    CubePlace.Top -> "top_centre"
    CubePlace.TopRight -> "top_right"
    CubePlace.BottomLeft -> "bottom_left"
    CubePlace.Bottom -> "bottom_centre"
    CubePlace.BottomRight -> "bottom_right"
}

/** Puts the panels, the view cube and the action bar back where they start, as the settings' button does. */
fun Workspace.resetLayout() {
    panels.putBack()
    places.reset()
}
