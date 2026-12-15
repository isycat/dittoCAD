package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.SlidingContacts
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SteppedPlane
import dittocad.kernel.construct.stepFace
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SlidingContactsTest {
    private val front = FaceName("block.side0")

    private fun block(y: Double): Body {
        val outline = Profile.polygon(
            listOf(Vec2(-y, y), Vec2(10.0 + y, y), Vec2(20.0, 10.0), Vec2(-10.0, 10.0)),
        )
        val solid = Solids.extrude(outline, Frame.WORLD, 5.0, "block").orThrow()
        val ends = listOf("block.side1", "block.side3").flatMap { Blends.edgesBetween(solid, front, FaceName(it)) }
        return Blends.fillet(solid, ends, 1.0, "rim").orThrow()
    }

    @Test
    fun aStepKeepsBothRoundsWhereTheyWere() {
        val original = block(0.0)
        val face = assertNotNull(original.faceCalled(front))
        val step = SteppedPlane(original, face, Tolerance.DEFAULT)
        val before = checkedProperties(original).volume
        val area = face.bounds.size.x * face.bounds.size.z
        for (y in listOf(-0.5, 0.5)) {
            val actual = assertNotNull(step.moved(Vec3.Y * y))
            assertNear(before - area * y, checkedProperties(actual).volume, 1e-6, "volume")
            assertEquals(original.faces.size + 2, actual.faces.size)
            original.faces.filter { it.surface is Cylinder }.forEach { round ->
                assertEquals(round, actual.faceCalled(round.name))
            }
        }
    }

    @Test
    fun shorteningTheSharedWallEdgeLeavesNoOverlappingRail() {
        val box = Solids.box(Vec3(6.0, 6.0, 6.0), "block").orThrow()
        val edge = Blends.edgesBetween(box, front, FaceName("block.side1"))
        val original = Blends.fillet(box, edge, 1.0, "rim").orThrow()
        val moved = Shells.stepFace(original, front, -0.5).orThrow()
        assertNear(15.0, checkedProperties(original).volume - checkedProperties(moved).volume, 1e-6, "volume")
        val top = FaceName("block.top")
        val end = FaceName("block.side3")
        val shared = Blends.edgesBetween(moved, top, end).single()
        assertNear(5.5, shared.startVertex.position.distanceTo(shared.endVertex.position), 1e-6, "length")
    }

    @Test
    fun aRoundCanMoveRadiallyBetweenFourSteps() {
        val box = Solids.box(Vec3(6.0, 6.0, 6.0), "box").orThrow()
        val original = Blends.fillet(box, box.edges, 1.0, "rim").orThrow()
        val face = original.faces.first { it.surface is Cylinder }
        val before = checkedProperties(original).volume
        for (distance in listOf(-0.5, 0.5)) {
            val moved = Shells.stepFace(original, face.name, distance).orThrow()
            val radius = 1.0 + distance
            val change = kotlin.math.PI * (radius * radius - 1.0)
            assertNear(before + change, checkedProperties(moved).volume, 1e-6, "volume")
            assertEquals(original.faces.size + 4, moved.faces.size)
            val cap = assertNotNull(moved.faceCalled(face.name))
            assertEquals(radius, (cap.surface as Cylinder).radius)
        }
    }

    @Test
    fun aStepCutsThroughTheSlopingEndOfTheWall() {
        val original = block(0.0)
        val frontFace = assertNotNull(original.faceCalled(front))
        val reach = original.bounds.size.length
        val corner = Vec3(frontFace.bounds.max.x, 0.25, 5.0)
        val plane = Frame.fromZ(corner, Vec3(1.0, 1.0, 1.0))
        val square = Profile.rectangle(reach * 2, reach * 2, Vec2(-reach, -reach))
        val cut = Solids.extrude(square, plane, reach, "slope").orThrow()
        val body = Booleans.subtract(original, cut).orThrow()
        val face = assertNotNull(body.faceCalled(front))
        val step = SteppedPlane(body, face, Tolerance.DEFAULT)
        val result = assertNotNull(step.moved(Vec3.Y * 0.5))
        val removed = face.bounds.size.x * face.bounds.size.z * 0.5 - 0.25 * 0.25 * 0.25 / 6
        assertNear(removed, checkedProperties(body).volume - checkedProperties(result).volume, 1e-6, "volume")
        assertEquals(5, assertNotNull(result.faceCalled(front)).edges.size)
    }

    @Test
    fun aStepContinuesThePlaneOnBothSidesOfARecess() {
        val solid = Solids.extrude(Profile.rectangle(10.0, 8.0), Frame.WORLD, 6.0, "part").orThrow()
        val top = FaceName("part.top")
        val ends = Blends.edgesBetween(solid, top, FaceName("part.side1"))
        val rounded = Blends.fillet(solid, ends, 1.0, "end").orThrow()
        val profile = Profile.polygon(listOf(Vec2(-1.0, 6.0), Vec2(-1.0, 0.0), Vec2(2.0, 0.0), Vec2(0.0, 6.0)))
        val frame = Frame(Vec3.Y * 6.0, Vec3.X, Vec3.Z)
        val tool = Solids.extrude(profile, frame, 4.0, "tool").orThrow()
        val part = Booleans.subtract(rounded, tool).orThrow()
        val distance = 0.5
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { index ->
                val at = Frame(Vec3.Z * (10.0 * index), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", at).orThrow().faces
            }
            val body = Body(part.faces + boxes)
            val before = checkedProperties(body).volume
            val start = CheckWork.faces
            val moved = Shells.stepFace(body, top, distance).orThrow()
            val checked = CheckWork.faces - start
            assertTrue(checked > 0)
            assertNear(before + 9.0 * 8.0 * distance, checkedProperties(moved).volume, 1e-6, "volume")
            assertEquals(body.faces.size, moved.faces.size)
            assertEquals(4, assertNotNull(moved.faceCalled(top)).edges.size)
            checked
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun steppingChecksOnlyTheChangedBoundary() {
        val original = block(0.0)
        val face = assertNotNull(original.faceCalled(front))
        val displacement = Vec3.Y * -0.5
        val expected = assertNotNull(SteppedPlane(original, face, Tolerance.DEFAULT).moved(displacement))
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { index ->
                val frame = Frame(Vec3.Z * (10.0 * index), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", frame).orThrow().faces
            }
            val body = Body(original.faces + boxes)
            assertTrue(BodyCheck.findings(body).isEmpty())
            val before = CheckWork.faces
            val result = assertNotNull(SteppedPlane(body, face, Tolerance.DEFAULT).moved(displacement))
            val checked = CheckWork.faces - before
            assertTrue(checked > 0)
            assertEquals(expected.faces.size + boxes.size, result.faces.size)
            assertEquals(expected.faceCalled(front)?.bounds, result.faceCalled(front)?.bounds)
            assertEquals(boxes.last(), result.faceCalled(boxes.last().name))
            checked
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun eachEndSlidesAlongItsOwnWall() {
        val original = block(0.0)
        val moved = SlidingContacts(original, assertNotNull(original.faceCalled(front)), Tolerance.DEFAULT)
        for (y in listOf(-0.5, 0.5)) {
            val actual = assertNotNull(moved.moved(Vec3.Y * y) { true })
            val expected = block(y)
            assertNear(checkedProperties(expected).volume, checkedProperties(actual).volume, 1e-6, "volume")
            assertEquals(expected.faces.size, actual.faces.size)
            val centres = { body: Body -> body.faces.mapNotNull { (it.surface as? Cylinder)?.frame?.origin }.sortedBy { it.x } }
            assertEquals(2, centres(actual).size)
            centres(expected).zip(centres(actual)).forEach { (want, got) ->
                assertNear(want.x, got.x, 1e-6, "centre x")
                assertNear(want.y, got.y, 1e-6, "centre y")
            }
        }
    }
}
