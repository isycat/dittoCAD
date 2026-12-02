package dittocad.desktop

import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.ui.Commands
import dittocad.ui.SWITCH_FIELD
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.change
import dittocad.ui.newDocument
import java.awt.event.KeyEvent
import kotlin.math.abs

internal const val PATH_PATTERN_CHECK = "path-pattern"

/**
 * `path-pattern` (M5, patterns): a new document's 4 mm cube and a sketch of a 30 mm line bending into a quarter arc of
 * 10 mm. The cube picked and Pattern; in its inspector Placed set to Path and the Turn with path switch clicked on, then
 * Enter: a pattern along the sketch whose last copy, at the path's end where it runs along Y, is turned a quarter about
 * it, nothing wrong.
 */
internal fun UiRun.pathPattern(): String {
    val session = step("a new document with a cube and a bending path sketch") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val (withCube, _) = session.part.adding(CUBE, ExtrudeFeature(ProfileDefinition.Rectangle("4 mm", "4 mm"), "4 mm"))
        session.change(withCube.adding(PATH, SketchFeature(bend())).first)
        session
    }
    settled(session, "the cube and the path").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    val cube = step("the cube") { session.part.features.first { it.name == CUBE }.id }
    step("picking the cube") { session.view.select(Selection.Feature(cube)) }
    val count = step("the features") { session.part.features.size }
    if (!step("Pattern") { workspace.runCommand(Commands.PATTERN) }) fail("$name: Pattern is not offered for the cube")
    placedAlongPathTurning(session)
    key(KeyEvent.VK_ENTER, '\n', "Enter, the pattern made")
    if (!settles("the pattern made") {
            session.part.features.size == count + 1 && session.view.pickingFace == null &&
                session.view.inContext == null
        }
    ) {
        fail(
            "$name: Pattern and Enter left features ${session.part.features.size - count}, waiting for a face " +
                "${session.view.pickingFace}, curves ${session.view.pickingCurves}, in context ${session.view.inContext}, " +
                "placed ${(session.part.features.last().definition as? PatternFeature)?.placement}",
        )
    }
    settled(session, "the pattern made").takeIf { it.isNotEmpty() }?.let { fail("$name: the pattern: ${it.joinToString("; ")}") }
    val pattern = step("the pattern") { session.part.features.last() }
    val placement = (pattern.definition as? PatternFeature)?.placement
    if (placement !is Placement.Path || !placement.follows) fail("$name: the pattern is placed $placement, not along the path, turning")
    val copies = (pattern.definition as PatternFeature).count
    val last = step("the last copy") { session.evaluation.bodies[BodyId("${pattern.id.value}/$copies")]?.bounds }
        ?: fail("$name: the pattern made no copy ${pattern.id.value}/$copies")
    // At the end the path runs along +Y, a quarter turn on from +X: the cube turned about Z through (40, 10).
    if (abs(last.min.x - TURNED_X) > CLOSE || abs(last.min.y - END_Y) > CLOSE) {
        fail("$name: the last copy's corner is at (${last.min.x}, ${last.min.y}), not ($TURNED_X, $END_Y), turned at the path's end")
    }
    return "a cube patterned along a bending path by Pattern, Placed: $SPREAD_PATH and $TURN_WITH_PATH clicked on: $copies " +
        "copies, the last turned a quarter at the path's end, nothing wrong"
}

/** In the open pattern's inspector, Placed: Path clicked, then the Turn with path switch. */
private fun UiRun.placedAlongPathTurning(session: Session) {
    // Clicked where it stands once the inspector has settled: the pattern's tool opening as it is made takes buttons out
    // of the inspector's head, moving what is under it, and a click read from before lands on what moved there.
    var last: Any? = null
    settles("Placed: $SPREAD_PATH offered, standing still") {
        val now = boundsOfText(INSPECTOR_PANEL, SPREAD_PATH)
        (now != null && now == last).also { last = now }
    }
    val path = step("Placed: Path") { boundsOfText(INSPECTOR_PANEL, SPREAD_PATH) }
        ?: fail("$name: the pattern offers no Placed: $SPREAD_PATH, its inspector shows ${inspectorTexts()}")
    clickAt(path.center, "Placed: $SPREAD_PATH")
    if (!settles("the wait for a line ended") { session.view.pickingFace == null }) {
        fail("$name: placed along the path, the pattern still waits for a line")
    }
    settles("the $TURN_WITH_PATH switch") { nodesTagged("$SWITCH_FIELD:$TURN_WITH_PATH").isNotEmpty() }
    val turns =
        step(TURN_WITH_PATH) { nodesTagged("$SWITCH_FIELD:$TURN_WITH_PATH").firstOrNull()?.boundsInRoot }
            ?: fail("$name: a pattern along a path shows no $TURN_WITH_PATH switch")
    clickAt(turns.center, TURN_WITH_PATH)
}

/** A line from (0, 0) to (30, 0), then a quarter arc about (30, 10) to (40, 10). */
private fun bend(): SketchDefinition {
    var sketch = SketchDefinition()
    fun point(x: Double, y: Double) = sketch.addingPoint(x, y).also { sketch = it.first }.second
    val (start, corner, centre, end) = BEND.map { (x, y) -> point(x, y) }
    sketch = sketch.addingCurve { SketchCurve.Line(it, start, corner) }.first
    return sketch.addingCurve { SketchCurve.Arc(it, centre, corner, end, ARC_RADIUS) }.first
}

private const val CUBE = "Cube"
private const val PATH = "Path sketch"
private const val SPREAD_PATH = "Path"
private const val TURN_WITH_PATH = "Turn with path"
private const val ARC_RADIUS = 10.0
private const val LINE_LENGTH = 30.0
private val BEND = listOf(0.0 to 0.0, LINE_LENGTH to 0.0, LINE_LENGTH to ARC_RADIUS, LINE_LENGTH + ARC_RADIUS to ARC_RADIUS)
private const val TURNED_X = 36.0
private const val END_Y = 10.0
private const val CLOSE = 1e-6
