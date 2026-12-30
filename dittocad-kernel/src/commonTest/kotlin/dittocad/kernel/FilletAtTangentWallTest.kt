package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.MadeUpEnds
import dittocad.kernel.blend.carriedCuts
import dittocad.kernel.blend.foldsCutter
import dittocad.kernel.blend.overrunEnds
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.creasesSince
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FilletAtTangentWallTest {
    private fun extrude(name: String, frame: Frame, length: Double, start: Vec2, vararg path: Segment): Body =
        Solids.extrude(Profile(ProfileLoop.Path(start, path.toList() + Segment.LineTo(start))), frame, length, name).orThrow()

    // At one end the slot meets the round under the plate. At the other its flat wall starts where the ledge ends.
    private fun slottedPlate(): Body {
        val radius = 6.25
        val base = Solids.box(Vec3(16.0, 9.0, 7.0), "base", Frame(Vec3(-8.0, 2.0, -1.0), Vec3.X, Vec3.Y)).orThrow()
        val across = extrude(
            "across",
            Frame(Vec3.Y * 12.0, Vec3.X, Vec3.Z),
            12.0,
            Vec2(-6.5, -3.0),
            Segment.LineTo(Vec2(10.0, -3.0)),
            Segment.LineTo(Vec2(10.0, 0.0)),
            Segment.LineTo(Vec2(-4.5, 0.0)),
            Segment.ArcTo(Vec2(-6.5, -2.0), Vec2(-4.5, -2.0), true),
        )
        val along = extrude(
            "along",
            Frame(-Vec3.X * 9.0, Vec3.Y, Vec3.Z),
            18.0,
            Vec2(0.0, -2.5),
            Segment.LineTo(Vec2(radius + 1.0, -2.5)),
            Segment.LineTo(Vec2(radius + 1.0, -1.0)),
            Segment.ArcTo(Vec2(radius, 0.0), Vec2(radius + 1.0, 0.0), false),
            Segment.LineTo(Vec2(0.0, 0.0)),
        )
        val stock = Booleans.subtract(base, Booleans.intersect(across, along).orThrow()).orThrow()
        val slot = extrude(
            "slot",
            Frame(-Vec3.Z * 2.0, Vec3.X, Vec3.Y),
            10.0,
            Vec2(0.0, radius),
            Segment.ArcTo(Vec2(0.0, -radius), Vec2(0.0, 0.0), true),
            Segment.LineTo(Vec2(12.0, -radius)),
            Segment.LineTo(Vec2(12.0, radius)),
        )
        return Booleans.subtract(stock, slot).orThrow()
    }

    private fun Body.rim() = edges.single { it.curve is Circle && abs(it.midpoint.z) <= Tolerance.DEFAULT.linear && it.midpoint.x < 0.0 }

    @Test
    fun rollingOntoTheRoundAtOneEndStopsAtTheTangentWallAtTheOther() {
        val plate = slottedPlate()
        val edge = plate.rim()
        fun cuts(unrelated: Int): Long {
            val boxes = List(unrelated) { index ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", Frame(Vec3.X * (20.0 + index * 2.0), Vec3.X, Vec3.Y)).orThrow()
            }
            val stock = Body(plate.faces + boxes.flatMap { it.faces })
            val before = Booleans.runs
            val made = Blends.filletMade(stock, listOf(edge), 0.5, "round").orThrow()
            val work = Booleans.runs - before
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(stock), Tolerance.DEFAULT))
            assertFalse(made.foldsCutter(stock, "round"))
            assertTrue(made.creasesSince(stock).isEmpty())
            val faces = made.facesSince(stock).filter { it.name.value.startsWith("round") }
            val cap = faces.single { it.surface is Plane }
            assertEquals(setOf(cap.name), cap.origins)
            assertTrue(faces.all { made.facesCalled(it.name).single() === it })
            val torus = faces.single { it.surface is Torus }
            assertTrue(torus.edges.all { it.midpoint.x <= Tolerance.DEFAULT.linear })
            return work
        }
        val small = cuts(10)
        assertTrue(small > 0)
        assertEquals(small, cuts(1_000))
    }

    @Test
    fun theMirroredSlotAlsoStopsAtTheSeam() {
        val stock = slottedPlate().transformed(Transform.reflection(Vec3.ZERO, Vec3.X))
        val fit = Tolerance.DEFAULT
        val rim = stock.edges.single { it.curve is Circle && abs(it.midpoint.z) <= fit.linear && it.midpoint.x > 0.0 }
        val made = Blends.filletMade(stock, listOf(rim), 0.5, "round").orThrow()
        val arc = made.facesSince(stock).single { it.surface is Torus }
        val ends = arc.edges.flatMap { edge ->
            listOf(edge.startVertex.position.x, edge.endVertex.position.x) + edge.extremes(Vec3.X).map { edge.curve.point(it).x }
        }
        assertEquals(0.0, ends.min(), fit.linear)
        assertFalse(made.foldsCutter(stock, "round"))
        assertTrue(made.creasesSince(stock).isEmpty())
        assertTrue(BodyCheck.findings(made).isEmpty())
    }

    @Test
    fun closingAtTheTangentWallLeavesTheOtherEndAndExistingFaceNamesAlone() {
        val plate = slottedPlate()
        val edge = plate.rim()
        val edges = listOf(edge)
        val tolerance = Tolerance.DEFAULT
        val ends = MadeUpEnds(plate, edges, 0.5, "round", tolerance)
        val previous = ends.checks.carriedCuts(edges, 0.5, tolerance, trimmed = false)
            .map(ends::off).single { it.creasesSince(plate).isNotEmpty() }
        val upper = plate.edges.single { it.curve is Circle && it.midpoint.z > tolerance.linear && it.midpoint.x < 0.0 }
        val end = listOf(edge.startVertex, edge.endVertex).single { abs(it.position.x) <= tolerance.linear }
        assertEquals(setOf(end), plate.overrunEnds(previous, listOf(edge, upper), "round", tolerance))
        val untouched = previous.facesSince(plate).filter { it.name.value.startsWith("round") && it.surface !is Torus }
        assertEquals(2, untouched.size)
        val other = Solids.box(Vec3(1.0, 1.0, 1.0), "other", Frame(Vec3.X * 20.0, Vec3.X, Vec3.Y)).orThrow()
        val box = other.faces.mapIndexed { index, face ->
            when (index) {
                0 -> Face(face, FaceName("round.low~step0"))
                1 -> Face(face, FaceName("round.high~step0"))
                else -> face
            }
        }
        val stock = Body(plate.faces + box)
        val made = Blends.filletMade(stock, edges, 0.5, "round").orThrow()
        assertTrue(made.creasesSince(stock).isEmpty())
        assertFalse(made.foldsCutter(stock, "round"))
        assertTrue(made.facesSince(stock).none { face -> face.origins.any { "~step" in it.value } })
        box.forEach { assertSame(it, made.faceNamed(it.name)) }
        untouched.forEach { old ->
            val same = assertNotNull(made.faceCalled(old.name))
            assertEquals(old.origins, same.origins)
            assertEquals(old.edges.size, same.edges.size)
            old.edges.forEach { boundary ->
                assertTrue(same.edges.any { it.midpoint.distanceTo(boundary.midpoint) <= tolerance.linear })
            }
        }
    }
}
