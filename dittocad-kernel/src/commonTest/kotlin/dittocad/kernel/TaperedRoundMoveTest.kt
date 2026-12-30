package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A round that tapers along its edge, a cone between two flat faces it runs smoothly into, as a file writes a round
 * growing from a point (Voron MiniSB toolhead, face 433). Moved, it slides along the line the two faces meet on, so it
 * still runs smoothly into both, until its middle lies where the move takes it, as a fillet moved is the fillet whose
 * middle lies there.
 */
class TaperedRoundMoveTest {
    @Test
    fun aTaperedRoundPulledOutSlidesAlongItsEdge() = assertMoves(BY)

    @Test
    fun aTaperedRoundPushedInSlidesAlongItsEdge() = assertMoves(-BY)

    @Test
    fun aTaperedRoundPulledFurtherSlidesAlongItsEdge() = assertMoves(FAR)

    @Test
    fun aSlidingConeUsesOnlyItsLocalPatchAfterTheProof() = assertRefit(rounded(), -2 * BY, -3 * BY)

    @Test
    fun aSlidingConeRollsItsEndAgainOnTheWayBack() {
        val plain = rounded()
        val picked = plain.faces.single { it.surface is Cone }
        val cap = assertNotNull(plain.faceCalled(FaceName("box.side3")))
        val edge = picked.edges.single { it in cap.edges }
        val stock = Blends.fillet(plain, listOf(edge), 0.3, "end", chain = true).orThrow()
        val end = stock.facesBeside(assertNotNull(stock.faceCalled(picked.name))).single { it.surface is Pipe }
        assertRefit(stock, -0.045, -0.04) { recipe, preview ->
            val remade = assertNotNull(preview.faceCalled(end.name))
            assertTrue(remade.surface is Pipe && remade.surface != end.surface)
            assertNull(recipe.at(-3 * BY))
        }
    }

    private fun assertRefit(stock: Body, proof: Double, target: Double, check: (FaceRefit, Body) -> Unit = { _, _ -> }) {
        val picked = stock.faces.single { it.surface is Cone }.name
        val first = Shells.moveFace(stock, picked, -BY).orThrow()
        val next = Shells.moveFace(stock, picked, proof).orThrow()
        val expected = Shells.moveFace(stock, picked, target).orThrow()
        fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, MoveWork.cornersRead, Booleans.runs, TracingWork.cells)
        fun counted(count: Int): List<Long> {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (50.0 + 2.0 * it), "far$it").faces }
            fun withOthers(body: Body) = Body(body.faces + others)
            val recipe = assertNotNull(FaceRefit.move(withOthers(stock), withOthers(first), picked, -BY))
            assertTrue(recipe.agrees(proof, withOthers(next)))
            assertFalse(recipe.agrees(proof, withOthers(expected)))
            val before = work()
            val preview = assertNotNull(recipe.at(target))
            val delta = work().zip(before, Long::minus)
            assertTrue(delta.first() > 0L)
            assertEquals(listOf(0L, 0L), delta.takeLast(2))
            assertSame(others.last(), preview.faceCalled(others.last().name))
            val local = Body(preview.faces - others.toSet())
            assertEquals(expected.faces.map { it.name }, local.faces.map { it.name })
            val fullCone = assertNotNull(expected.faceCalled(picked)?.surface as? Cone)
            val refit = assertNotNull(local.faceCalled(picked)?.surface as? Cone)
            assertNear(fullCone.frame.origin, refit.frame.origin, Tolerance.DEFAULT.linear)
            assertEquals(fullCone.frame.z, refit.frame.z)
            assertEquals(fullCone.radius, refit.radius)
            assertEquals(fullCone.slope, refit.slope)
            assertEquals(expected.properties.volume, checkedProperties(local).volume, Tolerance.DEFAULT.linear)
            assertNull(recipe.at(BY))
            check(recipe, local)
            return delta
        }
        assertEquals(counted(10), counted(1_000))
    }

    /** The round moved [by]: the body is sound, the round still a cone, and its middle moved [by] along its normal. */
    private fun assertMoves(by: Double) {
        val body = rounded()
        val round = body.faces.single { it.surface is Cone }
        val edges = round.edges.map { it.midpoint }
        val middle = round.surface.let { it.point(it.parameters(edges.reduce { a, b -> a + b } / edges.size.toDouble())) }
        val moved = Shells.moveFace(body, round.name, by).orThrow()
        val findings = BodyCheck.findings(moved)
        assertTrue(findings.isEmpty(), "moved $by, the body is sound: $findings")
        val after = moved.faces.single { it.name == round.name }
        assertTrue(after.surface is Cone, "moved $by, the round is still a cone")
        val there = middle + round.normalAt(middle) * by
        val off = after.surface.signedDistance(there)
        assertTrue(abs(off) <= NEAR, "moved $by, its middle lies $off off where the move takes it")
    }

    /** A box's top front edge rounded with a radius growing from 2 to 5 along it: the round is a cone. */
    private fun rounded(): Body {
        val body = box(40.0, 30.0, 20.0)
        val front = Blends.edgesBetween(body, FaceName("box.top"), FaceName("box.side0"))
        return Blends.filletVarying(body, front, 2.0, 5.0, "f").orThrow()
    }

    private companion object {
        const val BY = 0.05
        const val FAR = 0.5

        /** How near the moved round passes where its middle should be. */
        const val NEAR = 1e-9
    }
}
