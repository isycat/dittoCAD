package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Icon
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.Option
import com.isycat.compose.ditto.PropertyRow
import com.isycat.compose.ditto.SelectField
import dittocad.code.units.Dimension
import dittocad.exchange.mesh.MeshUnit
import dittocad.model.exchange.MeshDetail
import dittocad.model.exchange.MeshFiles
import dittocad.model.exchange.MeshForm
import dittocad.model.exchange.MeshSettings
import com.isycat.compose.ditto.Field as SharedField

/**
 * How volumes are meshed for export and for slicers: Low, Medium or High detail, or
 * Custom, with its surface deviation, normal angle and longest side (blank for no limit) typed as any value is; the unit
 * the file counts in; and, where the number of [files] is asked, one file or a file per volume. Kept by [exporting] for
 * the next time.
 */
@Composable
fun MeshSettingsFields(exporting: MeshExporting, files: Boolean = true) {
    PropertyRow(Language.spoken.detail()) { MeshDetailChoice(exporting) }
    if (exporting.settings.detail == MeshDetail.CUSTOM) MeshLimit.entries.forEach { MeshLimitField(exporting, it) }
    PropertyRow(Language.spoken.unit()) { MeshUnitChoice(exporting) }
    if (files) {
        PropertyRow(Language.spoken.files()) {
            SelectField(
                MeshFiles.entries.map { Option(it, it.title) },
                exporting.settings.files,
                { exporting.change(exporting.settings.copy(files = it)) },
                Language.spoken.files(),
                Modifier.weight(1f).testTag(MESH_FILES),
            )
        }
    }
    MeshProblem(exporting)
}

/** Which of [slicers] opens the mesh, [chosen] now, each with the form it takes, or that its program is not on this computer. */
@Composable
internal fun SlicerChoice(slicers: Slicers, chosen: Slicer, choose: (Slicer) -> Unit) {
    PropertyRow(Language.spoken.slicer()) {
        SelectField(
            slicers.entries.map { Option(it, it.name, detail = if (slicers.missing(it)) NOT_FOUND else it.form.extension.uppercase()) },
            chosen,
            choose,
            Language.spoken.slicer(),
            Modifier.weight(1f).testTag(SLICER_CHOICE),
        )
    }
}

/** Settings, Mesh export: what [MeshSettingsFields] asks, but how many files, which each export asks for itself. */
internal fun SettingRows.meshSettings(exporting: MeshExporting) {
    val settings = exporting.settings
    val first = MeshSettings()
    select(Language.spoken.detail(), MeshDetail.entries.map { it to it.title }, Chosen(settings.detail, first.detail), MESH_DETAIL) {
        exporting.change(exporting.settings.copy(detail = it))
    }
    if (settings.detail == MeshDetail.CUSTOM) {
        MeshLimit.entries.forEach { limit ->
            val take = { typed: String -> exporting.change(limit.put(exporting.settings, typed)) }
            value(limit.title, limit.of(settings), limit.of(first), limit::check, take, limit.placeholder.orEmpty())
        }
    }
    select(Language.spoken.unit(), MeshUnit.entries.map { it to it.title }, Chosen(settings.unit, first.unit), MESH_UNIT) {
        exporting.change(exporting.settings.copy(unit = it))
    }
    if (settings.problem != null) whole(Language.spoken.meshExport()) { MeshProblem(exporting) }
}

@Composable
private fun RowScope.MeshDetailChoice(exporting: MeshExporting) = SelectField(
    MeshDetail.entries.map { Option(it, it.title) },
    exporting.settings.detail,
    { exporting.change(exporting.settings.copy(detail = it)) },
    Language.spoken.detail(),
    Modifier.weight(1f).testTag(MESH_DETAIL),
)

@Composable
private fun RowScope.MeshUnitChoice(exporting: MeshExporting) = SelectField(
    MeshUnit.entries.map { Option(it, it.title) },
    exporting.settings.unit,
    { exporting.change(exporting.settings.copy(unit = it)) },
    Language.spoken.unit(),
    Modifier.weight(1f).testTag(MESH_UNIT),
)

@Composable
private fun MeshProblem(exporting: MeshExporting) = exporting.settings.problem?.let { problem ->
    Text(problem, style = Ditto.type.small, color = Ditto.colors.error)
}

/** What a mesh of custom detail is held to, each typed as a value: how it is kept in the settings, and how it is checked. */
private enum class MeshLimit(
    private val said: () -> String,
    val dimension: Dimension,
    val of: (MeshSettings) -> String,
    val put: (MeshSettings, String) -> MeshSettings,
    val mayBeNone: Boolean = false,
) {
    DEVIATION(
        { Language.spoken.surfaceDeviation() },
        Dimension.LENGTH,
        { it.deviation },
        { settings, typed -> settings.copy(deviation = typed) },
    ),
    ANGLE({ Language.spoken.normalAngle() }, Dimension.ANGLE, { it.angle }, { settings, typed -> settings.copy(angle = typed) }),
    LONGEST_SIDE(
        { Language.spoken.longestSide() },
        Dimension.LENGTH,
        { it.longestSide.orEmpty() },
        { settings, typed -> settings.copy(longestSide = typed.ifBlank { null }) },
        mayBeNone = true,
    ),
    ;

    val title: String get() = said()

    /** What its box says while empty, where it may be left so. */
    val placeholder: String? get() = if (mayBeNone) Language.spoken.noLimit() else null

    fun check(typed: String): FieldCheck =
        if (mayBeNone && typed.isBlank()) FieldCheck.Valid(null, "") else expressionCheck(emptyMap(), dimension)(typed)
}

@Composable
private fun MeshLimitField(exporting: MeshExporting, limit: MeshLimit) = NumberField(
    limit.title,
    limit.of(exporting.settings),
    limit::check,
    { exporting.change(limit.put(exporting.settings, it)) },
    placeholder = limit.placeholder.orEmpty(),
)

/**
 * The slicers meshes are opened in, as Settings lists them: each its name, the form it takes, and how it starts, a
 * program and its arguments or an address with `$file` or `$uri` where the file goes; which is used is chosen in Export;
 * a warning where its program is not on this computer. Slicers are added, taken away, and those installed found again.
 */
@Composable
fun SlicerSettings(slicers: Slicers) {
    slicers.entries.forEachIndexed { index, slicer ->
        Column(
            Modifier.widthIn(max = SLICER_WIDTH).fillMaxWidth().padding(vertical = 6.dp).testTag("$SLICER_ROW$index"),
            Arrangement.spacedBy(6.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SharedField(slicer.name, {
                    slicers.edit(index, slicer.copy(name = it))
                }, Language.spoken.name(), Modifier.weight(1f).typingField { it.hasFocus })
                SelectField(
                    MeshForm.entries.map { Option(it, it.extension.uppercase()) },
                    slicer.form,
                    { slicers.edit(index, slicer.copy(form = it)) },
                    Language.spoken.slicerFileType(),
                    Modifier.width(FORM_WIDTH),
                )
                IconButton(Icons.Outlined.Delete, Language.spoken.removeNamed(slicer.name), { slicers.remove(index) })
            }
            val missing = slicers.missing(slicer)
            SharedField(
                slicer.launch,
                { slicers.edit(index, slicer.copy(launch = it)) },
                Language.spoken.howSlicerStarts(slicer.name),
                Modifier.padding(end = END_WIDTH).typingField { it.hasFocus }.testTag("$SLICER_LAUNCH$index"),
                placeholder = Language.spoken.cProgramFilesSlicerSlicerExe(),
                error = NOT_FOUND.takeIf { missing },
                room = missing,
                code = true,
                trail = {
                    if (missing) {
                        Icon(
                            Icons.Outlined.WarningAmber,
                            NOT_FOUND,
                            size = 16.dp,
                            tint = Ditto.colors.tertiary,
                        )
                    }
                },
            )
        }
    }
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(Language.spoken.addASlicer(), { slicers.add() }, Modifier.testTag(ADD_SLICER), icon = Icons.Outlined.Add)
        Button(Language.spoken.putBackTheBuiltInSlicers(), {
            slicers.reset()
        }, kind = ButtonKind.Text, icon = Icons.AutoMirrored.Outlined.Undo)
    }
}

/** What a slicer's warning says where its program is not on this computer. */
val NOT_FOUND: String get() = Language.spoken.notFoundOnThisComputer()

/** Marks the mesh detail, unit and files choices. */
const val MESH_DETAIL = "mesh-detail"
const val MESH_UNIT = "mesh-unit"
const val MESH_FILES = "mesh-files"

/** Marks the choice of slicer in the export dialog. */
const val SLICER_CHOICE = "slicer-choice"

/** Marks each slicer's row and its launch field in Settings, by its place in the list, and the button that adds one. */
const val SLICER_ROW = "slicer-row-"
const val SLICER_LAUNCH = "slicer-launch-"
const val ADD_SLICER = "add-slicer"

private val FORM_WIDTH = 88.dp

// A slicer's button at the end with the gap beside it, which its command ends before.
private val END_WIDTH = 36.dp
private val SLICER_WIDTH = 640.dp
