package dittocad.model

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.featuresMoving
import dittocad.model.evaluation.BeforeFaceMove
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.beforeFaceMove
import dittocad.model.evaluation.bodyBeforeFaceMove
import dittocad.model.evaluation.faceMoving
import dittocad.model.evaluation.pressingOrPulling
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Scoping what a drag's steps ask about a face's moves changes no answer: the body before a face's move carried on from
 * the step before ([beforeFaceMove]) is the one found by going through the part, where the order stands and where it
 * does not; and the features that move a face, looked up ([Part.featuresMoving]), are those a search of the part finds, in
 * the parts edits make as in one made whole.
 */
class BeforeFaceMoveCarriedTest {
    private val plate = BodyId("F1")
    private val top = FaceName("F1.top")

    /** A plate among other volumes, its top pulled out by an extension, and a hole cut near one end after. */
    private fun part(depth: String = "10 mm", pulled: String = "2 mm", hole: String = "5 mm"): Part {
        val plates = (0 until OTHERS).fold(Part()) { made, i ->
            val at = listOf("${i * APART} mm", "0 mm", "0 mm")
            val block = ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), depth, origin = at)
            made.adding("plate ${i + 1}", block).first
        }
        val at = listOf("20 mm", "0 mm", "20 mm")
        val cut = ExtrudeFeature(ProfileDefinition.Circle(hole), "-40 mm", origin = at, operation = Operation.Cut())
        return plates.pressingOrPulling(top, pulled).first.adding("hole", cut).first
    }

    private fun searched(part: Part, face: FaceReference): List<FeatureId> =
        part.features.filter { face in it.definition.facesMoved }.map { it.id }

    @Test
    fun eachStepOfADragCarriesTheBodyBeforeAMoveOnAndFindsTheOneGoingThroughThePartFinds() {
        val evaluator = Evaluator()
        var kept: BeforeFaceMove? = null
        val carried = (0 until STEPS).map { step ->
            val part = part(pulled = "${2 + step} mm")
            val evaluation = evaluator.evaluate(part)
            val moving = part.faceMoving(top)
            val now = evaluation.beforeFaceMove(part, top, plate, moving, null, kept)
            assertSame(evaluation.bodyBeforeFaceMove(part, top, plate, moving, null), now.body, "the body before the extension, step $step")
            kept = now
            now.carried
        }
        assertEquals(listOf(false) + List(STEPS - 1) { true }, carried, "found once, then carried on")
    }

    @Test
    fun aNewMovesPlaceIsCarriedOnWhileAnotherSizeIsDragged() {
        val evaluator = Evaluator()
        var kept: BeforeFaceMove? = null
        val carried = (0 until STEPS).map { step ->
            val part = part(hole = "${5 + step} mm")
            val evaluation = evaluator.evaluate(part)
            val side = FaceName("F2.top")
            val now = evaluation.beforeFaceMove(part, side, BodyId("F2"), null, null, kept)
            val found = evaluation.bodyBeforeFaceMove(part, side, BodyId("F2"), null, null)
            assertSame(found, now.body, "the body a new move would apply to, step $step")
            kept = now
            now.carried
        }
        assertTrue(carried.drop(1).all { it }, "carried on after the first: $carried")
    }

    @Test
    fun aChangeOfOrderOrOfWhatLeavesTheBodyFindsItAnew() {
        val evaluator = Evaluator()
        val first = part()
        val before = evaluator.evaluate(first).beforeFaceMove(first, top, plate, first.faceMoving(top), null)
        // Another feature put before the move: the order is another.
        val boss = ExtrudeFeature(ProfileDefinition.Circle("4 mm"), "3 mm", origin = listOf("0 mm", "0 mm", "10 mm"))
        val (added, _) = first.adding("boss", boss, priority = -1)
        val evaluation = evaluator.evaluate(added)
        val now = evaluation.beforeFaceMove(added, top, plate, added.faceMoving(top), null, before)
        assertTrue(!now.carried, "found anew where the order changed")
        assertSame(evaluation.bodyBeforeFaceMove(added, top, plate, added.faceMoving(top), null), now.body)
    }

    @Test
    fun theFeaturesThatMoveAFaceAreLookedUpAsASearchFindsThem() {
        val face = FaceReference(top.value)
        val made = part()
        assertEquals(searched(made, face), made.featuresMoving(face).map { it.id })
        val moving = checkNotNull(made.faceMoving(top))
        // Its distance edited: the faces it moves stand, and what moves each face is carried on.
        val resized = made.updating(moving) { it.copy(definition = (it.definition as FaceMoveFeature).copy(distance = "7 mm")) }
        assertEquals(listOf(moving), resized.featuresMoving(face).map { it.id })
        assertEquals("7 mm", (resized.featuresMoving(face).single().definition as FaceMoveFeature).distance, "the feature as edited")
        // Made to move another face: found for that face, and no more for the first.
        val other = FaceReference("F2.top")
        val repointed = resized.updating(moving) { it.copy(definition = (it.definition as FaceMoveFeature).copy(face = other)) }
        listOf(face, other).forEach { assertEquals(searched(repointed, it), repointed.featuresMoving(it).map { mover -> mover.id }, "$it") }
        assertEquals(null, repointed.faceMoving(top))
        assertEquals(moving, repointed.faceMoving(FaceName(other.value)))
    }

    private companion object {
        const val OTHERS = 3
        const val APART = 100
        const val STEPS = 4
    }
}
