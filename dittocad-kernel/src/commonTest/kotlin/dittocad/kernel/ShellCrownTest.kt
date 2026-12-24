package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.CylinderStops
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.FaceSlabs
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.boundsHollow
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShellCrownTest {
    private val fit = Tolerance.DEFAULT
    private val ledge = 4.0
    private val rise = 1.0
    private val wall = 0.5
    private val length = 6.0

    private fun stock(): Body {
        val start = Vec2(-7.0, -ledge)
        val sides = listOf(
            Segment.LineTo(Vec2(7.0, -ledge)),
            Segment.LineTo(Vec2(7.0, ledge)),
            Segment.LineTo(Vec2(3.0, ledge)),
            Segment.ArcTo(Vec2(-3.0, ledge), Vec2(0.0, 0.0), true),
            Segment.LineTo(Vec2(-7.0, ledge)),
            Segment.LineTo(start),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(start, sides)), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), length, "cap").orThrow()
    }

    @Test
    fun theCavityRisesUnderTheArchThoughAllVerticesLieBelowItsCrown() {
        val body = stock()
        assertTrue(body.vertices.all { it.position.y <= ledge + fit.linear })
        val made = assertNotNull(DeMorganShell.hollow(body, wall, emptySet(), "shell", fit))
        checkedProperties(made)
        val crown = Vec3(0.0, ledge + rise, length / 2)
        assertEquals(Containment.OUTSIDE, made.locate(crown - Vec3.Y * (wall + wall / 2), fit))
        assertEquals(Containment.INSIDE, made.locate(crown - Vec3.Y * (wall / 2), fit))
    }

    @Test
    fun aTiltedCylinderKeepsTheFlatWallOnBothSides() {
        val base = box(14.0, 14.0, 10.0, Vec3(-7.0, -7.0, -10.0))
        val axis = Vec3(24.0, 0.0, 7.0).normalized()
        val frame = Frame(Vec3(0.0, 0.0, -1.5) - axis * 2.0, Vec3.Y cross axis, Vec3.Y)
        val part = Booleans.union(base, cylinder(3.0, 4.0, frame)).orThrow()
        val curve = part.faces.single { it.surface is Cylinder }
        val floor = part.faces.first { it.bounds.minZ >= -fit.linear && it.bounds.maxZ <= fit.linear }
        assertNull(CylinderStops(setOf(floor.name), fit, part::facesOn).shoulder(curve, wall))
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2), "other$it").faces }
            val group = Body(part.faces + others)
            var seen = 0
            val stops = CylinderStops(emptySet(), fit) { edge ->
                seen++
                group.facesOn(edge)
            }
            val foot = assertNotNull(stops.shoulder(curve, wall))
            assertEquals(floor, foot)
            val cut = assertNotNull(DeMorganShell.shoulderWall(curve, foot, wall, fit))
            checkedProperties(cut)
            val at = frame.origin + axis * 3.25 - frame.x * 0.75
            for (p in listOf(at + frame.y * 2.6, at - frame.y * 2.6)) {
                assertEquals(Containment.INSIDE, cut.locate(p, fit))
                val below = p + frame.x * 0.25
                assertTrue(p.z > -wall && below.z < -wall)
                assertEquals(Containment.OUTSIDE, cut.locate(below, fit))
            }
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun theTwoPlanesAtTheEndOfAnArchMeetAtTheirOffsetCorner() {
        val base = box(14.0, 14.0, 10.0, Vec3(-7.0, -7.0, -10.0), "base")
        val step = box(6.0, 14.0, 5.0, Vec3(-7.0, -7.0, 0.0), "step")
        val axis = Vec3(24.0, 0.0, 7.0).normalized()
        val frame = Frame(Vec3(0.0, 0.0, -1.5) - axis * 2.0, Vec3.Y cross axis, Vec3.Y)
        val ledges = Booleans.union(base, step).orThrow()
        val part = Booleans.union(ledges, cylinder(3.0, 4.0, frame)).orThrow()
        val curve = part.faces.single { it.surface is Cylinder }
        val slabs = FaceSlabs(wall, fit)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2), "other$it").faces }
            val group = Body(part.faces + others)
            var seen = 0
            val corners = slabs.stepEdges(curve) { vertex ->
                seen++
                group.edgesEnding(vertex)
            }
            assertEquals(2, corners.size)
            for (edge in corners) {
                val uses = group.usesOf.getValue(edge)
                val fill = assertNotNull(slabs.stepJoin(edge, uses, emptySet()))
                checkedProperties(fill)
                val point = edge.midpoint - (Vec3.X + Vec3.Z) * (wall / 2)
                assertEquals(Containment.INSIDE, fill.locate(point, fit))
                assertNull(slabs.stepJoin(edge, uses, setOf(uses.first().first.name)))
            }
            seen
        }
        assertEquals(listOf(2, 2), counts)
    }

    @Test
    fun aLooseTrimDoesNotLiftTheCylinderPastItsTangentPlane() {
        val rim = cylinder(ledge, length).faces.single { it.surface is Cylinder }
        val plane = box(ledge, ledge, length).faces.single { it.bounds.minX == ledge }
        val shift = fit.linear * 2
        fun wallAt(x: Double): Face {
            val surface = Cylinder(Frame(Vec3.X * x, Vec3.X, Vec3.Y), ledge - shift)
            return Face(surface, rim.forward, rim.loops, rim.name)
        }
        val tangent = wallAt(shift)
        assertTrue(tangent.reach > fit.linear)
        val high = Body(listOf(wallAt(shift * 2)))
        assertFalse(plane.boundsHollow(high.faceTree, fit, high.faces::get))
        for (count in listOf(10, 1_000)) {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (-2.0 * it), "other$it").faces }
            val group = Body(others + tangent)
            var seen = 0
            assertTrue(plane.boundsHollow(group.faceTree, fit) { group.faces[it].also { seen++ } })
            assertEquals(1, seen)
        }
    }

    @Test
    fun thePlaneChecksOnlyFacesWhoseBoxesReachPastIt() {
        val body = stock()
        val flat = body.faces.first { it.bounds.minY >= ledge - fit.linear && it.bounds.maxY <= ledge + fit.linear }
        fun visits(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2), "other$it").faces }
            val group = Body(body.faces + others)
            var seen = 0
            assertFalse(flat.boundsHollow(group.faceTree, fit) { group.faces[it].also { seen++ } })
            return seen
        }
        assertEquals(1, visits(10))
        assertEquals(1, visits(1000))
    }
}
