package dittocad.kernel

import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.settlingEveryFace
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.holds
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * After a Boolean has arranged the faces its solids can reach of each other, the faces it made are parted, merged,
 * joined and checked with the faces round them alone; the faces further off stand as they did. The work is the same
 * however many faces the solid holds, counted, never timed, and the solid made is the one going over every face makes.
 */
class SettledNearChangeTest {
    private fun length(holes: Int) = PITCH * (holes + 1)

    /** A bar with [holes] stepped blind holes in its top, each two cuts: no face of a hole's foot meets a face of the bar. */
    private fun bar(holes: Int): Body = (0 until holes).fold(box(length(holes), WIDE, THICK)) { body, index ->
        val x = PITCH * (index + 1)
        val mouth = cylinder(3.0, THICK, Frame(Vec3(x, WIDE / 2, THICK - 4.0), Vec3.X, Vec3.Y), "mouth$index")
        val foot = cylinder(1.5, 6.0, Frame(Vec3(x, WIDE / 2, 2.0), Vec3.X, Vec3.Y), "foot$index")
        Booleans.subtract(Booleans.subtract(body, mouth).orThrow(), foot).orThrow()
    }

    /** What one Boolean went over after its arrangement: faces settled, and loops and edges its check held against others. */
    private data class Work(val settled: Long, val loops: Long, val edges: Long)

    private fun counted(run: () -> Body): Pair<Body, Work> {
        val before = Work(BooleanWork.settled, CheckWork.loops, CheckWork.edges)
        val made = run()
        return made to Work(BooleanWork.settled - before.settled, CheckWork.loops - before.loops, CheckWork.edges - before.edges)
    }

    /** Asserts [made] is the solid [whole] is, face for face in order, and that the faces of [from] it keeps are the very faces. */
    private fun assertSameSolid(whole: Body, made: Body, from: Body, what: String) {
        assertEquals(whole.faces.map { it.name }, made.faces.map { it.name }, "$what: the faces in their order")
        assertEquals(
            whole.faces.map { face -> face.loops.map { it.coedges.size } },
            made.faces.map { face -> face.loops.map { it.coedges.size } },
            "$what: the edges round each face",
        )
        val (expected, actual) = checkedProperties(whole) to checkedProperties(made)
        assertNear(expected.volume, actual.volume, what = "$what: volume")
        assertNear(expected.area, actual.area, what = "$what: area")
        assertNear(expected.centroid, actual.centroid, what = "$what: centroid")
        val kept = whole.faces.filter(from::holds)
        assertTrue(kept.all(made::holds), "$what: the faces going over every face keeps are kept, the very faces")
    }

    private fun flat(kind: BooleanKind, tool: (Int) -> Body, standing: Boolean): List<Work> = listOf(HOLES, 4 * HOLES).map { holes ->
        val body = bar(holes)
        val what = "$kind with $holes holes"
        val (made, work) = counted { Booleans.apply(kind, body, tool(holes)).orThrow() }
        assertSameSolid(settlingEveryFace(kind, body, tool(holes)).orThrow(), made, body, what)
        val feet = body.faces.filter { it.name.value.startsWith("foot") }
        assertTrue(feet.isNotEmpty() && feet.all(made::holds), "$what: every hole's foot is the very face it was")
        if (standing) assertTrue(work.settled < body.faces.size - feet.size, "$what: the feet are not gone over, ${work.settled} faces are")
        work
    }

    /** A notch in a corner edge at mid height changes two sides; the top and bottom round them are gone over, no hole is. */
    @Test
    fun aNotchInAnEdgeGoesOverTheFacesRoundItHoweverManyTheSolidHolds() {
        val work = flat(BooleanKind.SUBTRACTION, { box(2.0, 2.0, 2.0, Vec3(-1.0, -1.0, 4.0), "notch") }, standing = true)
        assertEquals(work[0], work[1], "the work of a notch with $HOLES and ${4 * HOLES} holes")
    }

    /** A boss joined onto a corner edge is settled as a notch cut into it is. */
    @Test
    fun aBossJoinedOntoAnEdgeGoesOverTheFacesRoundItHoweverManyTheSolidHolds() {
        val work = flat(BooleanKind.UNION, { box(2.0, 2.0, 2.0, Vec3(-1.0, -1.0, 4.0), "boss") }, standing = true)
        assertEquals(work[0], work[1], "the work of a boss with $HOLES and ${4 * HOLES} holes")
    }

    /** A cut into the top changes the face every hole opens in: the mouths round it are gone over, the feet stand. */
    @Test
    fun aCutIntoTheFaceTheHolesOpenInLeavesTheirFeetStanding() {
        flat(BooleanKind.SUBTRACTION, { box(2.0, 2.0, 2.0, Vec3(-1.0, -1.0, THICK - 1.0), "nick") }, standing = true)
    }

    @Test
    fun splittingOneBarKeepsTheOtherShellsOutOfTheJoin() {
        val bar = box(10.0, 2.0, 2.0)
        val slot = box(1.0, 4.0, 4.0, Vec3(4.0, -1.0, -1.0), "slot")
        val sizes = listOf(10, 1000)
        val counts = sizes.map { size ->
            val far = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "far$it").faces }
            val group = Body(bar.faces + far)
            val (made, work) = counted { Booleans.subtract(group, slot).orThrow() }
            assertEquals(size + 2, made.shells.size)
            assertTrue(far.all(made::holds))
            if (size == sizes.first()) {
                val whole = settlingEveryFace(BooleanKind.SUBTRACTION, group, slot).orThrow()
                assertSameSolid(whole, made, group, "a slot through one bar")
            }
            work.settled
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aShellThatTouchesAnotherAtACornerKeepsItsOwnVertex() {
        val block = box(2.0, 2.0, 2.0)
        val far = box(1.0, 1.0, 1.0, Vec3.X * 8.0, "far")
        val group = Body(block.faces + far.faces)
        val corner = Vec3(2.0, 2.0, 2.0)
        val other = box(1.0, 1.0, 1.0, corner, "other")
        val made = Booleans.union(group, other).orThrow()
        assertEquals(2, made.vertices.count { it.position == corner })
        assertSameSolid(settlingEveryFace(BooleanKind.UNION, group, other).orThrow(), made, group, "one shared point")
    }

    /** A slot between two holes separates the bar into two solids. */
    @Test
    fun aCutThatPartsTheSolidInTwoMakesTheSolidsGoingOverEveryFaceMakes() {
        flat(
            BooleanKind.SUBTRACTION,
            { holes -> box(1.0, WIDE + 2.0, THICK + 2.0, Vec3(PITCH * (holes / 2 + 0.5) - 0.5, -1.0, -1.0), "slot") },
            standing = false,
        )
    }

    /**
     * A slab askew across a plain bar's corner cuts the corner off, in through the bar's end and out through its side,
     * the other end too far for the slab's box: the corner is a lump of new faces alone, a shell of its own, on edges
     * the bar had.
     */
    @Test
    fun aCutThatLeavesALumpOfNewFacesAloneIsMade() {
        val bar = box(10.0, 2.0, 2.0)
        // Checked whole first: the bar knows its one shell, which the cut's result is told from.
        checkedProperties(bar)
        val along = Vec3(-1.0, 1.0, 0.0).normalized()
        val across = Vec3(1.0, 1.0, 0.0).normalized()
        val corner = Vec3(9.5, 1.0, 1.0) - along * 4.0 - across * (THIN / 2) + Vec3.Z * 3.0
        val slab = Solids.box(Vec3(8.0, THIN, 6.0), "slab", Frame(corner, along, across)).orThrow()
        // A nick in the one side the slab leaves whole: the far end alone is kept as it was.
        val nick = box(1.0, 1.0, 1.0, Vec3(4.0, -0.5, 0.5), "nick")
        val tool = Body(slab.faces + nick.faces)
        val made = Booleans.subtract(bar, tool).orThrow()
        assertEquals(listOf(true), made.faces.filter(bar::holds).map { it.name.value.startsWith("box") }, "the bar's faces kept")
        // The band across the bar's top: a strip as wide along x as the slab is thick across it, less the corner the end cuts off.
        val wide = THIN * sqrt(2.0)
        val band = wide * wide / 2 + wide * (2.0 - (0.5 + wide / 2))
        assertNear(40.0 - band * 2.0 - 0.5, checkedProperties(made).volume, what = "the bar less the band and the nick")
        assertSameSolid(settlingEveryFace(BooleanKind.SUBTRACTION, bar, tool).orThrow(), made, bar, "a bar's corner cut off by a slab")
    }

    /** What the bar and a block over its end both hold keeps the bar's faces near that end alone. */
    @Test
    fun whatTwoSolidsBothHoldIsTheSolidGoingOverEveryFaceMakes() {
        listOf(HOLES, 4 * HOLES).forEach { holes ->
            val body = bar(holes)
            val block = box(3.0, WIDE + 2.0, THICK + 2.0, Vec3(-1.0, -1.0, -1.0), "block")
            val made = Booleans.intersect(body, block).orThrow()
            assertSameSolid(settlingEveryFace(BooleanKind.INTERSECTION, body, block).orThrow(), made, body, "$holes holes")
        }
    }

    private companion object {
        const val HOLES = 5
        const val PITCH = 10.0
        const val WIDE = 12.0
        const val THICK = 10.0
        const val THIN = 0.5
    }
}
