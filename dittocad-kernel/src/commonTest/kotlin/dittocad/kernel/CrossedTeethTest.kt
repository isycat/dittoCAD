package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.CrossedTeeth
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CrossedTeethTest {
    private val piece = ToothedWheel(0.5, 2)
    private val body = piece.body
    private val fit = Tolerance.DEFAULT
    private val push = 0.14

    @Test
    fun theFirstRisingWallClosesTheTwoLongBevels() {
        val pick = piece.left.flank
        val made = Shells.moveFace(body, pick.name, push).orThrow()
        verify(made, pick)
        assertNotNull(made.faceCalled(piece.left.outside.name))
        val far = piece.ridges.last()
        assertSame(far.outside, made.faceCalled(far.outside.name))
        for (ridge in piece.ridges.drop(1).dropLast(1)) {
            assertNull(made.faceCalled(ridge.flank.name))
            assertNull(made.faceCalled(ridge.outside.name))
        }
        assertSame(made.faceNamed(piece.left.front.name), assertNotNull(made.faceNamed(far.front.name)))
        assertSame(made.faceNamed(piece.left.back.name), assertNotNull(made.faceNamed(far.back.name)))
    }

    @Test
    fun theMirrorShiftGivesTheSameVolume() {
        val pick = piece.ridges.last().flank
        val normal = assertIs<Plane>(pick.surface).frame.z
        val made = Shells.shiftFace(body, pick.name, normal * push).orThrow()
        verify(made, pick)
        assertSame(piece.left.outside, made.faceCalled(piece.left.outside.name))
    }

    private fun verify(made: Body, pick: Face) {
        assertEquals(emptyList(), BodyCheck.findings(body))
        assertEquals(emptyList(), BodyCheck.findings(made))
        val moved = assertNotNull(made.faceCalled(pick.name))
        val plane = assertIs<Plane>(moved.surface)
        assertEquals(-push, plane.signedDistance(pick.edges.first().midpoint), fit.linear)
        assertEquals(body.faces.size - 13, made.faces.size)
        assertSame(piece.rear, made.faceCalled(piece.rear.name))
        // Integrate height minus twice the radius above the shaft over the newly covered sectors.
        assertEquals(0.005834457918, MassProperties.of(made).volume - MassProperties.of(body).volume, fit.linear)
    }

    @Test
    fun aPlaneThatMissesTheNextWallDoesNotJoin() {
        val step = CrossedTeeth(body, fit)
        val face = piece.left.flank
        assertNull(step.moved(face, -push))
        assertNull(step.moved(face, 0.005))
        assertNull(step.moved(face, 2 * push))
        assertNull(step.moved(piece.rear, push))
    }

    @Test
    fun theWalkOnlyVisitsTheCrossedTeeth() {
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val group = Body(body.faces + far)
            var seen = 0
            val step = CrossedTeeth(group, fit) { edge ->
                assertTrue(edge in body.edges)
                seen++
                group.facesOn(edge)
            }
            val result = assertNotNull(step.moved(piece.left.flank, push))
            assertSame(far.last(), result.faceCalled(far.last().name))
            assertTrue(seen > 0)
            return seen
        }
        assertEquals(visits(10), visits(1000))
    }
}
