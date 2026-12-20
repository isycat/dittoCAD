package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.NormalSteps
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.raisedSector
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NormalStepsTest {
    private val tolerance = Tolerance.DEFAULT

    private fun turned(vararg sides: Segment): Body {
        val start = Vec2(0.0, 0.0)
        val profile = Profile(ProfileLoop.Path(start, sides.toList() + Segment.LineTo(start)))
        return Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(start, Vec2(0.0, 1.0)), 2 * PI, "turned")
            .orThrow()
    }

    @Test
    fun aHalfRoundStepsOffBothParallelFlats() {
        val body = turned(
            Segment.LineTo(Vec2(4.0, 0.0)),
            Segment.ArcTo(Vec2(4.0, 2.0), Vec2(4.0, 1.0), true),
            Segment.LineTo(Vec2(0.0, 2.0)),
        )
        val picked = body.faces.single { it.surface is Torus }
        for (distance in listOf(0.5, -0.5)) {
            val result = Shells.moveFace(body, picked.name, distance).orThrow()
            val r = 1.0 + distance
            val change = 4 * PI * (PI * (r * r - 1.0) + (r * r * r - 1.0) / 3)
            assertNear(change, checkedProperties(result).volume - body.properties.volume)
            assertEquals(body.faces.size + 2, result.faces.size)
            assertEquals(2, result.faces.count { it.surface is Cylinder })
        }
    }

    @Test
    fun aTaperBetweenTwoBallsStepsAlongTheirRadii() {
        val body = turned(
            Segment.ArcTo(Vec2(3.2, 1.6), Vec2(0.0, 4.0), true),
            Segment.LineTo(Vec2(5.6, 4.8)),
            Segment.ArcTo(Vec2(0.0, 16.0), Vec2(0.0, 9.0), true),
        )
        val picked = body.faces.single { it.surface is Cone }
        for (distance in listOf(0.5, -0.5)) {
            val result = Shells.moveFace(body, picked.name, distance).orThrow()
            val meanRadius = (3.2 + 5.6 + 0.8 * distance) / 2
            assertNear(2 * PI * 4 * meanRadius * distance, checkedProperties(result).volume - body.properties.volume)
            assertEquals(3, result.faces.count { it.surface is Cone })
            body.faces.filter { it.surface is Sphere }.forEach { assertSame(it, result.faceCalled(it.name)) }
        }
    }

    @Test
    fun aBandBetweenTwoRoundsLeavesFlatRings() {
        val blank = cylinder(5.0, 8.0)
        val body = Blends.fillet(blank, blank.edges, 1.0, "round").orThrow()
        val picked = body.faces.single { it.surface is Cylinder }
        for (distance in listOf(0.5, -0.5)) {
            val result = assertNotNull(NormalSteps(body, picked, tolerance).moved(distance))
            val r = 5.0 + distance
            assertNear(6 * PI * (r * r - 25.0), checkedProperties(result).volume - body.properties.volume)
            assertEquals(body.faces.size + 2, result.faces.size)
        }
    }

    private fun corner(): Body {
        val block = box(10.0, 10.0, 10.0)
        val sides = block.edges.filter { it.startVertex.position == Vec3.ZERO || it.endVertex.position == Vec3.ZERO }
        return Blends.fillet(block, sides, 1.0, "round").orThrow()
    }

    @Test
    fun aSphericalCornerCanRiseBeyondItsOwnRadius() {
        val body = corner()
        val picked = body.faces.single { it.surface is Sphere }
        val distance = 1.5
        val radius = 1.0 + distance
        val swept = PI * (radius * radius * radius - 1.0) / 6
        val raised = assertNotNull(body.raisedSector(picked.name, distance, tolerance))
        assertNear(swept, checkedProperties(raised).volume - body.properties.volume)
        assertNull(body.raisedSector(picked.name, -distance, tolerance))
        picked.edges.forEach { edge ->
            val wall = body.facesOn(edge).single { it !== picked }
            assertSame(wall, raised.faceCalled(wall.name))
        }
    }

    @Test
    fun aCornerStepsAlongThreeGreatCirclesAndKeepsTheOldEdges() {
        val body = corner()
        val picked = body.faces.single { it.surface is Sphere }
        for (distance in listOf(0.5, -0.5)) {
            val result = assertNotNull(NormalSteps(body, picked, tolerance).moved(distance))
            val radius = 1.0 + distance
            val change = PI * (radius * radius * radius - 1.0) / 6
            assertNear(change, checkedProperties(result).volume - body.properties.volume)
            assertEquals(body.faces.size + 3, result.faces.size)
            val cap = assertNotNull(result.faceCalled(picked.name))
            assertEquals(picked.origins, cap.origins)
            assertNear(radius, (cap.surface as Sphere).radius)
            for (edge in picked.edges) {
                val wall = body.facesOn(edge).single { it !== picked }
                assertSame(wall, result.faceCalled(wall.name))
                assertEquals(2, result.facesOn(edge).size)
            }
        }
        assertNull(NormalSteps(body, picked, tolerance).moved(-1.0))
    }

    @Test
    fun twoArcsOnOneRimMakeOneWallAndKeepBothEdges() {
        val blank = cylinder(5.0, 8.0)
        val edge = blank.edges.maxBy { it.midpoint.z }
        val round = Blends.fillet(blank, listOf(edge), 1.0, "round").orThrow()
        val rim = round.faces.single { it.surface is Torus }.edges.maxBy { it.midpoint.z }
        val body = round.splitAt(rim, listOf(0.5))
        val picked = body.faces.single { it.surface is Torus }
        assertEquals(3, picked.edges.size)
        val result = assertNotNull(NormalSteps(body, picked, tolerance).moved(0.5))
        val r = 1.5
        val change = 2 * PI * (PI * (r * r - 1.0) + (r * r * r - 1.0) / 3)
        assertNear(change, checkedProperties(result).volume - body.properties.volume)
        assertEquals(body.faces.size + 2, result.faces.size)
        assertTrue(picked.edges.all { result.facesOn(it).size == 2 })
    }

    @Test
    fun aQuarterRoundOnARimSweepsAnAnnulusAndACylinder() {
        val blank = cylinder(5.0, 8.0)
        val edge = blank.edges.maxBy { it.midpoint.z }
        val body = Blends.fillet(blank, listOf(edge), 1.0, "round").orThrow()
        val picked = body.faces.single { it.surface is Torus }
        for (distance in listOf(0.5, -0.5)) {
            val result = assertNotNull(NormalSteps(body, picked, tolerance).moved(distance))
            val r = 1.0 + distance
            val change = 2 * PI * (PI * (r * r - 1.0) + (r * r * r - 1.0) / 3)
            assertNear(change, checkedProperties(result).volume - body.properties.volume)
            assertEquals(body.faces.size + 2, result.faces.size)
            assertNear(r, (assertNotNull(result.faceCalled(picked.name)).surface as Torus).minor)
        }
        assertNull(NormalSteps(body, picked, tolerance).moved(3.0))
    }

    @Test
    fun theThreeArcsReadOnlyTheirNeighbours() {
        val block = corner()
        val picked = block.faces.single { it.surface is Sphere }
        val single = assertNotNull(NormalSteps(block, picked, tolerance).moved(0.5))
        val expected = assertNotNull(single.faceCalled(picked.name))
        for (count in listOf(10, 1000)) {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(block.faces + far)
            var seen = 0
            val change = NormalSteps(model, picked, tolerance) {
                seen++
                model.facesOn(it)
            }
            val moved = assertNotNull(change.moved(0.5))
            assertEquals(3, seen)
            assertSame(far.last(), moved.faceCalled(far.last().name))
            val cap = assertNotNull(moved.faceCalled(picked.name))
            assertEquals(expected.surface, cap.surface)
            assertEquals(expected.edges.map { it.midpoint }, cap.edges.map { it.midpoint })
            assertTrue(picked.edges.all { moved.facesOn(it).size == 2 })
        }
    }
}
