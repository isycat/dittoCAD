package dittocad.desktop

import dittocad.kernel.blend.Blends
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.evaluation.DatumGeometry
import dittocad.ui.Commands
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.viewport.EdgeKey
import java.awt.event.KeyEvent

internal const val LINE_ALONG_EDGE_CHECK = "line-along-edge"

/**
 * `line-along-edge` (the brief's feature list, owner priority 2, gap 4): a new document's box, one of its upright edges
 * picked and Line along edge run: a construction line linked to the edge's corners, lying along it. The box moved 20 mm
 * along X, the edge moves and the line with it, along the edge where it now stands.
 */
internal fun UiRun.lineAlongEdge(): String {
    val (session, _) = boxDocument()
    val box = step("the box") { session.part.features.first { it.name == BOX }.id.value }
    step("an upright edge of the box picked") {
        val edge = uprightEdge(session, box)
        session.view.select(Selection.Edges(listOf(EdgeKey(box, edge, FACES.map { FaceName("$box.$it") }.toSet()))))
    }
    val count = step("the features") { session.part.features.size }
    if (!step("Line along edge") {
            workspace.runCommand(Commands.LINE_ALONG_EDGE)
        }
    ) {
        fail("$name: Line along edge is not offered for an edge")
    }
    if (step("a tool open") { session.view.tool } != null) key(KeyEvent.VK_ENTER, '\n', "Enter, the line made")
    if (!settles("the line made") { session.part.features.size == count + 1 }) fail("$name: Line along edge made nothing")
    val line = step("the line") { session.part.features.last() }
    val datum = (line.definition as? ConstructionFeature)?.datum
    if (datum !is Datum.Through) fail("$name: the line is $datum, not linked to the edge's corners")
    val was = along(session, box, line.id, "made")
    step("the box moved 20 mm along X") {
        session.changeDocument(
            session.document.updatingPart(session.part.id) { p ->
                p.updating(p.features.first { it.name == BOX }.id) {
                    val extrude = it.definition as ExtrudeFeature
                    it.copy(definition = extrude.copy(origin = listOf(MOVED, "0 mm", "0 mm")))
                }
            },
        )
    }
    settled(session, "the box moved").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    if (along(session, box, line.id, "the box moved") == was) fail("$name: the box moved, the edge picked did not move")
    return "a line made along a picked edge of a box, linked to its corners, followed the edge as the box moved 20 mm"
}

/** The datum [line] lies along [box]'s upright edge where it stands, [stage]; where the edge starts. */
private fun UiRun.along(session: Session, box: String, line: dittocad.model.document.FeatureId, stage: String): Vec3 {
    val (edge, placed) = step("the edge and the line") {
        uprightEdge(session, box).let { it.startVertex.position to it.endVertex.position } to session.evaluation.datums[line]
    }
    val drawn = placed as? DatumGeometry.Line ?: fail("$name: $stage, the line is placed as $placed")
    val way = (edge.second - edge.first).normalized()
    val off = (drawn.origin - edge.first).let { it - way * (it dot way) }.length
    if (off > CLOSE || (drawn.direction.normalized() cross way).length > CLOSE) {
        fail("$name: $stage, the line runs from ${drawn.origin} along ${drawn.direction}, not along the edge ${edge.first}–${edge.second}")
    }
    return edge.first
}

/** The edge between [box]'s first two sides, which stands upright. */
private fun uprightEdge(session: Session, box: String) = Blends.edgesBetween(
    session.evaluation.bodies.getValue(BodyId(box)),
    FaceName("$box.${FACES[0]}"),
    FaceName("$box.${FACES[1]}"),
).single()

private val FACES = listOf("side0", "side1")
private const val MOVED = "20 mm"
private const val CLOSE = 1e-6
