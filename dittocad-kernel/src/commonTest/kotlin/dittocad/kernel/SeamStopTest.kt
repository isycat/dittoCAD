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
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.sqrt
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

    /**
     * The round's ball rolls on past both ends of the slot's round end over its flat walls, which cut its face down until
     * it runs out through the block's end 0.4 along them: no flat face stops it. What it takes is its section turned half
     * round the round end's axis, and past that, a ring at a time, what lies beyond the walls and within the block.
     */
    @Test
    fun aRoundRollsOnOverTheStraightWallsOfTheSlot() {
        val body = roundSlot()
        val rim = body.edges.filter { it.curve is Circle }.maxBy { it.midpoint.z }
        val radius = 0.5
        val made = Blends.fillet(body, listOf(rim), radius, "round").orThrow()
        val section = radius * radius * (1 - PI / 4)
        val centroid = radius * (10 - 3 * PI) / (12 - 3 * PI)
        val swept = (rim.curve as Circle).radius + centroid
        val rings = 4000
        val past = (0 until rings).sumOf { i ->
            val out = radius * (i + 0.5) / rings
            val at = 2.0 + out
            val turned = minOf(acos(2.0 / at), asin(0.4 / at))
            2 * turned * at * (radius - sqrt(radius * radius - (radius - out) * (radius - out))) * radius / rings
        }
        assertNear(section * swept * PI + past, checkedProperties(body).volume - checkedProperties(made).volume, 1e-5)
        assertEquals(1, made.faces.count { it.name.value.startsWith("round[") })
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
