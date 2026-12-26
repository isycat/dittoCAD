package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Blends as large as the faces beside their edges, and larger (owner, 2026-11-16). A blend keeps its surface and ends
 * on the face it grows past: its section is the corner's, cut off at the height [h] of the one face and the depth of
 * the other, so every volume here is a closed form.
 */
class BlendPastEdgeTest {
    private fun edgeAt(body: Body, at: Vec3): List<Edge> = listOf(body.edges.minBy { it.midpoint.distanceTo(at) })

    private fun rimAt(body: Body, z: Double): List<Edge> = body.edges.filter { it.isClosed && abs(it.midpoint.z - z) < 1e-6 }

    private fun filleted(body: Body, edges: List<Edge>, size: Double) =
        checkedProperties(Blends.fillet(body, edges, size, "f").orThrow()).volume

    private fun chamfered(body: Body, edges: List<Edge>, size: Double) =
        checkedProperties(Blends.chamfer(body, edges, size, "c").orThrow()).volume

    /**
     * A fillet's section past its faces, weighed: between the ball's circle of radius [r] and the corner it sits in, no
     * higher than [h] and from [from] along the other face, measured from under the ball's centre. Each strip at u weighs
     * [centre] + [outward] × u: 1 for the section's area, its distance from an axis for 2π of what it turns into.
     */
    private fun round(r: Double, h: Double, from: Double = 0.0, centre: Double = 1.0, outward: Double = 0.0): Double {
        val full = if (r > h) sqrt(r * r - (r - h) * (r - h)) else r
        val below = { u: Double ->
            val rest = r * r - u * u
            r * (centre * u + outward * u * u / 2) - centre * (u * sqrt(rest) + r * r * asin(u / r)) / 2 + outward * rest.pow(1.5) / 3
        }
        return below(full) - below(from) + h * (centre * (r - full) + outward * (r * r - full * full) / 2)
    }

    /** A chamfer's section past its faces, weighed as [round] is: its triangle, measured from the far end of its cut. */
    private fun flat(c: Double, h: Double, from: Double = 0.0, far: Double = 1.0, outward: Double = 0.0): Double {
        val full = min(c, h)
        val below = { u: Double -> far * u * u / 2 + outward * u * u * u / 3 }
        return below(full) - below(min(from, full)) + h * (far * (c - max(full, from)) + outward * (c * c - max(full, from).pow(2)) / 2)
    }

    /** A plate 5 thick and 10 wide: at 5 the blend takes the whole side, at 6 it cuts into the bottom, at 12 it takes the top too. */
    @Test
    fun aBlendOnAnOutsideEdgeRunsOnPastTheFacesBesideIt() {
        val plate = box(20.0, 10.0, 5.0)
        val edge = edgeAt(plate, Vec3(10.0, 0.0, 5.0))
        listOf(4.0, 5.0, 6.0, 12.0).forEach { size ->
            val past = max(0.0, size - 10.0)
            assertNear(1000.0 - 20.0 * round(size, 5.0, past), filleted(plate, edge, size), what = "a fillet of $size:")
            assertNear(1000.0 - 20.0 * flat(size, 5.0, past), chamfered(plate, edge, size), what = "a chamfer of $size:")
        }
        assertEquals(5, Blends.fillet(plate, edge, 12.0, "f").orThrow().faces.size, "the side and the top are gone")
    }

    /** Two fillets that meet in the middle of the face between them leave none of it: a full round. */
    @Test
    fun filletsThatMeetAcrossAFaceRoundItWhole() {
        val plate = box(20.0, 10.0, 5.0)
        val long = edgeAt(plate, Vec3(10.0, 0.0, 5.0)) + edgeAt(plate, Vec3(10.0, 10.0, 5.0))
        val round = Blends.fillet(plate, long, 5.0, "f").orThrow()
        assertNear(20.0 * 25.0 * PI / 2, checkedProperties(round).volume)
        assertEquals(4, round.faces.size, "the bottom, the two ends and one half cylinder")
        assertNear(500.0, chamfered(plate, long, 5.0))
        val uprights = listOf(0.0, 20.0).flatMap { x -> listOf(0.0, 10.0).flatMap { y -> edgeAt(plate, Vec3(x, y, 2.5)) } }
        val ends = Blends.fillet(plate, uprights, 5.0, "f").orThrow()
        assertNear(5.0 * (200.0 - (4.0 - PI) * 25.0), checkedProperties(ends).volume)
        assertEquals(6, ends.faces.size, "each end is one half cylinder")
    }

    /**
     * Two fillets of 30 that meet at a corner of a plate 20 thick both take their sides and cut the bottom, and cross in
     * one crease from the corner: each section along its edge, less what the two share, a square at every depth.
     */
    @Test
    fun filletsMeetingAtACornerRunOnPastTheirSidesTogether() {
        val plate = box(70.0, 40.0, 20.0)
        val edges = edgeAt(plate, Vec3(35.0, 0.0, 20.0)) + edgeAt(plate, Vec3(0.0, 20.0, 20.0))
        val (r, h) = 30.0 to 20.0
        val under = { u: Double -> (u * sqrt(r * r - u * u) + r * r * asin(u / r)) / 2 }
        val shared = r * r * h - 2 * r * (under(r) - under(r - h)) + r * h * h - h * h * h / 3
        assertNear(56000.0 - round(r, h) * 110.0 + shared, filleted(plate, edges, r))
    }

    /**
     * A step whose riser is 4 high over a tread 6 deep. In the inside corner a fillet larger than the riser rolls on the
     * tread and over the riser's top edge (report 162), and one that reaches past the tread's front too rolls over both
     * edges; no horn stands above the step. A chamfer past the riser's top ends on the top face, level with it, and past
     * the tread's front on the front.
     */
    @Test
    fun aBlendInAnInsideCornerEndsOnTheFacesItGrowsPast() {
        val step = step()
        val edge = edgeAt(step, Vec3(10.0, 4.0, 6.0))
        listOf(3.0, 4.0, 5.0, 6.0, 7.0).forEach { size ->
            val past = max(0.0, size - 6.0)
            assertNear(STEP + 20.0 * rolled(size, 4.0, 6.0), filleted(step, edge, size), what = "a fillet of $size:")
            assertNear(STEP + 20.0 * flat(size, 4.0, past), chamfered(step, edge, size), what = "a chamfer of $size:")
        }
    }

    /** On the step's outside corner, 4 from its back, a blend past the riser's foot stops at the tread: it cuts no slit below it. */
    @Test
    fun aBlendOnAnOutsideCornerStopsAtTheFaceBeyondAnInsideCorner() {
        val step = step()
        val edge = edgeAt(step, Vec3(10.0, 4.0, 10.0))
        listOf(3.0, 4.0, 5.0).forEach { size ->
            val past = max(0.0, size - 4.0)
            assertNear(STEP - 20.0 * round(size, 4.0, past), filleted(step, edge, size), what = "a fillet of $size:")
            assertNear(STEP - 20.0 * flat(size, 4.0, past), chamfered(step, edge, size), what = "a chamfer of $size:")
        }
    }

    /**
     * What a fillet of [r] fills in a square inside corner between a riser [h] high and a tread [depth] deep: the ball
     * rolls on both faces, or on the tread and over the riser's top edge, or over both edges, whichever keeps it out of
     * the step.
     */
    private fun rolled(r: Double, h: Double, depth: Double): Double {
        if (r <= h) return r * r * (1 - PI / 4)
        val reach = sqrt(2 * r * h - h * h)
        if (reach <= depth) return reach * r - (reach * sqrt(r * r - reach * reach) + r * r * asin(reach / r)) / 2
        // Over both edges: the triangle the corner and the two edges make, less the circle's segment across them.
        val chord = sqrt(h * h + depth * depth)
        val angle = 2 * asin(chord / 2 / r)
        return h * depth / 2 - r * r / 2 * (angle - sin(angle))
    }

    /** What a fillet's section turns into round a rim's axis, its wall [wall] from the axis, its flat face [out] of the wall (1) or in (-1). */
    private fun turnedRound(size: Double, h: Double, wall: Double, out: Double) =
        2 * PI * round(size, h, centre = wall + out * size, outward = -out)

    /** What a fillet round the foot of a boss of radius [wall] and [h] high fills, its ball rolling over the boss's top edge where it is larger. */
    private fun turnedOver(size: Double, h: Double, wall: Double): Double {
        val reach = if (size > h) sqrt(2 * size * h - h * h) else size
        val strip = h * ((wall + reach) * (size - reach) - (size * size - reach * reach) / 2)
        return 2 * PI * (round(size, h, centre = wall + reach, outward = -1.0) - strip)
    }

    /** What a chamfer's section turns into round a rim's axis, as [turnedRound]. */
    private fun turnedFlat(size: Double, h: Double, wall: Double, out: Double) =
        2 * PI * flat(size, h, far = wall + out * size, outward = -out)

    /**
     * A boss of radius 20 standing 4 high on a plate: round its foot a fillet larger than that rolls over the boss's top
     * edge, as it does over a straight riser's, and a chamfer fills up to the top and no higher; round its top both cut
     * down to the plate and no lower.
     */
    @Test
    fun aBlendRoundARimRunsOnPastTheWallBesideIt() {
        val boss = Booleans.union(box(60.0, 60.0, 5.0), cylinder(20.0, 4.0, Frame.WORLD.copy(origin = Vec3(30.0, 30.0, 5.0)))).orThrow()
        val whole = 18000.0 + 1600.0 * PI
        val (foot, top) = rimAt(boss, 5.0) to rimAt(boss, 9.0)
        listOf(4.0, 5.0).forEach { size ->
            assertNear(whole + turnedOver(size, 4.0, 20.0), filleted(boss, foot, size), what = "the foot filleted $size:")
            assertNear(whole + turnedFlat(size, 4.0, 20.0, 1.0), chamfered(boss, foot, size), what = "the foot chamfered $size:")
            assertNear(whole - turnedRound(size, 4.0, 20.0, -1.0), filleted(boss, top, size), what = "the top filleted $size:")
            assertNear(whole - turnedFlat(size, 4.0, 20.0, -1.0), chamfered(boss, top, size), what = "the top chamfered $size:")
        }
    }

    /**
     * A hole of radius 20 through a plate 5 thick, and a post of radius 10 and 5 high: a blend round the top as deep as
     * the wall, or deeper, opens the bottom. The post chamfered 6 is a cone from 9 across its foot to 4 across its top.
     */
    @Test
    fun aBlendRoundARimAsDeepAsItsWallTakesTheWall() {
        val hole = cylinder(20.0, 10.0, Frame.WORLD.copy(origin = Vec3(30.0, 30.0, -2.0)))
        val holed = Booleans.subtract(box(60.0, 60.0, 5.0), hole).orThrow()
        val (plate, rim) = (18000.0 - 2000.0 * PI) to rimAt(holed, 5.0)
        listOf(5.0, 6.0).forEach { size ->
            assertNear(plate - turnedRound(size, 5.0, 20.0, 1.0), filleted(holed, rim, size), what = "the hole filleted $size:")
            assertNear(plate - turnedFlat(size, 5.0, 20.0, 1.0), chamfered(holed, rim, size), what = "the hole chamfered $size:")
        }
        val post = cylinder(10.0, 5.0)
        val top = rimAt(post, 5.0)
        listOf(4.0, 5.0, 6.0).forEach { size ->
            assertNear(500.0 * PI - turnedFlat(size, 5.0, 10.0, -1.0), chamfered(post, top, size), what = "the post chamfered $size:")
        }
        assertNear(PI * 5.0 * (81.0 + 36.0 + 16.0) / 3, chamfered(post, top, 6.0), what = "a cone:")
        // From half the post's radius the fillet's torus is wider than its ring is: only the arc itself must keep off the axis.
        listOf(4.0, 5.0, 6.0, 8.0).forEach { size ->
            assertNear(500.0 * PI - turnedRound(size, 5.0, 10.0, -1.0), filleted(post, top, size), what = "the post filleted $size:")
        }
    }

    /**
     * Blends round both rims of one wall 5 high, each more than half of it and then more than all of it: they meet in a
     * circle half way up the wall, which is gone, and each takes what its section holds no deeper than that. The later
     * cut finds its own rim already taken by the earlier one, past 5.
     */
    @Test
    fun blendsRoundBothRimsOfAWallMeetHalfWayAcrossIt() {
        val hole = cylinder(20.0, 10.0, Frame.WORLD.copy(origin = Vec3(30.0, 30.0, -2.0)))
        val holed = Booleans.subtract(box(60.0, 60.0, 5.0), hole).orThrow()
        val post = cylinder(10.0, 5.0)
        val rims = { body: Body -> body.edges.filter { it.isClosed } }
        val (plate, disc) = 18000.0 - 2000.0 * PI to 500.0 * PI
        listOf(2.5, 3.0, 4.0, 5.0, 6.0, 8.0).forEach { size ->
            val (inHole, onPost) = 2 * turnedRound(size, 2.5, 20.0, 1.0) to 2 * turnedRound(size, 2.5, 10.0, -1.0)
            assertNear(plate - inHole, filleted(holed, rims(holed), size), what = "the hole filleted $size:")
            assertNear(disc - onPost, filleted(post, rims(post), size), what = "the post filleted $size:")
            val (cutInHole, cutOnPost) = 2 * turnedFlat(size, 2.5, 20.0, 1.0) to 2 * turnedFlat(size, 2.5, 10.0, -1.0)
            assertNear(plate - cutInHole, chamfered(holed, rims(holed), size), what = "the hole chamfered $size:")
            assertNear(disc - cutOnPost, chamfered(post, rims(post), size), what = "the post chamfered $size:")
        }
    }

    /**
     * A plate 40 by 30 and 5 thick, blended along the top and the bottom of one side, then of all four: the blends meet
     * half way down each side, more than half of it each and then more than all of it. Round all four, a strip [u] in
     * from where the blend ends is as long as the plate's outline drawn that far in, which the weights give.
     */
    @Test
    fun blendsAlongTheTopAndBottomOfASideMeetHalfWayDownIt() {
        val plate = box(40.0, 30.0, 5.0)
        val level = plate.edges.filter { abs(it.startVertex.position.z - it.endVertex.position.z) < 1e-6 }
        val side = level.filter { abs(it.midpoint.y) < 1e-6 }
        assertEquals(2 to 8, side.size to level.size)
        listOf(3.0, 5.0, 6.0, 8.0).forEach { size ->
            assertNear(6000.0 - 80.0 * round(size, 2.5), filleted(plate, side, size), what = "one side filleted $size:")
            assertNear(6000.0 - 80.0 * flat(size, 2.5), chamfered(plate, side, size), what = "one side chamfered $size:")
            val inner = 140.0 - 8.0 * size
            val (rounded, cut) = round(size, 2.5, centre = inner, outward = 8.0) to flat(size, 2.5, far = inner, outward = 8.0)
            assertNear(6000.0 - 2 * rounded, filleted(plate, level, size), what = "all four sides filleted $size:")
            assertNear(6000.0 - 2 * cut, chamfered(plate, level, size), what = "all four sides chamfered $size:")
        }
    }

    /**
     * A block 40 by 30 and 20 high, blended round its top by more than half its width: the blends along the long edges
     * meet in a ridge along the middle of the top and take the short edges whole, which the later cuts no longer find
     * on what the earlier ones left. No strip lies further in than 15, the middle.
     */
    @Test
    fun blendsRoundATopWiderThanHalfOfItMeetInARidge() {
        val block = box(40.0, 30.0, 20.0)
        val top = block.edges.filter { edge -> listOf(edge.startVertex, edge.endVertex).all { abs(it.position.z - 20.0) < 1e-6 } }
        assertEquals(4, top.size)
        listOf(15.5, 20.0, 25.0).forEach { size ->
            val (from, inner) = size - 15.0 to 140.0 - 8.0 * size
            assertNear(24000.0 - round(size, 20.0, from, inner, 8.0), filleted(block, top, size), what = "a fillet of $size:")
            assertNear(24000.0 - flat(size, 20.0, from, inner, 8.0), chamfered(block, top, size), what = "a chamfer of $size:")
        }
    }

    /**
     * A plate 5 thick whose upright edges are rounded 6: the edge round its top, lines and quarter circles, blended up
     * to the plate's thickness and past it. Along the lines the section is the straight edge's, round the corners it is
     * turned about each corner's axis, four quarters making one whole turn.
     */
    @Test
    fun aBlendRoundARoundedPlatesTopRunsOnPastItsSides() {
        val square = box(40.0, 30.0, 5.0)
        val uprights = square.edges.filter { abs(it.bounds.maxZ - it.bounds.minZ) > 4.0 }
        val plate = Blends.fillet(square, uprights, 6.0, "r").orThrow()
        val whole = checkedProperties(plate).volume
        val round = listOf(plate.edges.first { it.curve is Line && abs(it.bounds.minZ - 5.0) < 1e-6 })
        val straight = 2 * (40.0 - 12.0) + 2 * (30.0 - 12.0)
        listOf(4.0, 5.0, 5.5).forEach { size ->
            val filleted = checkedProperties(Blends.fillet(plate, round, size, "f", chain = true).orThrow()).volume
            assertNear(whole - straight * round(size, 5.0) - turnedRound(size, 5.0, 6.0, -1.0), filleted, what = "a fillet of $size:")
            val chamfered = checkedProperties(Blends.chamfer(plate, round, size, "c", chain = true).orThrow()).volume
            assertNear(whole - straight * flat(size, 5.0) - turnedFlat(size, 5.0, 6.0, -1.0), chamfered, what = "a chamfer of $size:")
        }
    }

    private fun step() = Booleans.subtract(box(20.0, 10.0, 10.0), box(20.0, 6.0, 4.0, at = Vec3(0.0, 4.0, 6.0))).orThrow()

    private companion object {
        const val STEP = 1520.0
    }
}
