package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.blend.RunEnds
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.TipEnd
import dittocad.kernel.blend.runEnds
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.creasesSince
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A ledge along a wall, a slot milled through it beside the wall: the slot's round end runs into the wall, touching it, and leaves
 * of the ledge a tip that narrows to nothing. A fillet of the wall's foot is wider than the tip there: its ball turns on the
 * slot's edge, and the fillet narrows to nothing with it.
 */
class FilletToATipTest {
    private fun box(size: Vec3, at: Vec3, name: String) = Solids.box(size, name, Frame(at, Vec3.X, Vec3.Y)).orThrow()

    private fun slottedLedge(): Body {
        val block = box(Vec3(LONG * 2, WIDE + DEEP, DEEP * 2), Vec3(-LONG, -DEEP, 0.0), "block")
        val ledge = Booleans.subtract(block, box(Vec3(LONG * 4, WIDE * 2, DEEP * 2), Vec3(-LONG * 2, 0.0, DEEP), "above")).orThrow()
        val end = Solids.cylinder(ROUND, DEEP * 3, "end", Frame(Vec3(0.0, ROUND, -DEEP), Vec3.X, Vec3.Y)).orThrow()
        val slot = box(Vec3(LONG * 2, ROUND * 2, DEEP * 3), Vec3(-LONG * 2, 0.0, -DEEP), "slot")
        return Booleans.subtract(Booleans.subtract(ledge, slot).orThrow(), end).orThrow()
    }

    private fun Body.foot(): Edge = edges.single { edge ->
        listOf(edge.startVertex, edge.endVertex).all { abs(it.position.y) <= 1e-9 && abs(it.position.z - DEEP) <= 1e-9 }
    }

    @Test
    fun theFilletNarrowsToNothingWithTheTip() {
        val body = slottedLedge()
        val made = checkNotNull(TipEnd(body, listOf(body.foot()), RADIUS, "fillet", Tolerance.DEFAULT).made())
        assertEquals(body.faces.size + 2, made.faces.size, "the ball between the two faces, and over the slot's edge")
        assertEquals(ADDED, checkedProperties(made).volume - checkedProperties(body).volume, ADDED / 1000)
    }

    /** A run ended flat at both its ends, before the leaning end walls of a pocket, is carried on to them. */
    @Test
    fun theRunGoesOnToTheWallsPastItsEnds() {
        val block = box(Vec3(LONG * 4, WIDE + DEEP, DEEP * 2), Vec3(-LONG, -DEEP, -DEEP), "block")
        val outline = listOf(Vec2(0.0, 0.0), Vec2(LONG, 0.0), Vec2(LONG + DEEP * 2, DEEP * 2), Vec2(-DEEP * 2, DEEP * 2))
        val pocket = Solids.extrude(Profile.polygon(outline), Frame(Vec3(0.0, DEEP, 0.0), Vec3.X, Vec3.Z), DEEP, "pocket").orThrow()
        val body = Booleans.subtract(block, pocket).orThrow()
        val foot = body.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { abs(it.position.y) <= 1e-9 && abs(it.position.z) <= 1e-9 }
        }
        val flat = checkNotNull(
            CarriedCut.of(body, listOf(foot), Section.Round(RADIUS), "fillet", Tolerance.DEFAULT, steps = setOf(foot.startVertex)),
        )
        val made = RunEnds(body, listOf(foot).runEnds(), RADIUS, "fillet", Tolerance.DEFAULT).goneOn(flat)
        assertEquals(body.faces.size + 1, made.faces.size, "the round alone")
        val added = RADIUS * RADIUS * (1 - PI / 4) * LONG + 2 * RADIUS * RADIUS * RADIUS * (5.0 / 6 - PI / 4)
        assertNear(added, checkedProperties(made).volume - checkedProperties(body).volume)
    }

    /**
     * A block's front runs on smoothly into its rounded corner, and a cut that slopes down across that corner ends the block's top edge
     * before it. The fillet's ball goes on past the edge's end below the cut, over the rounding, until it leaves the block.
     */
    private fun cutBeforeTheRound(): Body {
        val block = box(Vec3(LONG + 1.0, WIDE, DEEP), Vec3(-LONG, 0.0, -DEEP), "block")
        val upright = block.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { abs(it.position.x - 1.0) <= 1e-9 && abs(it.position.y) <= 1e-9 }
        }
        val rounded = Blends.fillet(block, listOf(upright), 1.0, "corner").orThrow()
        val down = Vec3(1.0, 0.0, -SLOPE).normalized()
        val above = Frame(Vec3(-BEFORE, -DEEP, 0.0) - down * DEEP, down, Vec3.Y)
        return Booleans.subtract(rounded, Solids.box(Vec3(WIDE, WIDE * 2, WIDE), "above", above).orThrow()).orThrow()
    }

    private fun Body.rim(): Edge = edges.single { edge ->
        listOf(edge.startVertex, edge.endVertex).all { abs(it.position.y) <= 1e-9 && abs(it.position.z) <= 1e-9 }
    }

    @Test
    fun theRunGoesOnOverARoundPastItsEnd() {
        val body = cutBeforeTheRound()
        val rim = body.rim()
        val end = listOf(rim.startVertex, rim.endVertex).maxBy { it.position.x }
        val flat = checkNotNull(CarriedCut.of(body, listOf(rim), Section.Round(RADIUS), "fillet", Tolerance.DEFAULT, steps = setOf(end)))
        val made = RunEnds(body, listOf(rim).runEnds(), RADIUS, "fillet", Tolerance.DEFAULT).goneOn(flat)
        assertEquals(body.faces.size + 2, made.faces.size, "the round along the front, and that over the corner")
        assertEquals(TAKEN, checkedProperties(body).volume - checkedProperties(made).volume, TAKEN / 100_000)
    }

    /** The fillet asked for by its edge alone is that one, and not the one carried straight on, which leaves the rounding at a slight angle. */
    @Test
    fun aFilletGoesOnOverARoundPastItsEnd() {
        val body = cutBeforeTheRound()
        val made = Blends.filletMade(body, listOf(body.rim()), RADIUS, "fillet").orThrow()
        assertEquals(TAKEN, checkedProperties(body).volume - checkedProperties(made).volume, TAKEN / 100_000)
        assertEquals(emptyList(), made.creasesSince(body).map { it.midpoint })
    }

    private companion object {
        const val LONG = 6.0
        const val WIDE = 20.0
        const val DEEP = 5.0
        const val ROUND = 6.25
        const val RADIUS = 0.5

        /** How far before the rounded corner the sloping cut ends the top edge, and how steeply it slopes. */
        const val BEFORE = 0.4
        const val SLOPE = 0.6

        /** What lies under every ball that touches the wall and the ledge or its edge, summed up apart from the kernel. */
        const val ADDED = 0.237512

        /** What of the block under its cut lies outside every ball that touches its top and its front or rounded corner, summed up likewise. */
        const val TAKEN = 0.310433
    }
}
