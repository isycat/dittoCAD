package dittocad.ui

import dittocad.kernel.blend.Blends
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.DraftFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Frames of a turn counted, each asking where the selected volume's size goes. */
private const val TURNS = 24

/** Turned this far each frame, in radians. */
private const val STEP = 0.13

/**
 * The most rays a frame of a turn may cast to place one size: whether a place is seen and what it is drawn over are
 * each a ray through the model, asked only of the places that could still be the best. Before, every place was asked
 * every frame: a shelled block's every corner of its walls (20 rays a frame), a drafted block's every point of its sides
 * (16), a chamfer round a block's top both rays for each of its places (16). With these points seen and over what they
 * are, the shell now asks 2, the draft 2 to 8 and the chamfer 4 to 9.
 */
private const val SHELL_RAYS = 4
private const val DRAFT_RAYS = 8
private const val CHAMFER_RAYS = 10

/** Where a volume's size goes, chosen as the view turns, asks the model as few rays as the choice allows. */
class SizePlacesScoredTest {
    private fun block(made: (FeatureId) -> FeatureDefinition): Pair<Session, FeatureId> {
        val (part, block) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        val (withIt, feature) = part.adding("made", made(block))
        return Session(withIt, "block").also { assertEquals(emptyList(), it.evaluation.problems) } to feature
    }

    /** The rays each frame of a turn asks to place [feature]'s sizes, with whether a point is seen and what is under it. */
    private fun raysEachFrame(session: Session, feature: FeatureId): List<Int> {
        val start = session.view.camera
        return (1..TURNS).map { step ->
            val camera = start.orbited(STEP * step, STEP / 2 * step)
            var rays = 0
            // As the model would answer, the same for the same point: points above the middle seen, the rest hidden.
            val visible = { point: Vec3 ->
                rays++
                point.z > 10.0
            }
            val over = { point: Vec3 ->
                rays++
                if (point.x > 20.0) Over.AIR else Over.SAME_BODY
            }
            val sizes = drivenSizes(
                session.part.feature(feature),
                session.evaluation.parameters.inScope,
                camera,
                visible = visible,
                over = over,
                scene = session.view.shown,
            )
            assertTrue(sizes.isNotEmpty(), "no size at turn $step")
            rays
        }
    }

    @Test
    fun aShellsThicknessAsksAFewRaysAFrameNotOneForEveryCornerOfItsWalls() {
        val (shelled, shell) = block { ShellFeature("2 mm", open = listOf(FaceReference("${it.value}.top"))) }
        val rays = raysEachFrame(shelled, shell)
        assertTrue(rays.max() <= SHELL_RAYS, "a frame of the turn cast up to ${rays.max()} rays: $rays")
    }

    @Test
    fun aDraftsAngleAsksAFewRaysAFrameNotOneForEveryPointOfItsFaces() {
        val (drafted, draft) = block { block -> DraftFeature((0..3).map { FaceReference("${block.value}.side$it") }, "5 deg") }
        val rays = raysEachFrame(drafted, draft)
        assertTrue(rays.max() <= DRAFT_RAYS, "a frame of the turn cast up to ${rays.max()} rays: $rays")
    }

    @Test
    fun aChamfersDistanceAsksAFewRaysAFrameNotTwoForEveryPlaceOnItsFaces() {
        val session = Session(
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
            "block",
        )
        // Every edge round the top chamfered: a place for its size on each face it makes.
        val body = session.evaluation.bodies.getValue(BodyId("F1"))
        val edges = (0..3).map { side ->
            val faces = setOf(FaceName("F1.top"), FaceName("F1.side$side"))
            EdgeKey("F1", Blends.edgesBetween(body, FaceName("F1.top"), FaceName("F1.side$side")).single(), faces)
        }
        session.blend(Blended(edges), BlendShape.CHAMFER)
        val chamfer = session.part.features.last()
        session.update(chamfer.id) { it.copy(definition = (it.definition as BlendFeature).copy(size = "2 mm")) }
        assertEquals(emptyList(), session.evaluation.problems)
        val rays = raysEachFrame(session, chamfer.id)
        assertTrue(rays.max() <= CHAMFER_RAYS, "a frame of the turn cast up to ${rays.max()} rays: $rays")
    }
}
