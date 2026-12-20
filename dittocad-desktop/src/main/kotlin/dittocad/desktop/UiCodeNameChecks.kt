package dittocad.desktop

import dittocad.kernel.check.MassProperties
import dittocad.model.document.CodeFeature
import dittocad.ui.CONVERT
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.available
import kotlin.math.abs

internal const val CODE_NAMES_CHECK = "code-names"

/**
 * `code-names` (regression case 604: names become Kotlin values): a new document's box named "Through hole" and Convert to
 * code run on it: its script declares `throughHole`, the volume is the same and nothing is wrong.
 */
internal fun UiRun.codeNames(): String {
    val (session, _) = boxDocument()
    val feature = step("the box's feature") { session.part.features.first().id }
    step("the box named $NAMED") {
        session.changeDocument(
            session.document.updatingPart(session.part.id) { p -> p.updating(feature) { it.copy(name = NAMED) } },
        )
    }
    settled(session, "the box renamed").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    val before = step("the box's volume") { volumeOf(session) }
    step("the box picked") { session.view.select(Selection.Feature(feature)) }
    // Whether the box has a code form is worked out beside the engine, its script run there (report 481): the command is
    // offered once that answer is in.
    if (!settles("Convert to code offered") { workspace.available(CONVERT) }) fail("$name: Convert to code is not offered for the box")
    if (!step("Convert to code") { workspace.runCommand(CONVERT) }) fail("$name: Convert to code did not run on the box")
    val source = step("its script") { (session.part.featureOrNull(feature)?.definition as? CodeFeature)?.source }
        ?: fail("$name: Convert to code made no script of the box: ${session.part.features.map { it.definition::class.simpleName }}")
    if (!Regex("""\bval\s+$VALUE\b""").containsMatchIn(source)) fail("$name: \"$NAMED\" became a script without `val $VALUE`:\n$source")
    settled(session, "the script run").takeIf { it.isNotEmpty() }?.let { fail("$name: the script: ${it.joinToString("; ")}") }
    val after = step("the script's volume") { volumeOf(session) }
    if (abs(after - before) > before * SAME_SHARE) fail("$name: as code, the box is $after mm³, not $before")
    val volumes = step("the volumes") { session.evaluation.bodies.size }
    if (volumes != 1) fail("$name: as code, the box is $volumes volumes")
    return "a box named \"$NAMED\" converted to code declares `$VALUE`, the same ${"%.0f".format(after)} mm³"
}

private fun volumeOf(session: Session) = session.evaluation.solids.values.sumOf { MassProperties.of(it).volume }

private const val NAMED = "Through hole"
private const val VALUE = "throughHole"
private const val SAME_SHARE = 1e-9
