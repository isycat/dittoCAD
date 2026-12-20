package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.document.SweepFeature
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * What a feature acts on, picked in the view inside its edit context (report 285): a click adds, a click on one it has
 * takes it away, each change one undo step, for each kind: a blend's edges and faces, an operation's targets, a path's
 * curves, a profile's regions.
 */
@OptIn(ExperimentalTestApi::class)
class ContextPicksTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")

    private fun ComposeUiTest.open(session: Session, feature: FeatureId) {
        // Seen from +x, -y and above: the top, the side at y = 0 and the side at x = 40 face the eye.
        session.view.camera = session.view.camera.turnedTo(Vec3(1.0, -1.0, 1.0).normalized())
        session.view.enter(null, feature)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
    }

    private fun ComposeUiTest.click(session: Session, x: Double, y: Double, z: Double) {
        val view = onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        val at = assertNotNull(session.view.camera.project(Vec3(x, y, z), size.width, size.height)).pixel.let {
            Offset(it.x.toFloat(), it.y.toFloat())
        }
        // Clicks apart in time, so a second on the same place is a click of its own, not a double click.
        mainClock.advanceTimeBy(CLICKS_APART)
        view.performMouseInput { moveTo(at) }
        waitForIdle()
        view.performMouseInput { click(at) }
        waitForIdle()
    }

    private fun Session.blend(id: FeatureId) = part.feature(id).definition as BlendFeature

    /** A press held still at the model point (x, y, z), long past a long press, then let go where it went down. */
    private fun ComposeUiTest.holdClick(session: Session, x: Double, y: Double, z: Double) {
        val view = onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        val at = assertNotNull(session.view.camera.project(Vec3(x, y, z), size.width, size.height)).pixel.let {
            Offset(it.x.toFloat(), it.y.toFloat())
        }
        mainClock.advanceTimeBy(CLICKS_APART)
        view.performMouseInput { moveTo(at) }
        waitForIdle()
        view.performMouseInput { press() }
        mainClock.advanceTimeBy(HELD)
        waitForIdle()
        view.performMouseInput { release() }
        waitForIdle()
    }

    @Test
    fun aHeldClickAddsAnEdgeAsAClickDoes() = uiTest {
        // Regression case 394: a click held a while before it is let go is a click to every tool, a chamfer's edges too.
        val (part, chamfer) = Part().adding("block", block).first.adding(
            "chamfer",
            BlendFeature(listOf(EdgeReference(FaceReference("F1.bottom"), FaceReference("F1.side0"))), "2 mm", BlendShape.CHAMFER),
        )
        val session = Session(part, "blend")
        open(session, chamfer)
        holdClick(session, 20.0, 0.0, 20.0)
        assertEquals(2, session.blend(chamfer).edges.size, "a held click on an edge adds it: ${session.blend(chamfer).edges}")
        assertTrue(session.view.through != null, "and what was under it is listed, to pick something else there")
    }

    @Test
    fun aFilletJustMadeTakesTheEdgesClickedNextAsItWaits() = uiTest {
        // Owner, 2026-11-16: a face picked, Fillet, and then no other face or edge could be clicked into it.
        val session = Session(Part().adding("block", block).first, "blend")
        val shown = session.view.shown.bodies.first()
        val (bottom, side) = listOf("F1.bottom", "F1.side0").map { name -> shown.body.faces.single { it.name.value == name } }
        val edge = bottom.edges.single { it in side.edges }
        session.blend(Blended(listOf(EdgeKey(shown.id, edge, setOf(bottom.name, side.name)))), BlendShape.FILLET)
        val fillet = (session.view.selection as Selection.Feature).id
        session.view.camera = session.view.camera.turnedTo(Vec3(1.0, -1.0, 1.0).normalized())
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        click(session, 20.0, 0.0, 20.0)
        assertEquals(2, session.blend(fillet).edges.size, "the edge clicked is added to it: ${session.blend(fillet).edges}")
        click(session, 20.0, 0.0, 20.0)
        assertEquals(1, session.blend(fillet).edges.size, "and clicked again, taken from it")
    }

    @Test
    fun anEdgePickedFromWhatAHeldPressListsIsAddedAsAClickAddsIt() {
        val (part, chamfer) = Part().adding("block", block).first.adding(
            "chamfer",
            BlendFeature(listOf(EdgeReference(FaceReference("F1.bottom"), FaceReference("F1.side0"))), "2 mm", BlendShape.CHAMFER),
        )
        val session = Session(part, "blend")
        session.view.enter(null, chamfer)
        val shown = session.view.shown.bodies.first()
        val (top, side) = listOf("F1.top", "F1.side0").map { name -> shown.body.faces.single { it.name.value == name } }
        val edge = top.edges.single { it in side.edges }
        val key = EdgeKey(shown.id, edge, setOf(top.name, side.name))
        session.pickThrough(Pick.OnEdge(key), adding = false)
        assertEquals(2, session.blend(chamfer).edges.size, "picked from the list, as a click on it: ${session.blend(chamfer).edges}")
    }

    @Test
    fun aBlendsEdgesArePickedInItsContextAndItsRoundStandsForTheEdge() = uiTest {
        val (part, round) = Part().adding("block", block).first.adding(
            "round",
            BlendFeature(
                listOf(EdgeReference(FaceReference("F1.bottom"), FaceReference("F1.side0"))),
                "2 mm",
                BlendShape.FILLET,
            ),
        )
        val session = Session(part, "blend")
        open(session, round)
        click(session, 20.0, 0.0, 20.0)
        assertEquals(2, session.blend(round).edges.size, "a click on an edge adds it: ${session.blend(round).edges}")
        assertEquals(emptyList(), session.evaluation.problems)
        val added = session.blend(round).edges.last()
        // The edge is rounded now; where it was, the round it made stands for it.
        click(session, 20.0, 0.0, 20.0)
        assertFalse(added in session.blend(round).edges, "a click on its round takes it away")
        session.undo()
        assertTrue(added in session.blend(round).edges, "each change one undo step")
    }

    @Test
    fun aBlendsFacesArePickedInItsContextLikeItsEdges() = uiTest {
        val (part, round) = Part().adding("block", block).first.adding(
            "round",
            BlendFeature(
                listOf(EdgeReference(FaceReference("F1.bottom"), FaceReference("F1.side0"))),
                "2 mm",
                BlendShape.CHAMFER,
            ),
        )
        val session = Session(part, "blend")
        open(session, round)
        click(session, 20.0, 20.0, 20.0)
        assertEquals(listOf(FaceReference("F1.top")), session.blend(round).faces, "a click on a face adds it, every edge round it")
        assertEquals(emptyList(), session.evaluation.problems)
        click(session, 20.0, 20.0, 20.0)
        assertEquals(emptyList(), session.blend(round).faces, "a click on it again takes it away")
        assertEquals(1, session.blend(round).edges.size)
    }

    @Test
    fun anOperationsTargetsArePickedInItsContext() = uiTest {
        val (blocks, _) = Part().adding("a", block).first.adding("b", block.copy(origin = listOf("60 mm", "0 mm", "0 mm")))
        val (part, cut) = blocks.adding(
            "cut",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("10 mm", "10 mm"),
                "-30 mm",
                origin = listOf("15 mm", "15 mm", "25 mm"),
                operation = Operation.Cut(),
            ),
        )
        val session = Session(part, "cut")
        val other = BodyId("F2")
        assertFalse(other in session.evaluation.targetsOf(cut)?.targets.orEmpty())
        open(session, cut)
        click(session, 80.0, 20.0, 20.0)
        assertTrue(other in session.evaluation.targetsOf(cut)?.targets.orEmpty(), "a click on a volume makes it a target")
        click(session, 80.0, 20.0, 20.0)
        assertFalse(other in session.evaluation.targetsOf(cut)?.targets.orEmpty(), "a click on a target takes it away")
        session.undo()
        assertTrue(other in session.evaluation.targetsOf(cut)?.targets.orEmpty(), "each change one undo step")
    }

    @Test
    fun aPathsCurvesArePickedInItsContext() = uiTest {
        val (withProfile, profile) = Part().adding(
            "profile",
            SketchFeature(
                lines(
                    listOf(
                        -2.0 to -2.0,
                        2.0 to -2.0,
                        2.0 to 2.0,
                        -2.0 to 2.0,
                    ),
                    closed = true,
                ).copy(plane = SketchPlane.XZ),
            ),
        )
        val (part, bent) = withProfile.adding("bent", SketchFeature(lines(listOf(0.0 to 0.0, 0.0 to 30.0, 20.0 to 30.0))))
        val session = Session(part, "sweep").also { it.sweepSketch(profile, Sweep.SWEEP) }
        val sweep = session.part.features.last().id
        val path = { (session.part.feature(sweep).definition as SweepFeature).path as PathReference.Curves }
        assertEquals(PathReference.Curves(bent, listOf(SketchCurveId("C4"), SketchCurveId("C5"))), path())
        open(session, sweep)
        click(session, 10.0, 30.0, 0.0)
        assertEquals(listOf(SketchCurveId("C4")), path().curves, "a click on a curve of the path takes it away")
        click(session, 10.0, 30.0, 0.0)
        assertEquals(setOf(SketchCurveId("C4"), SketchCurveId("C5")), path().curves.toSet(), "a click on another adds it")
    }

    @Test
    fun aProfilesRegionsArePickedInItsContext() = uiTest {
        val two = lines(listOf(0.0 to 0.0, 10.0 to 0.0, 10.0 to 10.0, 0.0 to 10.0), closed = true).let { first ->
            val second = lines(listOf(30.0 to 0.0, 40.0 to 0.0, 40.0 to 10.0, 30.0 to 10.0), closed = true, from = first.nextId)
            first.copy(points = first.points + second.points, curves = first.curves + second.curves, nextId = second.nextId)
        }
        val (withSketch, sketch) = Part().adding("squares", SketchFeature(two))
        val (part, extrusion) = withSketch.adding("extrusion", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "5 mm"))
        val session = Session(part, "regions")
        val regions = {
            (session.part.feature(extrusion).definition as ExtrudeFeature).profile.let {
                (it as ProfileDefinition.Sketched).regions
            }
        }
        val both = session.regionsIn(ProfileDefinition.Sketched(sketch))
        assertEquals(2, both.size)
        open(session, extrusion)
        click(session, 35.0, 5.0, 0.0)
        assertEquals(1, regions()?.size, "a click on a region swept takes it away: ${regions()}")
        click(session, 5.0, 5.0, 0.0)
        assertEquals(1, regions()?.size, "the last region stays: a profile of none would make nothing")
        click(session, 35.0, 5.0, 0.0)
        assertEquals(both.toSet(), regions()?.toSet(), "a click on a region not swept adds it")
        assertEquals(emptyList(), session.evaluation.problems)
    }
}

/** A sketch of lines through [corners] in turn, joined back to the first where [closed], its ids counted [from]. */
internal fun lines(corners: List<Pair<Double, Double>>, closed: Boolean = false, from: Int = 1): SketchDefinition {
    val points = corners.mapIndexed { i, (x, y) -> SketchPoint(SketchPointId("P${from + i}"), x, y) }
    val ends = points.zipWithNext() + if (closed) listOf(points.last() to points.first()) else emptyList()
    val curves = ends.mapIndexed { i, (a, b) -> SketchCurve.Line(SketchCurveId("C${from + points.size + i}"), a.id, b.id) }
    return SketchDefinition(points = points, curves = curves, nextId = from + points.size + curves.size)
}

/** Time enough between two clicks for the second not to make a double click. */
internal const val CLICKS_APART = 1_000L

// Longer than any long press.
private const val HELD = 2_000L
