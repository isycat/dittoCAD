package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dittocad.code.Checked
import dittocad.code.units.Dimension
import dittocad.model.evaluation.evaluateExpression
import dittocad.viewport.BLACK_LEVEL
import dittocad.viewport.BLACK_LEVEL_MOST
import dittocad.viewport.Projection
import dittocad.viewport.Smoothing
import dittocad.viewport.TangentEdges

/**
 * How the user chose parts' views to show the model, kept in [preferences]: how they project it, perspective with ortho
 * faces at first; which sizes a picked face shows, its overall ones at first; and what the view turns about, the
 * selection at first.
 */
class Viewing(private val preferences: Preferences) {
    var projection: Projection by mutableStateOf(
        preferences[PROJECTION]?.let { kept -> Projection.entries.firstOrNull { it.name == kept } }
            ?: Projection.PERSPECTIVE_WITH_ORTHO_FACES,
    )
        private set

    var grid: Boolean by mutableStateOf(preferences[GRID] != "off")
        private set

    private val orthoGrid = mutableStateOf(preferences[ORTHO_GRID] == "on")

    var gridOnlyInOrtho: Boolean
        get() = orthoGrid.value
        set(only) {
            orthoGrid.value = only
            preferences[ORTHO_GRID] = if (only) "on" else "off"
        }

    /** Whether what glows spreads its light round it (bloom); on at first; kept between runs as it is set. */
    var bloom: Boolean
        get() = bloomOn
        internal set(shown) {
            bloomOn = shown
            preferences[BLOOM] = if (shown) "on" else "off"
        }
    private var bloomOn: Boolean by mutableStateOf(preferences[BLOOM] != "off")

    /** Whether the frame rate shows at the viewport's top left ([FrameRateReadout]); on at first; kept between runs as it is set. */
    var fps: Boolean
        get() = fpsOn
        set(shown) {
            fpsOn = shown
            preferences[FPS] = if (shown) "on" else "off"
        }
    private var fpsOn: Boolean by mutableStateOf(preferences[FPS] != "off")

    /**
     * The grey black materials scatter light as, so a black part's faces still read by their turn to the lights: from
     * none to [BLACK_LEVEL_MOST]; [BLACK_LEVEL] at first; kept between runs as it is set.
     */
    var blackLevel: Float
        get() = blackLevelNow
        internal set(level) {
            blackLevelNow = level.coerceIn(0f, BLACK_LEVEL_MOST)
            preferences[BLACK_LEVEL_KEY] = blackLevelNow.toString()
        }
    private var blackLevelNow: Float by mutableStateOf(
        preferences[BLACK_LEVEL_KEY]?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, BLACK_LEVEL_MOST) ?: BLACK_LEVEL,
    )

    /** Whether what is selected shows through what is in front of it; on at first. */
    var selectionThrough: Boolean by mutableStateOf(preferences[THROUGH] != "off")
        private set

    /** Shows the selection through what is in front of it, or not, in every one of [parts] and those opened after. */
    fun showSelectionThrough(shown: Boolean, parts: List<Session>) {
        selectionThrough = shown
        preferences[THROUGH] = if (shown) "on" else "off"
        parts.forEach(::applyTo)
    }

    /** Whether, with ortho faces, the view goes parallel on coming face-on by orbiting too; off at first. */
    var orthoWhenFaceOn: Boolean by mutableStateOf(preferences[ORTHO_FACE_ON] == "on")
        private set

    /** Has the view go parallel on coming face-on by orbiting, or not, in every one of [parts] and those opened after. */
    fun orthoWhenFaceOn(on: Boolean, parts: List<Session>) {
        orthoWhenFaceOn = on
        preferences[ORTHO_FACE_ON] = if (on) "on" else "off"
        parts.forEach(::applyTo)
    }

    /** How far off face-on orbiting still locks the view, as the user wrote it; [ORTHO_WITHIN_FIRST] at first. */
    var orthoWithin: String by mutableStateOf(
        preferences[ORTHO_WITHIN]?.takeIf {
            orthoWithinCheck(it) is FieldCheck.Valid
        } ?: ORTHO_WITHIN_FIRST,
    )
        private set

    /** Makes [definition] how far off face-on orbiting locks the view, in every one of [parts] and those opened after. */
    fun orthoWithin(definition: String, parts: List<Session>) {
        if (orthoWithinCheck(definition) !is FieldCheck.Valid) return
        orthoWithin = definition
        preferences[ORTHO_WITHIN] = definition
        parts.forEach(::applyTo)
    }

    /** When a selected volume's or element's handles show; near the pointer at first. */
    var handleShow: HandleShow by mutableStateOf(
        preferences[HANDLES]?.let { kept -> HandleShow.entries.firstOrNull { it.name == kept } } ?: HandleShow.NEAR,
    )
        private set

    /** Makes [chosen] when handles show, in every one of [parts] and the parts opened after. */
    fun choose(chosen: HandleShow, parts: List<Session>) {
        handleShow = chosen
        preferences[HANDLES] = chosen.name
        parts.forEach(::applyTo)
    }

    private var tangents: TangentEdges by mutableStateOf(
        preferences[TANGENT_EDGES]?.let { kept -> TangentEdges.entries.firstOrNull { it.name == kept } } ?: TangentEdges.VISIBLE,
    )

    /**
     * How the edges between faces that meet smoothly are drawn: as any edge at first. Set, it is kept for the next start;
     * [applyTo] gives it to a part's view.
     */
    var tangentEdges: TangentEdges
        get() = tangents
        set(chosen) {
            tangents = chosen
            preferences[TANGENT_EDGES] = chosen.name
        }

    private var smoothed: Smoothing by mutableStateOf(
        preferences[SMOOTHING]?.let { kept -> Smoothing.entries.firstOrNull { it.name == kept } } ?: Smoothing.FAST,
    )

    /**
     * How the model's picture is smoothed where its edges would step from pixel to pixel; the fast way at first. Set, it
     * is kept, and is how the parts opened after are drawn; [applyTo] gives it to a part already open.
     */
    var smoothing: Smoothing
        get() = smoothed
        set(chosen) {
            smoothed = chosen
            preferences[SMOOTHING] = chosen.name
        }

    /** Whether code volumes offer their top-level vals as controls; on at first. */
    var offerValues: Boolean by mutableStateOf(preferences[VALUES] != "off")
        private set

    /** Has code volumes offer their top-level vals as controls or not, in every one of [parts] and those opened after. */
    fun offerValues(offered: Boolean, parts: List<Session>) {
        offerValues = offered
        preferences[VALUES] = if (offered) "on" else "off"
        parts.forEach(::applyTo)
    }

    /** Shows or hides the grid, in every one of [parts] and the parts opened after. */
    fun showGrid(shown: Boolean, parts: List<Session>) {
        grid = shown
        preferences[GRID] = if (shown) "on" else "off"
        parts.forEach(::applyTo)
    }

    var orbitAbout: OrbitAbout by mutableStateOf(
        preferences[ORBIT]?.let { kept -> OrbitAbout.entries.firstOrNull { it.name == kept } } ?: OrbitAbout.SELECTION,
    )
        private set

    var faceSizes: FaceSizes by mutableStateOf(
        preferences[FACE_SIZES]?.let { kept -> FaceSizes.entries.firstOrNull { it.name == kept } } ?: FaceSizes.OVERALL,
    )
        private set

    /** Makes [chosen] how views project, in every one of [parts] and the parts opened after. */
    fun choose(chosen: Projection, parts: List<Session>) {
        projection = chosen
        preferences[PROJECTION] = chosen.name
        parts.forEach(::applyTo)
    }

    /** Makes [chosen] the sizes a picked face shows, in every one of [parts] and the parts opened after. */
    fun choose(chosen: FaceSizes, parts: List<Session>) {
        faceSizes = chosen
        preferences[FACE_SIZES] = chosen.name
        parts.forEach(::applyTo)
    }

    /** Makes [chosen] what views turn about, in every one of [parts] and the parts opened after. */
    fun choose(chosen: OrbitAbout, parts: List<Session>) {
        orbitAbout = chosen
        preferences[ORBIT] = chosen.name
        parts.forEach(::applyTo)
    }

    /** Has [session]'s view project, size faces and turn as chosen. */
    fun applyTo(session: Session) {
        session.view.cameras.changed {
            it.copy(projection = projection, orthoWhenFaceOn = orthoWhenFaceOn, faceOnWithin = angleOf(orthoWithin) ?: 0.0)
        }
        session.view.faceSizes = faceSizes
        session.view.orbitAbout = orbitAbout
        session.view.grid = grid
        session.view.gridOnlyInOrtho = orthoGrid
        session.view.bloom = bloom
        session.view.blackLevel = blackLevel
        session.view.selectionThrough = selectionThrough
        session.view.handleShow = handleShow
        session.view.smoothing = smoothing
        session.view.tangentEdges = tangentEdges
        session.offerValues = offerValues
    }

    private companion object {
        const val PROJECTION = "view.projection"
        const val FACE_SIZES = "view.face-sizes"
        const val ORBIT = "view.orbit"
        const val GRID = "view.grid"
        const val ORTHO_GRID = "view.grid-only-in-ortho"
        const val BLOOM = "view.bloom"
        const val FPS = "view.fps"
        const val BLACK_LEVEL_KEY = "view.black-level"
        const val THROUGH = "view.selection-through"
        const val ORTHO_FACE_ON = "view.ortho-face-on"
        const val ORTHO_WITHIN = "view.ortho-within"
        const val HANDLES = "view.handles"
        const val SMOOTHING = "view.smoothing"
        const val TANGENT_EDGES = "view.tangentEdges"
        const val VALUES = "code.values"
    }
}

/** How far off face-on orbiting locks the view to ortho, until the user says otherwise. */
val ORTHO_WITHIN_FIRST = definitionOf("5", Dimension.ANGLE)

// More than this off every axis is no view: past it, a view between two faces would lock to one of them.
private val MOST_OFF = definitionOf("45", Dimension.ANGLE)

/** Whether [text] says how far off face-on to lock: an angle from none up to [MOST_OFF]. */
fun orthoWithinCheck(text: String): FieldCheck = when (val checked = expressionCheck(emptyMap(), Dimension.ANGLE)(text)) {
    is FieldCheck.Invalid -> checked
    is FieldCheck.Valid -> {
        val angle = angleOf(checked.definition) ?: 0.0
        val most = angleOf(MOST_OFF) ?: 0.0
        when {
            angle < 0 -> FieldCheck.Invalid("at least ${written(definitionOf("0", Dimension.ANGLE))}")
            angle > most -> FieldCheck.Invalid(Language.spoken.atMost(written(MOST_OFF)))
            else -> checked
        }
    }
}

/** [definition] as the interface writes what it comes to. */
private fun written(definition: String): String =
    (evaluateExpression(definition, emptyMap()) as? Checked.Accepted)?.value?.written(Units.shown) ?: definition

/** The angle [definition] comes to, in radians; null where it is no angle. */
private fun angleOf(definition: String): Double? =
    (evaluateExpression(definition, emptyMap()) as? Checked.Accepted)?.value?.takeIf { it.dimension == Dimension.ANGLE }?.value

/**
 * The eye at the end of the status line: a menu of how the views project the model, the one in use ticked; the grid;
 * and a reset of the part's view. The lasting preferences are in Settings, View (regression case 499).
 */
@Composable
fun ViewMenu(workspace: Workspace, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        PanelButton(
            Icons.Outlined.Visibility,
            VIEW_TITLE,
            modifier = Modifier.testTag(VIEW_MENU),
            selected = open,
            size = VIEW_BUTTON,
            iconSize = VIEW_ICON,
            // On the model with no surface (regression case 274).
            halo = true,
        ) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ClosesOnEscape { open = false }
            PROJECTIONS.forEach { (projection, title) ->
                Choice(title, workspace.viewing.projection == projection, projection.name) {
                    workspace.viewing.choose(projection, workspace.documents)
                    open = false
                }
            }
            if (workspace.viewing.projection == Projection.PERSPECTIVE_WITH_ORTHO_FACES) {
                Choice(Language.spoken.orthoWhenOrbitedFaceOn(), workspace.viewing.orthoWhenFaceOn, ORTHO_FACE_ON_CHOICE) {
                    workspace.viewing.orthoWhenFaceOn(!workspace.viewing.orthoWhenFaceOn, workspace.documents)
                    open = false
                }
            }
            // What the view orbits about, here as in Settings, View: report 499 took it out and the owner wants it back
            // (2026-11-19). The other preferences kept between runs are in Settings alone.
            Rule(Modifier.padding(vertical = 4.dp))
            Caption(ORBIT_TITLE, Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
            ORBITS.forEach { (about, title) ->
                Choice(title, workspace.viewing.orbitAbout == about, "$ORBIT_CHOICE:${about.name}") {
                    workspace.viewing.choose(about, workspace.documents)
                    open = false
                }
            }
            Rule(Modifier.padding(vertical = 4.dp))
            Choice(Language.spoken.grid(), workspace.viewing.grid, GRID_CHOICE) {
                workspace.viewing.showGrid(!workspace.viewing.grid, workspace.documents)
                open = false
            }
            Choice(Language.spoken.gridOnlyInOrtho(), workspace.viewing.gridOnlyInOrtho, ORTHO_GRID_CHOICE) {
                workspace.viewing.gridOnlyInOrtho = !workspace.viewing.gridOnlyInOrtho
                open = false
            }
            Choice(BLOOM_TITLE, workspace.viewing.bloom, BLOOM_CHOICE) {
                workspace.viewing.showBloom(!workspace.viewing.bloom, workspace.documents)
                open = false
            }
            Choice(Language.spoken.resetView(), chosen = false, name = RESET) {
                workspace.front?.view?.frameAll()
                open = false
            }
        }
    }
}

/** One of the view menu's choices, ticked where [chosen], tagged by [name]. */
@Composable
private fun Choice(title: String, chosen: Boolean, name: String, onClick: () -> Unit) = MenuRow(
    title,
    onClick = onClick,
    modifier = Modifier.testTag("$VIEW_MENU:$name"),
    leading = { Box(Modifier.size(MENU_ICON)) { if (chosen) Icon(Icons.Outlined.Check, null, Modifier.size(MENU_ICON)) } },
)

/** One pill of [options], the [chosen] one filled, each tagged by [tag]; a click on one [choose]s it. */
@Composable
internal fun <T> Pills(options: List<Pair<T, String>>, chosen: T, tag: (T) -> String, modifier: Modifier = Modifier, choose: (T) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.height(PILL_HEIGHT).clip(MaterialTheme.shapes.small)
            .border(1.dp, colors.outline, MaterialTheme.shapes.small).selectableGroup(),
    ) {
        options.forEachIndexed { index, (option, name) ->
            if (index > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(colors.outline))
            val selected = option == chosen
            Box(
                Modifier.fillMaxHeight().background(if (selected) colors.secondaryContainer else Color.Transparent)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { choose(option) })
                    .padding(horizontal = PILL_PADDING).testTag(tag(option)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    name,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) colors.onSecondaryContainer else colors.onSurface,
                    maxLines = 1,
                )
            }
        }
    }
}

/** The view menu's test tag; each choice's is this, a colon and its name. */
const val VIEW_MENU = "view-menu"

private val VIEW_TITLE: String get() = Language.spoken.view()

// The projections in the order the menu offers them, each with its title.
internal val PROJECTIONS get() = listOf(
    Projection.ORTHOGRAPHIC to Language.spoken.orthographic(),
    Projection.PERSPECTIVE to Language.spoken.perspective(),
    Projection.PERSPECTIVE_WITH_ORTHO_FACES to Language.spoken.perspectiveWithOrthoFaces(),
)

// What the view turns about, each with its title, in the order the menu offers them; and the toggle's and reset's names.
internal val ORBIT_TITLE: String get() = Language.spoken.orbitAround()

/** Marks the view menu's choices of what the view orbits about: this, a colon and the choice. */
const val ORBIT_CHOICE = "ORBIT"
internal val HANDLES_TITLE: String get() = Language.spoken.handles()

// When a selected volume's or element's handles show, each with its title.
internal val HANDLE_SHOWS get() = listOf(
    HandleShow.ALWAYS to Language.spoken.always(),
    HandleShow.NEAR to Language.spoken.nearPointer(),
    HandleShow.OFF to Language.spoken.off(),
)
internal val ORBITS get() = listOf(
    OrbitAbout.SELECTION to Language.spoken.selection(),
    OrbitAbout.CURSOR to Language.spoken.cursor(),
    OrbitAbout.CENTRE to Language.spoken.view(),
)
private const val RESET = "RESET"
private const val GRID_CHOICE = "GRID"
internal const val ORTHO_GRID_CHOICE = "GRID_ONLY_IN_ORTHO"
private const val BLOOM_CHOICE = "BLOOM"

/** Has what glows spread its light round it, or not, in every one of [parts] and the parts opened after. */
fun Viewing.showBloom(shown: Boolean, parts: List<Session>) {
    bloom = shown
    parts.forEach(::applyTo)
}

/** Black materials scatter light as the grey [level], in every one of [parts] and the parts opened after. */
fun Viewing.showBlackLevel(level: Float, parts: List<Session>) {
    blackLevel = level
    parts.forEach(::applyTo)
}

/** What Settings and the commands call the frame rate's readout. */
val FPS_TITLE: String get() = Language.spoken.showFps()

/** What Settings and the commands call the grey black materials scatter light as. */
val BLACK_LEVEL_TITLE: String get() = Language.spoken.blackLevel()

/** What the view menu, Settings and the commands call bloom: what glows spreading its light round it. */
val BLOOM_TITLE: String get() = Language.spoken.bloom()
private const val ORTHO_FACE_ON_CHOICE = "ORTHO_FACE_ON"

// A pill's height and each choice's room either side.
private val PILL_HEIGHT = 24.dp
private val PILL_PADDING = 10.dp

private val VIEW_BUTTON = 34.dp
private val VIEW_ICON = 20.dp
