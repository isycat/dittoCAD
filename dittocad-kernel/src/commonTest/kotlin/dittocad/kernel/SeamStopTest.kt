package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SeamStopTest {
    private fun roundSlot(): Body {
        val blank = box(20.0, 10.4, 5.0, at = Vec3(-10.0, -10.0, 0.0))
        val tool = Booleans.union(
            box(4.0, 12.0, 7.0, at = Vec3(-2.0, 0.0, -1.0), name = "shaft"),
            cylinder(2.0, 7.0, Frame.WORLD.copy(origin = -Vec3.Z), "end"),
        ).orThrow()
        return Booleans.subtract(blank, tool).orThrow()
    }

    @Test
    fun aRoundStopsSquareAtTheStraightWallsOfTheSlot() {
        val body = roundSlot()
        val rim = body.edges.filter { it.curve is Circle }.maxBy { it.midpoint.z }
        val radius = 0.5
        val made = Blends.fillet(body, listOf(rim), radius, "round").orThrow()
        val section = radius * radius * (1 - PI / 4)
        val centroid = radius * (10 - 3 * PI) / (12 - 3 * PI)
        val swept = (rim.curve as Circle).radius + centroid
        assertNear(section * swept * PI, checkedProperties(body).volume - checkedProperties(made).volume)
        val stops = made.faces.filter { it.name.value.startsWith("round[") && it.surface is Plane }
        assertEquals(2, stops.size)
        stops.forEach { stop -> assertNear(0.0, (stop.surface as Plane).signedDistance(Vec3.ZERO)) }
    }

    private fun steppedPost(): Body {
        val outline = listOf(Vec2(-8.0, 0.0), Vec2(8.0, 0.0), Vec2(8.0, 2.0), Vec2(2.0, 5.0), Vec2(2.0, 9.0), Vec2(-8.0, 9.0))
        val block = Solids.extrude(Profile.polygon(outline), Frame(Vec3(-8.0, 0.0, 0.0), Vec3.Y, Vec3.Z), 16.0, "block").orThrow()
        val step = block.edges.single { it.midpoint.distanceTo(Vec3(0.0, 2.0, 5.0)) < 1e-9 }
        val tool = Blends.fillet(block, listOf(step), 1.0, "step").orThrow()
        val post = cylinder(5.0, 11.0, Frame(-Vec3.Z, Vec3.X, Vec3.Y))
        return Booleans.intersect(post, tool).orThrow()
    }

    @Test
    fun anObliqueRimFilletStopsAtBothEndsOfTheTangentJoin() {
        val body = steppedPost()
        val rim = body.edges.single { it.curve is Ellipse }
        val seam = body.edges.single { it.curve is Line && it.midpoint.y > 2.0 }
        val made = Blends.fillet(body, listOf(rim), 0.5, "round").orThrow()
        assertTrue(checkedProperties(made).volume < body.properties.volume)
        val caps = made.faces.filter { it.name.value.startsWith("round[") && it.surface is Plane }
        assertEquals(2, caps.size)
        for (cap in caps) {
            assertNear(0.0, (cap.surface as Plane).signedDistance(seam.midpoint))
            assertEquals(3, cap.edges.size)
        }
    }

    @Test
    fun theEndReadsOnlyTheTurnsAtTheTwoCorners() {
        val body = steppedPost()
        val rim = body.edges.single { it.curve is Ellipse }
        val work = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(body.faces + far)
            val before = BlendWork.turns
            Blends.fillet(model, listOf(rim), 0.5, "round").orThrow()
            BlendWork.turns - before
        }
        assertTrue(work.first() > 0)
        assertEquals(work.first(), work.last())
    }
}
