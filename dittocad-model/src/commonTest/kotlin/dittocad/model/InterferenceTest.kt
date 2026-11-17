package dittocad.model

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.ClashAnswer
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Interference
import kotlin.test.Test
import kotlin.test.assertEquals

/** Parts placed into each other's space are found to clash, by how much; parts only touching are not. */
class InterferenceTest {
    private val p1 = PartId("P1")
    private val p2 = PartId("P2")

    // Two 10 mm cubes, each from its own origin.
    private val document = Document().updatingPart(p1) {
        it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
    }
        .addingPart("Other").let { (two, other) ->
            two.updatingPart(other) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
        }

    private fun clashes(by: Vec3) =
        Interference.of(document, { Evaluator().evaluate(document.part(it)).bodies.values }, mapOf(p2 to Transform.translation(by)))

    @Test
    fun aCubeMovedHalfIntoAnotherClashesByWhatTheyShare() {
        val clash = clashes(Vec3(5.0, 0.0, 0.0)).single()
        assertEquals(p1 to p2, clash.a to clash.b)
        assertEquals(500.0, clash.volume, 1e-6)
    }

    @Test
    fun cubesFaceToFaceOrApartDoNotClash() {
        assertEquals(emptyList(), clashes(Vec3(10.0, 0.0, 0.0)))
        assertEquals(emptyList(), clashes(Vec3(30.0, 0.0, 0.0)))
    }

    /**
     * A valid assembly as files give it (owner, RC buggy): a pin seated in a bore whose sizes are given a few microns
     * apart, and a cube resting on another a micron into it, touch; half a millimetre into it is a clash.
     */
    @Test
    fun sizesAFewMicronsApartAreFacesTouchingNotAClash() {
        assertEquals(emptyList(), clashes(Vec3(9.999, 0.0, 0.0)))
        assertEquals(50.0, clashes(Vec3(9.5, 0.0, 0.0)).single().volume, 1e-6)
        val seated = Document().updatingPart(p1) { part ->
            part.adding("housing", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first.adding(
                "bore",
                ExtrudeFeature(
                    ProfileDefinition.Circle("5 mm"),
                    "20 mm",
                    origin = listOf("10 mm", "10 mm", "-5 mm"),
                    operation = Operation.Cut(),
                ),
            ).first
        }.addingPart("Bearing").let { (two, bearing) ->
            two.updatingPart(bearing) {
                it.adding(
                    "ring",
                    ExtrudeFeature(ProfileDefinition.Circle("5.002 mm"), "8 mm", origin = listOf("10 mm", "10 mm", "1 mm")),
                ).first
            }
        }
        assertEquals(emptyList(), Interference.of(seated, { Evaluator().evaluate(seated.part(it)).bodies.values }, emptyMap()))
    }

    @Test
    fun partsApartAreFoundByTheirBoxesAloneNoBodyMoved() {
        val bodies = { part: PartId -> Evaluator().evaluate(document.part(part)).bodies.values }
        val apart = Interference.candidates(document, bodies, mapOf(p2 to Transform.translation(Vec3(30.0, 0.0, 0.0))))
        assertEquals(emptyList(), apart.pairs)
        assertEquals(0, apart.bodiesPlaced, "a part moved costs no body moved where no pair of it is asked")
        val meeting = Interference.candidates(document, bodies, mapOf(p2 to Transform.translation(Vec3(5.0, 0.0, 0.0))))
        assertEquals(listOf(p1 to p2), meeting.pairs)
        assertEquals(0, meeting.bodiesPlaced, "nor until the pair is asked")
        meeting.clashOf(meeting.pairs.single())
        assertEquals(2, meeting.bodiesPlaced)
    }

    /** A pair whose answer was wanted no more before it was had is said to be so: never taken for parts clear of each other. */
    @Test
    fun aPairDroppedOnTheWayIsNotSaidToBeClear() {
        val bodies = { part: PartId -> Evaluator().evaluate(document.part(part)).bodies.values }
        val meeting = Interference.candidates(document, bodies, mapOf(p2 to Transform.translation(Vec3(5.0, 0.0, 0.0))))
        assertEquals(ClashAnswer.Dropped, meeting.asked(meeting.pairs.single()) { false })
        val compared = meeting.asked(meeting.pairs.single()) as ClashAnswer.Compared
        assertEquals(500.0, compared.clash?.volume ?: 0.0, 1e-6)
    }
}
