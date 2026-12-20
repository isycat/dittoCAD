package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.ChamferSector
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cone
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

class FlatSectorTest {
    private val part = ThreeCrests()
    private val body = part.body
    private val step = 0.05
    private val fit = Tolerance.DEFAULT
    private val old = MassProperties.of(body).volume

    @Test
    fun onlyTheSelectedBevelCloses() {
        for (face in listOf(part.right.bottom, part.right.roof)) {
            val result = Shells.moveFace(body, face.name, step, fit).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(result))
            assertEquals(0.000030865402, MassProperties.of(result).volume - old, fit.linear)
            assertNull(result.faceCalled(face.name))
            assertSame(part.left.bottom, result.faceCalled(part.left.bottom.name))
            assertSame(part.next.roof, result.faceCalled(part.next.roof.name))
            assertSame(part.rear, result.faceCalled(part.rear.name))
        }
    }

    @Test
    fun pushingPastBothPostsContinuesTheTwoNeighbouringWalls() {
        for (face in listOf(part.right.bottom, part.right.roof)) {
            val result = Shells.moveFace(body, face.name, -step, fit).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(result))
            assertEquals(0.000391817245, old - MassProperties.of(result).volume, fit.linear)
            val changed = assertNotNull(result.faceCalled(face.name))
            assertEquals(5, changed.edges.size)
            val cone = assertIs<Cone>(changed.surface)
            assertEquals(step, cone.signedDistance(face.edges.first().midpoint), fit.linear)
            assertSame(part.left.bottom, result.faceCalled(part.left.bottom.name))
            assertSame(part.next.roof, result.faceCalled(part.next.roof.name))
            assertSame(part.rear, result.faceCalled(part.rear.name))
        }
    }

    @Test
    fun onlyTheTwoContactBandsAreRead() {
        fun visits(count: Int): Pair<Int, Int> {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val group = Body(body.faces + far)
            fun run(distance: Double): Int {
                var visited = 0
                val sector = ChamferSector(group, fit) { edge ->
                    assertTrue(edge in body.edges)
                    visited++
                    group.facesOn(edge)
                }
                val result = assertNotNull(sector.closed(part.right.bottom, distance))
                assertSame(far.last(), result.faceCalled(far.last().name))
                assertTrue(visited > 0)
                return visited
            }
            return run(step) to run(-step)
        }
        assertEquals(visits(10), visits(1000))
    }
}
