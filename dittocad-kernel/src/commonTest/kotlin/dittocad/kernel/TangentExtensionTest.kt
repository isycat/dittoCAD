package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TangentExtensionTest {
    private fun plate() = Booleans.subtract(
        box(70.0, 40.0, 20.0),
        cylinder(8.0, 40.0, Frame.WORLD.copy(origin = Vec3(70.0, 20.0, -10.0))),
    ).orThrow()

    private fun pieces(body: Body) = body.faces.filter { it.surface is Plane && it.normalAt(it.edges.first().midpoint).x == 1.0 }

    @Test
    fun eachPiecePastTheBoreHasAStraightReturnFromTangency() {
        val stock = plate()
        val pieces = pieces(stock)
        assertEquals(2, pieces.size)
        for (piece in pieces) {
            for (travel in listOf(9.0, 43.0)) {
                val made = Shells.moveFace(stock, piece.name, travel).orThrow()
                val gain = 20 * (20 * travel - 16 * PI)
                assertEquals(stock.properties.volume + gain, made.properties.volume, Tolerance.DEFAULT.linear)
                assertEquals(stock.faces.size + 1, made.faces.size)
                val cap = checkNotNull(made.faceCalled(piece.name))
                assertEquals(70 + travel, cap.bounds.minX, Tolerance.DEFAULT.linear)
                val wall = made.faces.single { stock.faceCalled(it.name) == null }
                assertTrue(wall.surface is Plane)
                assertEquals(20.0, wall.bounds.minY, Tolerance.DEFAULT.linear)
                assertEquals(20.0, wall.bounds.maxY, Tolerance.DEFAULT.linear)
                val seam = wall.edges.single { edge -> made.facesOn(edge).any { it.surface is Cylinder } }
                assertEquals(78.0, seam.midpoint.x, Tolerance.DEFAULT.linear)
                assertTrue(BodyCheck.findings(made).isEmpty())
            }
        }
    }

    @Test
    fun distantSolidsDoNotAddMoves() {
        val base = plate()
        val end = pieces(base).first().name
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (120.0 + it * 2.0), "box$it").faces }
            val stock = Body(base.faces + others)
            val before = MoveWork.built
            val made = checkNotNull(Shells.moveFaceWhile(stock, end, 43.0) { true }).orThrow()
            assertEquals(stock.faces.size + 1, made.faces.size)
            MoveWork.built - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
