package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.MovedCopies
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PatternFeature
import dittocad.model.document.PatternWay
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.LaidOut
import dittocad.model.evaluation.patterningParts
import dittocad.model.evaluation.solidRead
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A mirror image is its source's one solid under a reflecting motion: a mirror making a new body, a feature reflected in
 * a plane, a pattern of a mirror image and a part linked as a mirror image lay out no volume and copy no body; a mirror
 * that adds to or cuts a volume lays its image out once, as the tool. What each makes is the reflection, read laid out.
 */
class MirrorImagesStandTest {
    private fun counts() = LaidOut.count to MovedCopies.bodies

    private fun evaluated(part: Part): Pair<Evaluation, Pair<Long, Long>> {
        val before = counts()
        val evaluation = Evaluator().evaluate(part)
        val (laid, copied) = counts()
        assertEquals(emptyList(), evaluation.problems)
        return evaluation to (laid - before.first to copied - before.second)
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue(expected.distanceTo(actual) <= 1e-6, "$what: expected $expected, got $actual")

    /** A 10 × 20 × 30 mm block with its corner at (5, 0, 0): 6000 mm³, its middle at (10, 10, 15). */
    private fun block() = Part().adding(
        "block",
        ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "20 mm"), "30 mm", origin = listOf("5 mm", "0 mm", "0 mm")),
    )

    private fun Evaluation.assertSound(id: BodyId, centroid: Vec3) {
        val volume = bodies.getValue(id)
        val laid = volume.laidOut()
        assertEquals(emptyList(), BodyCheck.findings(laid), "$id sound laid out")
        val mass = MassProperties.of(laid)
        assertNear(6000.0, mass.volume, "$id's volume, its faces facing out")
        assertNear(centroid, mass.centroid, "$id's middle")
    }

    @Test
    fun aMirrorMakingANewBodyIsItsSourcesSolidReflectedWithNothingLaidOut() {
        val (part, source) = block()
        val (mirrored, mirror) = part.adding("image", MirrorFeature(source))
        val (evaluation, made) = evaluated(mirrored)
        assertEquals(0L to 0L, made, "volumes laid out, bodies copied")
        val image = evaluation.bodies.getValue(BodyId.of(mirror))
        assertTrue(image.reflects, "the image is its solid under a reflection")
        assertTrue(image.solidRead() === evaluation.bodies.getValue(BodyId.of(source)).solidRead(), "one solid, the source's")
        evaluation.assertSound(BodyId.of(mirror), Vec3(-10.0, 10.0, 15.0))
    }

    @Test
    fun aMirrorJoinedToItsSourceLaysItsImageOutOnceAsTheTool() {
        val (part, source) = block()
        val side = FaceLink(BodyId(source.value), "${source.value}.side1")
        val (joined, _) = part.adding("image", MirrorFeature(source, PlaneReference.Face(side), Operation.Add()))
        val (evaluation, made) = evaluated(joined)
        assertEquals(1L, made.first, "the image laid out once, as the tool")
        val whole = MassProperties.of(evaluation.bodies.getValue(BodyId.of(source)).laidOut())
        assertNear(12000.0, whole.volume, "the block and its image as one")
        assertNear(Vec3(15.0, 10.0, 15.0), whole.centroid, "about the side at x = 15")
    }

    @Test
    fun aFeatureReflectedInAPlaneStandsReflectedWithNothingLaidOut() {
        val (part, source) = block()
        val reflected = part.updating(source) { it.copy(mirroredIn = PlaneReference.Principal(SketchPlane.YZ)) }
        val (evaluation, made) = evaluated(reflected)
        assertEquals(0L to 0L, made, "volumes laid out, bodies copied")
        assertTrue(evaluation.bodies.getValue(BodyId.of(source)).reflects)
        evaluation.assertSound(BodyId.of(source), Vec3(-10.0, 10.0, 15.0))
    }

    @Test
    fun aPatternOfAMirrorImageCarriesItsSolidWithNothingLaidOut() {
        val (part, source) = block()
        val (mirrored, mirror) = part.adding("image", MirrorFeature(source))
        val (patterned, pattern) = mirrored.adding("row", PatternFeature(mirror, Placement.Along(Axis.Y, "50 mm"), count = "3"))
        val (evaluation, made) = evaluated(patterned)
        assertEquals(0L to 0L, made, "volumes laid out, bodies copied")
        listOf(2, 3).forEach { place ->
            val id = BodyId.of(pattern, "$place")
            assertTrue(evaluation.bodies.getValue(id).reflects, "copy $place a mirror image")
            evaluation.assertSound(id, Vec3(-10.0, 10.0 + 50.0 * (place - 1), 15.0))
        }
    }

    @Test
    fun aPartLinkedAsAMirrorImageIsItsSourcesSolidReflectedWithNothingLaidOut() {
        val p2 = PartId("P2")
        val document = Document().updatingPart(PartId("P1")) {
            it.adding("base", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "5 mm")).first
        }.addingPart("Block").let { (document, block) ->
            document.updatingPart(block) {
                it.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
            }
        }
        val turned = Transform.translation(Vec3(2.0, 3.0, 0.0)) after Transform.rotation(Vec3.Z, 0.5)
        val mirrored = Joining.placing(document, mapOf(p2 to turned))
            .patterningParts(listOf(p2), "Mirror", PatternWay.Mirror(listOf(1.0, 0.0, 0.0), "20 mm"))
        val image = mirrored.patterns.single().copies.single().part
        val evaluator = Evaluator()
        val source = evaluator.evaluate(mirrored, p2).bodies.values.single()
        val before = counts()
        val reflected = evaluator.evaluate(mirrored, image).bodies.values.single()
        assertEquals(before, counts(), "volumes laid out, bodies copied")
        assertTrue(reflected.reflects, "the image is its solid under a reflection")
        assertTrue(reflected.solidRead() === source.solidRead(), "one solid, the source's")
        assertNear(1000.0, MassProperties.of(reflected.laidOut()).volume, "its faces facing out")
    }
}
