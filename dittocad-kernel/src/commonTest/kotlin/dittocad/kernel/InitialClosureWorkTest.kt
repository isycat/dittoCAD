package dittocad.kernel

import dittocad.kernel.construct.DraftMove
import dittocad.kernel.construct.OffsetAnew
import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.construct.PartedMove
import dittocad.kernel.construct.ShiftMove
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SurfaceMove
import dittocad.kernel.construct.TurnMove
import dittocad.kernel.construct.Unrounding
import dittocad.kernel.construct.closedIn
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InitialClosureWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun movesThatKeepEveryInputFaceNeedNoSearchForClosedFaces() {
        fun work(others: Int): Long {
            val part = Solids.cylinder(2.0, 3.0, "part").orThrow()
            val cap = part.faces.first { it.surface is Plane }.name
            val wall = part.faces.first { it.surface is Cylinder }.name
            val boxes = Body(
                List(others) { i ->
                    val frame = Frame(Vec3.X * (10.0 + 2.0 * i), Vec3.X, Vec3.Y)
                    Solids.box(Vec3(1.0, 1.0, 1.0), "box$i", frame).orThrow().faces
                }.flatten(),
            )
            val body = carriedBody(boxes, emptyMap(), part.faces)
            val shift = ShiftMove(setOf(cap), Vec3.Z, fit, 3.0)
            val moves = listOf<SurfaceMove>(
                shift,
                PartedMove(shift, mapOf(cap to FaceName("oldCap"))),
                DraftMove(setOf(wall), 0.1, Frame.WORLD, fit),
                TurnMove(cap, Line(Vec3.ZERO, Vec3.X), 0.1, fit),
                OffsetMove({ -2.0 }, fit),
            )
            return moves.sumOf { move ->
                val expected = body.faces.filter(move::closesUp).toSet()
                assertTrue(expected.isEmpty())
                val before = FaceReads.faces
                assertEquals(expected, move.closedIn(body, fit))
                FaceReads.faces - before
            }
        }

        val small = work(10)
        assertEquals(0L, small)
        assertEquals(small, work(1_000))
    }

    @Test
    fun aClosingOffsetAndAPartedFilletStillFindTheirWalls() {
        val body = Solids.cylinder(2.0, 3.0, "part").orThrow()
        val walls = body.faces.filter { it.surface is Cylinder }.toSet()
        assertTrue(walls.isNotEmpty())
        val offset = OffsetMove({ if (it.forward) -2.0 else 2.0 }, fit, closing = true)
        val renewed = OffsetAnew(offset, emptyList(), { body.facesAt[it].orEmpty() }, fit)
        assertFalse(renewed.closing)
        assertEquals(walls, offset.closedIn(body, fit))
        assertEquals(walls, renewed.closedIn(body, fit))
        val former = FaceName("oldWall")
        val split = PartedMove(Unrounding(setOf(former), emptySet()), walls.associate { it.name to former })
        assertEquals(walls, split.closedIn(body, fit))
    }
}
