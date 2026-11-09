package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.pointAt
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.numbers.LengthUnit
import dittocad.numbers.Notation
import dittocad.numbers.floatingPointArtifacts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The numbers in the kernel's failure messages and remedies, written through the one formatter: never an artifact. */
class FailureTextTest {
    private fun failureOf(outcome: Outcome<Body>): Failure = assertIs<Outcome.Failed>(outcome).failure.also { failure ->
        listOfNotNull(failure.message, failure.remedy).forEach { assertEquals(emptyList(), floatingPointArtifacts(it), it) }
    }

    @Test
    fun anExtrusionWithoutThicknessSaysWhatIsNeeded() {
        val flat = failureOf(Solids.extrude(Profile.rectangle(10.0, 10.0), Frame.WORLD, 0.1 + 0.2 - 0.3, "flat"))
        assertEquals("an extrusion of 0 mm has no thickness", flat.message)
        assertEquals("use a distance larger than 0.0000001 mm", flat.remedy)
        val backwards = failureOf(Solids.extrude(Profile.rectangle(1.0, 1.0), Frame.WORLD, -2.5, "backwards"))
        assertEquals("an extrusion of -2.5 mm has no thickness", backwards.message)
    }

    @Test
    fun aCircleTooSmallSaysHowSmall() {
        assertEquals("a circle of radius 0.00000003 mm is a point", failureOf(Solids.cylinder(3e-8, 10.0, "pin")).message)
    }

    @Test
    fun aBlendTooLargeForItsEdgesSaysWhatFits() {
        val body = box(40.0, 30.0, 20.0)
        val top = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.top"), FaceName("box.side$it")) }
        val remedies = listOf(15.0, 15.0000001, 20.0, 100.0).map { radius -> failureOf(Blends.fillet(body, top, radius, "f")).remedy }
        assertEquals("use a radius of at most 14.999 mm", remedies.first())
        failureOf(Blends.chamfer(body, top, 15.5, "c"))
    }

    @Test
    fun aFaceLiftedOffItsEdgesReportsTheGap() {
        val cube = box(10.0, 10.0, 10.0)
        val lifted = Body(
            cube.faces.map { face ->
                val plane = face.surface as? Plane
                if (face.name != FaceName("box.top") || plane == null) {
                    face
                } else {
                    Face(Plane(plane.frame.copy(origin = plane.frame.origin + plane.frame.z * 0.0003)), face.forward, face.loops, face.name)
                }
            },
        )
        assertEquals(listOf("an edge lies 0.0003 mm off box.top"), BodyCheck.findings(lifted).map { it.message }.distinct())
    }

    @Test
    fun positionsAreWrittenAsLengths() {
        assertEquals("(0 mm, 10.5 mm, -0.0001 mm)", pointAt(Vec3(0.0, 10.5, -0.0001)).written(Notation.DEFAULT))
        assertEquals("(0.3 mm, 3 mm, 0 mm)", pointAt(Vec3(0.1 + 0.2, 2.9999999999997, -1e-17)).written(Notation.DEFAULT))
    }

    @Test
    fun aFailureKeepsItsSizesForTheReadersUnits() {
        val inches = Notation(lengthUnit = LengthUnit.INCH)
        val backwards = failureOf(Solids.extrude(Profile.rectangle(1.0, 1.0), Frame.WORLD, -25.4, "backwards"))
        assertEquals("an extrusion of -25.4 mm has no thickness", backwards.message, "in millimetres where no reader says")
        assertEquals("an extrusion of -1 in has no thickness", backwards.said.written(inches))
        assertEquals("use a distance larger than 0.000000004 in", backwards.fix?.written(inches))
        val body = box(40.0, 30.0, 20.0)
        val top = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.top"), FaceName("box.side$it")) }
        assertEquals("use a radius of at most 0.591 in", failureOf(Blends.fillet(body, top, 20.0, "f")).fix?.written(inches))
    }
}
