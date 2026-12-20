package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.LoweredTip
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LoweredTipTest {
    private val piece = ThreeCrests()
    private val body = piece.body
    private val wall = piece.right
    private val fit = Tolerance.DEFAULT
    private val push = -0.075

    @Test
    fun aTipBelowBothBevelsContinuesTheTwoNeighbouringWalls() {
        val made = Shells.moveFace(body, wall.tip.name, push).orThrow()
        val strip = assertNotNull(made.faceCalled(wall.tip.name))
        assertEquals(9.975, assertIs<Cylinder>(strip.surface).radius, fit.linear)
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertEquals(0.003138028028, MassProperties.of(body).volume - MassProperties.of(made).volume, fit.linear)
        assertEquals(body.faces.size - 4, made.faces.size)
        listOf(wall.inside, wall.outside, wall.bottom, wall.roof).forEach { assertNull(made.faceCalled(it.name)) }
        listOf(piece.left.inside, piece.next.inside).forEach { assertTrue(it.name in made.facesBeside(strip).map { face -> face.name }) }
        assertSame(piece.rear, made.faceCalled(piece.rear.name))
        assertSame(piece.left.bottom, made.faceCalled(piece.left.bottom.name))
    }

    @Test
    fun theRimCannotTurnBackPastTheCrossing() {
        val step = LoweredTip(body, fit)
        assertNull(step.moved(wall.tip, -0.025))
        assertNull(step.moved(wall.tip, -0.2))
        assertNull(step.moved(piece.left.tip, push))
    }

    @Test
    fun theSameContactsBoundTheTipBesideOtherParts() {
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val group = Body(body.faces + far)
            var seen = 0
            val step = LoweredTip(group, fit) { edge ->
                assertTrue(edge in body.edges)
                seen++
                group.facesOn(edge)
            }
            val result = assertNotNull(step.moved(wall.tip, push))
            assertSame(far.last(), result.faceCalled(far.last().name))
            assertTrue(seen > 0)
            return seen
        }
        assertEquals(visits(10), visits(1000))
    }
}
