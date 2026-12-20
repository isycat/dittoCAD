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

/**
 * A prism's top rim chamfered by half again its uprights' radius, eased down to that radius at each corner, where the
 * chamfer becomes a cone whose point lies on the top (regression case 638). Shelled opened at the top, the walls move in
 * and the cone's point sinks below the top; at a sharp corner the two eased bands either side then close off the top,
 * and the chamfers beside them come to meet, on a parallelogram's corner all four at one point. The corners there lie
 * where two faces that meet smoothly touch once both are moved in, which steps towards them do not settle on, and the
 * shells were refused. On the triangle, walls past that are held to the run of the volumes of thinner ones, which built
 * before: as the walls thicken by equal steps, the shell's volume changes smoothly, its third difference far under a
 * millimetre cubed.
 */
class EasedChamferOpenTopTest {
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
    fun aParallelogramsEasedChamferShellsOpenAtTheTopWhereFourFacesComeToOnePoint() {
        assertTrue(shelled(chamfered("parallelogram", 3.4), 2.04) > 0.0)
    }

    @Test
    fun aTrianglesEasedChamferShellsOpenAtTheTopOnceItsCornersPointsSinkBelowIt() {
        val body = chamfered("triangle", 1.6)
        val volumes = listOf(0.84, 0.96, 1.08, 1.2).map { shelled(body, it) }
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
