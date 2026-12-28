package dittocad.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.Dropdown
import com.isycat.compose.components.DropdownOption
import dittocad.viewport.BLACK_LEVEL_MOST
import dittocad.viewport.Smoothing
import dittocad.viewport.TangentEdges

/**
 * Settings, View: every choice of how the parts' views show the model, the view menu's among them, each kept between
 * runs and given at once to every part open. The view menu stays the quick way to the common ones; here is where every
 * one of them is found.
 */
@Composable
internal fun ColumnScope.ViewSettings(workspace: Workspace) {
    val viewing = workspace.viewing
    val parts = workspace.documents
    SettingRow(Language.spoken.projection()) {
        Dropdown(
            PROJECTIONS.map { (projection, title) -> DropdownOption(projection, title) },
            viewing.projection,
            { viewing.choose(it, parts) },
            Modifier.width(PROJECTION_WIDTH).testTag(PROJECTION_SETTING),
        )
    }
    SwitchRow(Language.spoken.orthoWhenOrbitedFaceOn(), viewing.orthoWhenFaceOn, ORTHO_LOCK) { viewing.orthoWhenFaceOn(it, parts) }
    // Searched, it shows with the switch it belongs to, found by that switch's words as by its own.
    if (settingShown(Language.spoken.orthoWhenOrbitedFaceOnWithin())) {
        NumberField(Language.spoken.within(), viewing.orthoWithin, ::orthoWithinCheck, { viewing.orthoWithin(it, parts) })
    }
    SettingRow(ORBIT_TITLE) {
        Pills(ORBITS, viewing.orbitAbout, { "$VIEW_SETTING:${it.name}" }) { viewing.choose(it, parts) }
    }
    SettingRow(HANDLES_TITLE) {
        Pills(HANDLE_SHOWS, viewing.handleShow, { "$VIEW_SETTING:HANDLES:${it.name}" }) { viewing.choose(it, parts) }
    }
    SwitchRow(Language.spoken.showOnlySignificantSizes(), viewing.faceSizes == FaceSizes.OVERALL, "$VIEW_SETTING:SIGNIFICANT") {
        viewing.choose(if (it) FaceSizes.OVERALL else FaceSizes.EVERY_EDGE, parts)
    }
    SwitchRow(Language.spoken.selectionThroughObjects(), viewing.selectionThrough, "$VIEW_SETTING:SELECTION_THROUGH") {
        viewing.showSelectionThrough(it, parts)
    }
    SwitchRow(Language.spoken.grid(), viewing.grid, "$VIEW_SETTING:GRID") { viewing.showGrid(it, parts) }
    SwitchRow(Language.spoken.gridOnlyInOrtho(), viewing.gridOnlyInOrtho, "$VIEW_SETTING:$ORTHO_GRID_CHOICE") {
        viewing.gridOnlyInOrtho = it
    }
    SwitchRow(BLOOM_TITLE, viewing.bloom, "$VIEW_SETTING:BLOOM") { viewing.showBloom(it, parts) }
    SwitchRow(FPS_TITLE, viewing.fps, "$VIEW_SETTING:FPS") { viewing.fps = it }
    // Set live as it is dragged or typed, every part's view with it.
    SettingRow(BLACK_LEVEL_TITLE) {
        Level(
            BLACK_LEVEL_TITLE,
            viewing.blackLevel.toDouble(),
            Modifier.width(LEVEL_SETTING_WIDTH).testTag("$VIEW_SETTING:BLACK_LEVEL"),
            most = BLACK_LEVEL_MOST.toDouble(),
        ) { viewing.showBlackLevel(it.toFloat(), parts) }
    }
    // The edges between faces that meet smoothly, as a fillet's with the faces it rounds between.
    SettingRow(TANGENT_EDGES_TITLE) {
        Pills(TangentEdges.entries.map { it to it.title }, viewing.tangentEdges, { "$TANGENT_EDGES_TAG:${it.name}" }) {
            viewing.tangentEdges = it
            parts.forEach(viewing::applyTo)
        }
    }
    // How the model's edges are smoothed: off, or one of the ways the renderer has, the cheapest first.
    SettingRow(SMOOTHING_TITLE) {
        Pills(Smoothing.entries.map { it to it.title }, viewing.smoothing, { "$SMOOTHING_TAG:${it.name}" }) {
            viewing.smoothing = it
            parts.forEach(viewing::applyTo)
        }
    }
}

/** A setting's row: its [title] at the left, its control at the right, every row one height so nothing shifts. */
@Composable
internal fun SettingRow(title: String, control: @Composable () -> Unit) {
    // While the settings are searched, a row shows where the search finds it, its words found lit.
    if (!settingShown(title)) return
    Row(Modifier.height(SETTING_ROW), verticalAlignment = Alignment.CenterVertically) {
        Text(searched(title), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        control()
    }
}

/** A setting that is on or off, as a switch tagged [tag]. */
@Composable
internal fun SwitchRow(title: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) = SettingRow(title) {
    Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
}

/** Several on or off settings of one thing in one row: each switch after its own label, where it has one. */
@Composable
internal fun SwitchesRow(title: String, vararg switches: RowSwitch) = SettingRow(title) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        switches.forEach { switch ->
            switch.label?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 16.dp, end = 8.dp))
            }
            Switch(switch.checked, switch.onChange, Modifier.testTag(switch.tag), enabled = switch.enabled)
        }
    }
}

/** One switch of a [SwitchesRow]: its label, whether it is on, its tag, whether it can be switched, and what switching does. */
internal class RowSwitch(
    val label: String?,
    val checked: Boolean,
    val tag: String,
    val enabled: Boolean = true,
    val onChange: (Boolean) -> Unit,
)

/** Marks the view settings' controls: this, a colon and the choice's name. */
const val VIEW_SETTING = "settings:view"

/** Marks the projection's choice in the settings. */
const val PROJECTION_SETTING = "settings:projection"

/** The settings' row of how edges between smoothly meeting faces are drawn: its title, and the tag its choices are found by. */
internal val TANGENT_EDGES_TITLE: String get() = Language.spoken.tangentEdges2()
const val TANGENT_EDGES_TAG = "settings:tangent-edges"

/** The settings' smoothing (anti-aliasing) row's title, and the tag its choices are found by. */
internal val SMOOTHING_TITLE: String get() = Language.spoken.smoothEdges2()
const val SMOOTHING_TAG = "settings:smoothing"

private val SETTING_ROW = 48.dp
private val PROJECTION_WIDTH = 260.dp
private val LEVEL_SETTING_WIDTH = 260.dp
