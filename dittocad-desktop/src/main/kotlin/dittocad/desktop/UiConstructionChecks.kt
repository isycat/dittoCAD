package dittocad.desktop

import dittocad.kernel.blend.Blends
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.snapLinksOf
import dittocad.model.evaluation.DatumGeometry
import dittocad.ui.Commands
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import java.awt.event.KeyEvent
import kotlin.math.abs

internal const val CONSTRUCTION_FOLLOWS_CHECK = "construction-follows"

/**
 * `construction-follows` (M3, construction geometry from selection): a new document's box. Its top picked and Plane on
 * face run: a construction plane linked to the top, lying in it. An edge between the top and a side picked and Point at
 * midpoint run: a construction point linked to the edge, at its middle. The box made 10 mm taller and 20 mm longer: the
 * plane rises with the top and the point stays at the middle of the edge where it now stands.
 */
internal fun UiRun.constructionFollows(): String {
    val (session, box) = boxDocument()
    val maker = box.creator.value
    val plane = made(session, Commands.PLANE_ON_FACE, "Plane on face") {
        val top = bodyOf(session, box).faces.single { it.name == FaceName("$maker.$TOP") }
        Selection.Faces(listOf(FaceKey(box.value, top)))
    }
    if (!tied(session, plane)) fail("$name: Plane on face made ${datumOf(session, plane)}, not a plane linked to the top")
    val point = made(session, Commands.POINT_AT_MIDPOINT, "Point at midpoint") {
        val faces = setOf(FaceName("$maker.$TOP"), FaceName("$maker.$SIDE"))
        val (a, b) = faces.toList()
        val edge = Blends.edgesBetween(bodyOf(session, box), a, b).singleOrNull() ?: fail("$name: no single edge between the top and $SIDE")
        Selection.Edges(listOf(EdgeKey(box.value, edge, faces)))
    }
    if (!tied(session, point)) fail("$name: Point at midpoint made ${datumOf(session, point)}, not a point linked to the edge")
    followed(session, box, plane, point, "made")
    step("the box made 10 mm taller and 20 mm longer") {
        session.changeDocument(
            session.document.updatingPart(session.part.id) { part ->
                part.updating(part.features.first { it.name == BOX }.id) {
                    val extrude = it.definition as ExtrudeFeature
                    it.copy(definition = extrude.copy(profile = GROWN_PROFILE, distance = GROWN_HEIGHT))
                }
            },
        )
    }
    settled(session, "the box grown").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    followed(session, box, plane, point, "the box grown")
    return "a plane made on a box's top and a point at the middle of a top edge, each linked, followed the top and the " +
        "edge as the box grew 10 mm taller and 20 mm longer"
}

/** Picks what [pick] says, runs [command] and Enter where a tool opens: the one construction feature it made. */
private fun UiRun.made(session: Session, command: String, what: String, pick: () -> Selection): FeatureId {
    step("picking for $what") { session.view.select(pick()) }
    val count = step("the features") { session.part.features.size }
    if (!step(what) { workspace.runCommand(command) }) fail("$name: $what is not offered")
    if (step("a tool open") { session.view.tool } != null) key(KeyEvent.VK_ENTER, '\n', "Enter, the $what made")
    if (!settles("the $what made") { session.part.features.size == count + 1 }) fail("$name: $what made nothing")
    settled(session, "the $what made").takeIf { it.isNotEmpty() }?.let { fail("$name: $what: ${it.joinToString("; ")}") }
    step("picking nothing") { session.view.select(Selection.Empty) }
    return step("the $what") { session.part.features.last().id }
}

internal fun UiRun.datumOf(session: Session, feature: FeatureId) =
    step("the datum") { (session.part.feature(feature).definition as? ConstructionFeature)?.datum }

/** Whether a link holds [feature], construction tied to what it was made from. */
internal fun UiRun.tied(session: Session, feature: FeatureId): Boolean =
    step("the links") { session.document.snapLinksOf(session.active, HandleOwner.Feature(feature)).isNotEmpty() }

/** Fails unless [plane] lies in [box]'s top and [point] is at the middle of the top edge on [SIDE], as they stand [stage]. */
private fun UiRun.followed(session: Session, box: BodyId, plane: FeatureId, point: FeatureId, stage: String) {
    val (top, middle) = step("the top's height and the edge's middle, $stage") {
        val body = bodyOf(session, box)
        val maker = box.creator.value
        val height = body.vertices.maxOf { it.position.z }
        val edge = Blends.edgesBetween(body, FaceName("$maker.$TOP"), FaceName("$maker.$SIDE")).single()
        height to (edge.startVertex.position + edge.endVertex.position) * HALF
    }
    val placedPlane = step("the plane, $stage") { session.evaluation.datums[plane] } as? DatumGeometry.Plane
        ?: fail("$name: $stage, the plane is not placed as a plane")
    if (abs(placedPlane.frame.origin.z - top) > CLOSE || abs(abs(placedPlane.frame.z.z) - 1.0) > CLOSE) {
        fail("$name: $stage, the plane stands at ${placedPlane.frame.origin} facing ${placedPlane.frame.z}, not in the top at $top")
    }
    val placedPoint = step("the point, $stage") { session.evaluation.datums[point] } as? DatumGeometry.Point
        ?: fail("$name: $stage, the point is not placed as a point")
    if (placedPoint.at.distanceTo(middle) > CLOSE) fail("$name: $stage, the point is at ${placedPoint.at}, not the edge's middle $middle")
}

private const val TOP = "top"
private const val SIDE = "side0"
private const val HALF = 0.5
private const val CLOSE = 1e-6
private const val GROWN_HEIGHT = "30 mm"
private val GROWN_PROFILE = ProfileDefinition.Rectangle("80 mm", "40 mm")
