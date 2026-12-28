package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/** With the top opened, each chamfer moves in by the wall thickness and each cone ends where the shifted planes meet. */
class ChamferedRimOpenTopTest {
    private fun chamfered(shape: String, radius: Double): Body =
        Solids.extrude(Profile.polygon(MatrixSweep.SHAPES.getValue(shape)), Frame.WORLD, MatrixSweep.HEIGHT, "p").orThrow()
            .let { prism ->
                val uprights = prism.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
                Blends.fillet(prism, uprights, radius, "u").orThrow()
            }.let { column -> Blends.chamfer(column, column.faceNamed(FaceName("p.top"))!!.edges, radius * SHARE, "c").orThrow() }

    private fun shelled(body: Body, walls: Double): Double = when (val shell = Shells.shell(body, walls, setOf(FaceName("p.top")), "s")) {
        is Outcome.Done -> checkedProperties(shell.value).volume
        is Outcome.Failed -> fail("walls $walls: ${shell.failure.message}")
    }

    @Test
    fun aParallelogramsLargerChamferShellsOpenAtTheTop() {
        val expected = MatrixSweep("parallelogram", MatrixSweep.SHAPES.getValue("parallelogram"))
        val actual = shelled(chamfered("parallelogram", 3.4), 2.04)
        assertTrue(actual > 0.0)
        assertNear(expected.openChamferVolume(3.4, 3.4 * SHARE, 2.04), actual)
    }

    @Test
    fun aTrianglesLargerChamferShellsOpenAtTheTopAsItsWallsThicken() {
        val body = chamfered("triangle", 1.6)
        val expected = MatrixSweep("triangle", MatrixSweep.SHAPES.getValue("triangle"))
        val volumes = listOf(0.84, 0.96, 1.08, 1.2).map { walls ->
            shelled(body, walls).also { assertNear(expected.openChamferVolume(1.6, 1.6 * SHARE, walls), it) }
        }
        val (a, b, c, d) = volumes
        val third = d - 3 * c + 3 * b - a
        assertTrue(abs(third) <= SMOOTH, "volumes $volumes, third difference $third")
    }

    private companion object {
        const val SHARE = 1.5

        /** The largest third difference of the volumes, in cubic millimetres, of walls a smooth run allows. */
        const val SMOOTH = 0.5
    }
}
