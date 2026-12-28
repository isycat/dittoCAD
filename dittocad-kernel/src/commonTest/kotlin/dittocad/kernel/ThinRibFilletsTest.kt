package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Two fillets along the top of a rib 6 mm wide and 40 long: made as long as they fit across it, refused beyond, never a ridge. */
class ThinRibFilletsTest {
    private val rib = box(40.0, 6.0, 20.0)

    private fun top(body: Body, y: Double): Edge =
        body.edges.single { abs(it.midpoint.z - 20.0) < 1e-6 && abs(it.midpoint.y - y) < 1e-6 && abs(it.midpoint.x - 20.0) < 1e-6 }

    private fun both(radius: Double) = Blends.filletMade(rib, listOf(top(rib, 0.0), top(rib, 6.0)), radius, "f")

    private fun inTurn(first: Double, second: Double): Outcome<Body> {
        val one = Blends.filletMade(rib, listOf(top(rib, 0.0)), first, "f").orThrow()
        return Blends.filletMade(one, listOf(top(one, 6.0)), second, "g")
    }

    private fun assertTakes(made: Outcome<Body>, vararg radii: Double) {
        val taken = radii.sumOf { (1.0 - PI / 4) * it * it } * 40.0
        assertEquals(40.0 * 6.0 * 20.0 - taken, MassProperties.of(made.orThrow()).volume, 1e-6)
    }

    private fun assertRefused(made: Outcome<Body>, largest: String) {
        val failure = assertIs<Outcome.Failed>(made).failure
        assertTrue("do not fit across the rib between them, 6 mm wide" in failure.message, failure.message)
        assertTrue("$largest or less" in failure.fix.toString(), failure.fix.toString())
    }

    @Test
    fun filletsThatFitAreMadeUpToAFullRound() {
        assertTakes(both(2.0), 2.0, 2.0)
        assertTakes(both(3.0), 3.0, 3.0)
        assertTakes(inTurn(3.0, 3.0), 3.0, 3.0)
        assertTakes(inTurn(4.0, 2.0), 4.0, 2.0)
    }

    @Test
    fun filletsThatWouldCrossAreRefusedWithTheLargestThatFits() {
        listOf(3.01, 4.0, 5.0, 7.0).forEach { assertRefused(both(it), "3 mm") }
        assertRefused(inTurn(4.0, 3.0), "2 mm")
        assertRefused(inTurn(2.0, 4.5), "4 mm")
    }

    @Test
    fun aRefusedRebuildReportsTheLimitAcrossTheRib() {
        val edges = listOf(top(rib, 0.0), top(rib, 6.0))
        val made = Blends.filletEach(rib, edges.associateWith { 40.0 }, "f")
        assertRefused(made, "3 mm")
    }

    private fun rim(r: Double) = ProfileLoop.Path(
        Vec2(0.0, -r),
        listOf(
            Segment.LineTo(Vec2(20.0, -r)),
            Segment.ArcTo(Vec2(20.0, r), Vec2(20.0, 0.0), true),
            Segment.LineTo(Vec2(0.0, r)),
            Segment.ArcTo(Vec2(0.0, -r), Vec2(0.0, 0.0), true),
        ),
    )

    @Test
    fun bothRimsOfAHollowWallMeetBeyondHalfItsThickness() {
        val wall = Solids.extrude(Profile(rim(6.0), listOf(rim(4.0))), Frame.WORLD, 10.0, "wall").orThrow()
        val rims = wall.edges.filter { abs(it.midpoint.z - 10.0) < 1e-6 }
        assertEquals(8, rims.size)
        val middle = 2 * 20.0 + 2 * PI * 5.0
        listOf(1.5, 2.5).forEach { r ->
            val made = Blends.filletMade(wall, rims, r, "f").orThrow()

            // The matching strips on either side of the middle have twice its length and lose the same height.
            fun area(x: Double) = (x * sqrt(r * r - x * x) + r * r * asin(x / r)) / 2
            val taken = r - (area(r) - area(r - 1.0))
            assertNear(2 * middle * (10.0 - taken), checkedProperties(made).volume, what = "both rims at $r:")
        }
    }

    private class Reads(private val loops: List<Loop>) : AbstractList<Loop>() {
        var count = 0
            private set
        override val size: Int get() = loops.size

        override fun get(index: Int): Loop {
            count++
            return loops[index]
        }
    }

    private fun reads(holes: Int): Int {
        val pitch = 40.0 / holes
        val bores = List(holes) { ProfileLoop.Round(Vec2((it + 0.5) * pitch, 3.0), pitch / 4) }
        val outline = Profile.rectangle(40.0, 6.0).copy(holes = bores)
        val drilled = Solids.extrude(outline, Frame.WORLD, 20.0, "rib").orThrow()
        val edges = listOf(top(drilled, 0.0), top(drilled, 6.0))
        val cap = drilled.facesOn(edges.first()).single { edges.last() in it.edges }
        val loops = Reads(cap.loops)
        val counted = Face(cap.surface, cap.forward, loops, cap.name)
        val body = Body(drilled.faces.map { if (it === cap) counted else it })
        assertRefused(Blends.filletMade(body, edges, 4.0, "f"), "3 mm")
        val before = loops.count
        assertRefused(Blends.filletMade(body, edges, 4.0, "f"), "3 mm")
        return loops.count - before
    }

    @Test
    fun theRibsOtherSideIsFoundWithoutVisitingItsHoles() {
        val few = reads(10)
        assertTrue(few > 0)
        assertEquals(few, reads(1000))
    }

    /** One fillet wider than a wedge's narrow top has no other to cross: the walls are not a rib's. */
    @Test
    fun wallsThatAreNotParallelAreNoRib() {
        val outline = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(30.0, 0.0), Vec2(18.0, 20.0), Vec2(12.0, 20.0)))
        val wedge = Solids.extrude(outline, Frame.WORLD, 40.0, "wedge").orThrow()
        val edges = wedge.edges.filter { abs(it.midpoint.y - 20.0) < 1e-6 && abs(it.midpoint.z - 20.0) < 1e-6 }
        assertEquals(2, edges.size)
        val message = (Blends.filletMade(wedge, edges, 8.0, "f") as? Outcome.Failed)?.failure?.message.orEmpty()
        assertTrue("rib" !in message, message)
    }
}
