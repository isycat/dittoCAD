package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Where the view cube and the action bar stand over the viewport, and the settings of what stands there, kept per user
 * in [preferences] as they change.
 */
class ViewPlaces(private val preferences: Preferences) {
    private var cubeAt: Anchor by mutableStateOf(kept(CUBE) ?: Anchor.TOP_RIGHT)
    private var barAt: Anchor by mutableStateOf(kept(BAR) ?: Anchor.BOTTOM_CENTRE)
    private var cubeEdge: Boolean by mutableStateOf(preferences[CUBE_EDGE] != INNER)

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

    /**
     * Whether the title bar shows the command search box; shown at first. Hidden, the command palette's keys still open
     * the palette. A setting, kept as it changes, which putting the panels back where they start leaves as it is.
     */
    var commandBox: Boolean by mutableStateOf(preferences[COMMAND_BOX] != OFF)
        private set

    fun commandBox(shown: Boolean) {
        commandBox = shown
        preferences[COMMAND_BOX] = if (shown) null else OFF
    }

    /** Where the view cube stands; kept as it changes. */
    var cube: Anchor
        get() = cubeAt
        set(place) {
            cubeAt = place
            preferences[CUBE] = place.name.lowercase()
        }

    /** Where the action bar stands; kept as it changes. */
    var bar: Anchor
        get() = barAt
        set(place) {
            barAt = place
            preferences[BAR] = place.name.lowercase()
        }

    /**
     * Where the view cube and the action bar stand at one place, whether the cube is the one at the edge, the bar inside
     * it, as at first; else the bar is at the edge (regression case 201). Kept as it changes.
     */
    var cubeAtEdge: Boolean
        get() = cubeEdge
        set(edge) {
            cubeEdge = edge
            preferences[CUBE_EDGE] = if (edge) null else INNER
        }

    private fun kept(key: String): Anchor? = preferences[key]?.let { kept -> Anchor.entries.firstOrNull { it.name.lowercase() == kept } }

    /** Puts the view cube and the action bar back where they start. */
    fun reset() {
        cubeAt = Anchor.TOP_RIGHT
        preferences[CUBE] = null
        barAt = Anchor.BOTTOM_CENTRE
        preferences[BAR] = null
        cubeEdge = true
        preferences[CUBE_EDGE] = null
    }

    private companion object {
        const val CUBE = "panel.view-cube"
        const val BAR = "panel.action-bar"
        const val CUBE_EDGE = "panel.view-cube-edge"
        const val INNER = "inner"
        const val INSPECTOR_ALWAYS = "panel.inspector-always"
        const val ON = "on"
        const val COMMAND_BOX = "title-bar.command-box"
        const val OFF = "off"
    }
}

/** Puts the panels, the view cube and the action bar back where they start, as the settings' button does. */
fun Workspace.resetLayout() {
    panels.reset()
    places.reset()
}
