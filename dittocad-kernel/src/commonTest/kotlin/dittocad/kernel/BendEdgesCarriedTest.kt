package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A top moved out and in carries the bend it leaves smoothly, however a file writes the two and the edge between them:
 * each case is a way a 3D printer toolhead's B-spline network writes its rounds that a move refused.
 */
class BendEdgesCarriedTest {
    /**
     * The edge with the bend written off the line of the bend's parameters it runs along, bowed out across it and down
     * off the top by a little, as a file's writer may leave it: its ends on that line, its middle as far off it as it is
     * loose.
     */
    @Test
    fun anEdgeWrittenLooselyOffItsLineOfTheBendIsReadOnIt() = movesBothWays(
        BendNetwork(
            edgeWith = { from, to ->
                // A cubic's middle control points pushed by four thirds of how far its middle goes.
                val push = Vec3(OUT, 0.0, -DOWN) * (4.0 / 3.0)
                val points = listOf(from, from + (to - from) / 3.0 + push, from + (to - from) * (2.0 / 3.0) + push, to)
                BSplineCurve(3, List(4) { 0.0 } + List(4) { 1.0 }, points) to (0.0 to 1.0)
            },
        ).body,
    )

    private fun movesBothWays(body: Body) {
        val found = BodyCheck.findings(body)
        assertTrue(found.size <= FILE_FINDINGS, "the network is as sound as a file's: ${found.map { it.message }}")
        listOf(MOVE, -MOVE).forEach { by ->
            val moved = Shells.moveFace(body, BendNetwork.TOP, by).orThrow()
            assertTrue(BodyCheck.findings(moved).size <= found.size, "moved $by: the checks find no more than in the network")
            assertTrue((moved.properties.volume - body.properties.volume) * by > 0.0, "moved $by: the top goes")
        }
    }

    private companion object {
        const val MOVE = 0.05

        /** How far the loose edge's middle lies out across the bend and down off the top: microns, as a file's. */
        const val OUT = 1e-2
        const val DOWN = 3e-3

        /** The checks may find a loose edge's stray, as in a file's solid, and nothing else. */
        const val FILE_FINDINGS = 2
    }
}
