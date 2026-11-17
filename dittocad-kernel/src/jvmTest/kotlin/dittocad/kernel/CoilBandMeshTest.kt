package dittocad.kernel

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A band round a spring's wire, bounded by a ring at each end, meshes. A file's spring of many turns of wire, once a
 * pocket was cut into its end, was such a band, and its mesh was refused after 49,948 points: the cut that opens the
 * band ran along the wire round the coil turn after turn and was taken for straight, the middle of a piece falling
 * back on the wire a whole number of turns on. The band here is made up: a wire of [WIRE] wound [TURNS] times at
 * [COIL] about y.
 */
class CoilBandMeshTest {
    private val around = cubicKnots(ROUND)
    private val along = cubicKnots(TURNS * A_TURN - DEGREE + 1)

    /** The net of the wire's skin: [ROUND] points round it, the first again last, at each of [A_TURN] stations a turn. */
    private val net: List<List<Vec3>> = (0..ROUND + DEGREE - 1).map { i ->
        val about = 2 * PI * (i % (ROUND + DEGREE - 1)) / (ROUND + DEGREE - 1)
        (0..TURNS * A_TURN).map { j ->
            val turned = 2 * PI * j / A_TURN
            val out = Vec3(cos(turned), 0.0, sin(turned))
            val ahead = Vec3(-COIL * sin(turned), PITCH / (2 * PI), COIL * cos(turned)).normalized()
            out * COIL + Vec3.Y * (PITCH * j / A_TURN) + (out * cos(about) + (ahead cross out) * sin(about)) * WIRE
        }
    }

    private val band: Face = run {
        val surface = BSplineSurface(DEGREE, DEGREE, around, along, net)
        val half = ROUND / 2.0
        val rings = listOf(0, TURNS * A_TURN).map { end ->
            val ring = BSplineCurve(DEGREE, around, net.map { it[end] })
            val (seam, across) = Vertex(ring.point(0.0)) to Vertex(ring.point(half))
            listOf(Edge(ring, 0.0, half, seam, across), Edge(ring, half, ROUND.toDouble(), across, seam))
        }
        val loops = listOf(
            Loop(rings[0].map { Coedge(it, true) }),
            Loop(rings[1].reversed().map { Coedge(it, false) }),
        )
        Face(surface, true, loops, FaceName("band"))
    }

    @Test
    fun aBandRoundACoiledWireMeshes() {
        val mesh = Tessellator(CHORD).mesh(Body(listOf(band)))
        assertTrue(mesh is Outcome.Done, "meshed: ${(mesh as? Outcome.Failed)?.failure?.message}")
    }

    private companion object {
        const val CHORD = 0.02
        const val DEGREE = 3
        const val ROUND = 7
        const val A_TURN = 9
        const val TURNS = 12
        const val COIL = 6.0
        const val WIRE = 0.5
        const val PITCH = 2.0
    }
}
