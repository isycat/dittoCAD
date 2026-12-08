package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.Dropdown
import com.isycat.compose.components.DropdownOption
import com.isycat.compose.components.HoverTooltip
import dittocad.code.units.Dimension
import dittocad.exchange.mesh.MeshUnit
import dittocad.model.exchange.MeshDetail
import dittocad.model.exchange.MeshFiles
import dittocad.model.exchange.MeshForm

/**
 * How volumes are meshed for export and for slicers: Low, Medium or High detail, or
 * Custom, with its surface deviation, normal angle and longest side (blank for no limit) typed as any value is; the unit
 * the file counts in; and, where [files] is asked, one file or a file per volume. Kept by [exporting] for the next time.
 */
@Composable
fun MeshSettingsFields(exporting: MeshExporting, files: Boolean) {
    val settings = exporting.settings
    SettingRow(Language.spoken.detail()) {
        Dropdown(
            MeshDetail.entries.map { DropdownOption(it, it.title) },
            settings.detail,
            { exporting.change(settings.copy(detail = it)) },
            Modifier.width(CHOICE_WIDTH).testTag(MESH_DETAIL),
        )
    }
    // Searched in the settings, each value shows where the search finds it.
    if (settings.detail == MeshDetail.CUSTOM && settingShown(Language.spoken.surfaceDeviation())) {
        NumberField(Language.spoken.surfaceDeviation(), settings.deviation, expressionCheck(emptyMap(), Dimension.LENGTH), {
            exporting.change(exporting.settings.copy(deviation = it))
        })
    }
    if (settings.detail == MeshDetail.CUSTOM && settingShown(Language.spoken.normalAngle())) {
        NumberField(Language.spoken.normalAngle(), settings.angle, expressionCheck(emptyMap(), Dimension.ANGLE), {
            exporting.change(exporting.settings.copy(angle = it))
        })
    }
    if (settings.detail == MeshDetail.CUSTOM && settingShown(Language.spoken.longestSide())) {
        NumberField(
            Language.spoken.longestSide(),
            settings.longestSide.orEmpty(),
            { text -> if (text.isBlank()) FieldCheck.Valid(null, "") else expressionCheck(emptyMap(), Dimension.LENGTH)(text) },
            { exporting.change(exporting.settings.copy(longestSide = it.ifBlank { null })) },
            placeholder = Language.spoken.noLimit(),
        )
    }
    SettingRow(Language.spoken.unit()) {
        Dropdown(
            MeshUnit.entries.map { DropdownOption(it, it.title) },
            settings.unit,
            { exporting.change(settings.copy(unit = it)) },
            Modifier.width(CHOICE_WIDTH).testTag(MESH_UNIT),
        )
    }
    if (files) {
        SettingRow(Language.spoken.files()) {
            Dropdown(
                MeshFiles.entries.map { DropdownOption(it, it.title) },
                settings.files,
                { exporting.change(settings.copy(files = it)) },
                Modifier.width(CHOICE_WIDTH).testTag(MESH_FILES),
            )
        }
    }
    settings.problem?.let { problem ->
        Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

/**
 * The slicers Send to slicer opens meshes in, as Settings lists them: each its name, the form it takes, and how it
 * starts, a program and its arguments or an address with `$file` or `$uri` where the file goes; the one used picked,
 * a warning where its program is not on this computer. Slicers are added, taken away, and the built-in list put back.
 */
@Composable
fun SlicerSettings(slicers: Slicers) {
    val chosen = slicers.chosen
    // Searched in the settings, the slicers show where the search finds one of them, or their heading.
    if (!settingShown(slicers.entries.joinToString(" ") { it.name })) return
    slicers.entries.forEachIndexed { index, slicer ->
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("$SLICER_ROW$index")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(slicer == chosen, onClick = { slicers.choose(slicer) }, modifier = Modifier.pointerTarget())
                Field(slicer.name, { slicers.edit(index, slicer.copy(name = it)) }, Modifier.weight(1f))
                Dropdown(
                    MeshForm.entries.map { DropdownOption(it, it.extension.uppercase()) },
                    slicer.form,
                    { slicers.edit(index, slicer.copy(form = it)) },
                    Modifier.padding(start = 8.dp).width(FORM_WIDTH),
                )
                PanelButton(Icons.Outlined.Delete, "Remove ${slicer.name}") { slicers.remove(index) }
            }
            Row(Modifier.padding(start = RADIO_WIDTH), verticalAlignment = Alignment.CenterVertically) {
                val missing = slicers.found(slicer) == false
                Field(
                    slicer.launch,
                    { slicers.edit(index, slicer.copy(launch = it)) },
                    Modifier.weight(1f).testTag("$SLICER_LAUNCH$index"),
                    code = true,
                    invalid = slicer.launch.isNotBlank() && missing,
                    placeholder = Language.spoken.cProgramFilesSlicerSlicerExe(),
                    end = if (missing) {
                        {
                            HoverTooltip(tooltip = { Tip(NOT_FOUND) }) {
                                Icon(
                                    Icons.Outlined.WarningAmber,
                                    NOT_FOUND,
                                    Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        PanelButton(Icons.Outlined.Add, "Add a slicer", modifier = Modifier.testTag(ADD_SLICER)) { slicers.add() }
        PanelButton(Icons.Outlined.RestartAlt, Language.spoken.putBackTheBuiltInSlicers()) { slicers.reset() }
    }
}

/** What a slicer's warning says where its program is not on this computer. */
val NOT_FOUND: String get() = Language.spoken.notFoundOnThisComputer()

/** Marks the mesh detail, unit and files choices. */
const val MESH_DETAIL = "mesh-detail"
const val MESH_UNIT = "mesh-unit"
const val MESH_FILES = "mesh-files"

/** Marks each slicer's row and its launch field in Settings, by its place in the list, and the button that adds one. */
const val SLICER_ROW = "slicer-row-"
const val SLICER_LAUNCH = "slicer-launch-"
const val ADD_SLICER = "add-slicer"

private val CHOICE_WIDTH = 160.dp
private val FORM_WIDTH = 88.dp
private val RADIO_WIDTH = 48.dp
