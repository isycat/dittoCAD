package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A box corner whose three edges are rounded at one radius, a ball where they meet, with one or two of the three
 * resized: the smaller ball rolls on past the corner, between the two larger rounds or round the one larger.
 */
class PartedBallsTest {
    private val block = box(SIDE, SIDE, SIDE, name = "block")

    private fun along(way: Vec3, body: Body = block) = body.edges.filter { edge ->
        edge.midpoint.let {
            abs(it.x - way.x * it.x) + abs(it.y - way.y * it.y) + abs(it.z - way.z * it.z) <
                NEAR
        }
    }

    private val corner = Blends.fillet(block, WAYS.flatMap { along(it) }, RADIUS, "corner").orThrow()

    /** The round of the corner along [way]. */
    private fun round(way: Vec3): Face = corner.faces.single { face ->
        face.name.value.startsWith("corner") && Rounds.roundOf(corner, face.name) != null &&
            face.edges.maxOf { abs(it.midpoint dot way) } > SIDE - NEAR
    }

    private fun resized(ways: List<Vec3>, radius: Double): Body {
        val faces: Set<FaceName> = ways.mapTo(LinkedHashSet()) { round(it).name }
        val inPlace = RoundWork.inPlace
        val made = Rounds.resize(corner, faces, radius, alone = true).orThrow()
        assertEquals(1L, RoundWork.inPlace - inPlace, "resized in place")
        return made
    }

    /** The box with the edges along [large] rounded first, and the rest then rounded round them. */
    private fun afresh(large: List<Vec3>, radius: Double, small: Double): Body {
        val first = Blends.fillet(block, large.flatMap { along(it) }, radius, "large").orThrow()
        val rest = (WAYS - large.toSet()).flatMap { along(it, first) }
        return Blends.fillet(first, rest, small, "small", chain = true).orThrow()
    }

    @Test
    fun oneSmallerRoundRunsOnBetweenTheOtherTwo() {
        val expected = checkedProperties(afresh(listOf(Vec3.X, Vec3.Y), RADIUS, SMALLER)).volume
        assertNear(expected, checkedProperties(resized(listOf(Vec3.Z), SMALLER)).volume)
    }

    @Test
    fun twoSmallerRoundsRunIntoEachOtherRoundTheThird() {
        val expected = checkedProperties(afresh(listOf(Vec3.Z), RADIUS, SMALLER)).volume
        assertNear(expected, checkedProperties(resized(listOf(Vec3.X, Vec3.Y), SMALLER)).volume)
    }

    @Test
    fun oneLargerRoundHasTheOtherTwoRunRoundIt() {
        val expected = checkedProperties(afresh(listOf(Vec3.Z), LARGER, RADIUS)).volume
        assertNear(expected, checkedProperties(resized(listOf(Vec3.Z), LARGER)).volume)
    }

    /** A block cut in beside its wall x = 0 by a quarter pipe that runs on smoothly into a flat wall, as a round between two walls does. */
    private val hollowed = run {
        val stock = box(SIDE, SIDE + DEPTH, SIDE, Vec3(0.0, -DEPTH, 0.0), "stock")
        val pipe = cylinder(HOLLOW, SIDE, name = "pipe")
        val slot = box(HOLLOW, DEPTH, SIDE, Vec3(0.0, -DEPTH, 0.0), "slot")
        listOf(pipe, slot).fold(stock) { left, cut -> Booleans.subtract(left, cut).orThrow() }
    }

    private fun Body.top(wall: (Face) -> Boolean) = edges.filter { edge ->
        edge.curve.point(edge.start).z > SIDE - NEAR && edge.curve.point(edge.end).z > SIDE - NEAR && facesOn(edge).any(wall)
    }

    /** The top edges of the hollow and the flat wall it runs on into, one after the other. */
    private fun Body.run() = top { it.surface is Cylinder || (it.surface is Plane && it.name.value.startsWith("slot") && it.isUpright()) }

    private fun Face.isUpright() = bounds.max.x - bounds.min.x < NEAR

    /** The upright edge and the top one of the wall x = 0. */
    private fun Body.wallEdges(): List<Edge> {
        val wall = faces.single { it.surface is Plane && it.bounds.max.x < NEAR }
        return wall.edges.filter { edge -> edge in top { it === wall } || facesOn(edge).any { it.surface is Cylinder } }
    }

    @Test
    fun aLargerRunAlongAHollowHasTheOtherTwoRunRoundIt() {
        val rounded = Blends.fillet(hollowed, hollowed.run() + hollowed.wallEdges(), RADIUS, "corner").orThrow()
        val run = rounded.faces.single { it.surface is Torus }
        val on = rounded.facesBeside(run).single { (it.surface as? Cylinder)?.radius == RADIUS }
        val inPlace = RoundWork.inPlace
        val made = Rounds.resize(rounded, setOf(run.name, on.name), LARGER, alone = true).orThrow()
        assertEquals(1L, RoundWork.inPlace - inPlace, "resized in place")
        val first = Blends.fillet(hollowed, hollowed.run(), LARGER, "large").orThrow()
        val afresh = Blends.fillet(first, first.wallEdges(), RADIUS, "small", chain = true).orThrow()
        assertNear(checkedProperties(afresh).volume, checkedProperties(made).volume)
    }

    private companion object {
        const val HOLLOW = 4.0
        const val DEPTH = 10.0
        const val SIDE = 20.0
        const val RADIUS = 1.0
        const val SMALLER = 0.6
        const val LARGER = 1.4
        const val NEAR = 1e-9
        val WAYS = listOf(Vec3.X, Vec3.Y, Vec3.Z)
    }
}
