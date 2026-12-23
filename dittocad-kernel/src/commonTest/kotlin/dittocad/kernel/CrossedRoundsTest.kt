package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A square post on a roof, its upright edge standing on the roof's ridge, both rounded, and an inside round running
 * along the post's foot round both. At one size of the ridge's round the inside round's ball leaves the post's wall and
 * the roof at once and rolls on both rounds in one face; at any other a face more stands at either end of that one.
 */
class CrossedRoundsTest {
    private fun roof(along: Vec3, name: String): Body {
        val fall = SIDE * SLOPE
        val outline = Profile.polygon(listOf(Vec2(-SIDE, -SIDE), Vec2(SIDE, -SIDE), Vec2(SIDE, -fall), Vec2(-SIDE, fall)))
        return Solids.extrude(outline, Frame((along cross Vec3.Z) * -SIDE, along, Vec3.Z), 2 * SIDE, name).orThrow()
    }

    private fun part(upright: Double, ridge: Double): Body {
        val sharp = Booleans.intersect(roof(Vec3.X, "a"), roof(Vec3.Y, "b")).orThrow()
        val top = sharp.edges.filter { edge -> edge.midpoint.let { abs(it.x - it.y) < NEAR && abs(it.z + SLOPE * it.x) < NEAR } }
        val rounded = Blends.fillet(sharp, top, ridge, "ridge").orThrow()
        val post = box(SIDE, SIDE, 2 * SIDE, Vec3(-SIDE, -SIDE, -SIDE / 2), "post")
        val corner = post.edges.filter { edge -> edge.midpoint.let { abs(it.x) < NEAR && abs(it.y) < NEAR } }
        val both = Booleans.union(rounded, Blends.fillet(post, corner, upright, "upright").orThrow()).orThrow()
        val foot = both.edges.filter { edge -> edge.midpoint.let { abs(it.x) < NEAR && abs(it.z) < NEAR && it.y < -upright } }
        return Blends.fillet(both, foot, INSIDE, "inside", chain = true).orThrow()
    }

    /** The ridge's radius at which the ball leaves the roof for it just where it leaves the post's wall for the upright round of [upright]. */
    private fun ridgeLeftWith(upright: Double): Double {
        val lean = sqrt(1.0 + SLOPE * SLOPE)
        val across = INSIDE * (1.0 - SLOPE / lean)
        val foot = Vec3(across, -upright, -SLOPE * across)
        val ridge = Vec3(1.0, 1.0, -SLOPE).normalized()
        val apart = 1.0 / (lean * lean)
        return (foot - ridge * (foot dot ridge)).length / sqrt((1.0 - apart) / (1.0 + apart))
    }

    private fun faces(body: Body, round: String): List<Face> = body.faces.filter { it.name.value.startsWith(round) }

    /** The part whose ball leaves both walls at once at [upright], its [round] then resized to [radius]. */
    private fun resized(upright: Double, round: String, radius: Double): Body {
        val body = part(upright, ridgeLeftWith(upright))
        assertEquals(CHAIN, faces(body, "inside").size, "the ball leaves both walls at once")
        val inPlace = RoundWork.inPlace
        val resized = Rounds.resize(body, faces(body, round).mapTo(LinkedHashSet()) { it.name }, radius, alone = true).orThrow()
        assertEquals(1L, RoundWork.inPlace - inPlace, "resized in place")
        assertEquals(CHAIN + 2, faces(resized, "inside").size, "a face more at either end")
        return resized
    }

    @Test
    fun aSmallerUprightRoundLeavesThePartAsBuiltWithIt() {
        val fresh = part(SMALLER, ridgeLeftWith(UPRIGHT))
        assertNear(checkedProperties(fresh).volume, checkedProperties(resized(UPRIGHT, "upright", SMALLER)).volume)
    }

    @Test
    fun aLargerUprightRoundAndASmallerRidgeRoundComeToOnePart() {
        val larger = resized(SMALLER, "upright", UPRIGHT)
        val smaller = resized(UPRIGHT, "ridge", ridgeLeftWith(SMALLER))
        assertNear(checkedProperties(larger).volume, checkedProperties(smaller).volume)
    }

    private companion object {
        const val SIDE = 20.0
        const val SLOPE = 0.5
        const val INSIDE = 1.0
        const val UPRIGHT = 2.0
        const val SMALLER = 1.8

        /** The inside round along the post's foot, on the other side of its corner, and across the two rounds. */
        const val CHAIN = 3
        const val NEAR = 1e-9
    }
}
