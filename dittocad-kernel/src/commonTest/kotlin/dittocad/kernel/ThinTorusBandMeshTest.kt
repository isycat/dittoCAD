package dittocad.kernel

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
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
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A thin quarter-round band, a fillet's torus a fifth of a millimetre round on a ring over eleven across, between its
 * two closed circles, as a file has it, meshes at an export's medium fineness: refining it never reaches a triangle an
 * earlier point put in had already replaced (RC buggy front suspension, opening and print meshing, 2026-12-03).
 */
class ThinTorusBandMeshTest {
    private val torus = Torus(
        Frame(Vec3(0.0, 2.3, 0.0), Vec3(0.0, 0.0, 1.0), Vec3(1.0, 0.0, 0.0)),
        5.55,
        0.2,
        -2.356194490192347,
    )

    private fun ring(circle: Circle, at: Vec3): Loop {
        val vertex = Vertex(at)
        return Loop(listOf(Coedge(Edge(circle, PI, 3 * PI, vertex, vertex), true)))
    }

    private val band = Face(
        torus,
        true,
        listOf(
            ring(
                Circle(
                    Frame(
                        Vec3(0.0, 2.3, 0.0),
                        Vec3(-0.8695652173913042, 0.0, 0.4938181170261111),
                        Vec3(0.4938181170261111, -0.0, 0.8695652173913042),
                    ),
                    5.75,
                ),
                Vec3(5.0, 2.3, -2.83945417290014),
            ),
            ring(
                Circle(
                    Frame(
                        Vec3(0.0, 2.5, 0.0),
                        Vec3(-0.8695652173913042, 0.0, 0.4938181170261111),
                        Vec3(-0.4938181170261111, -0.0, -0.8695652173913042),
                    ),
                    5.55,
                ),
                Vec3(4.82608695652174, 2.5, -2.74069054949492),
            ),
        ),
        FaceName("band"),
    )

    @Test
    fun aThinTorusBandMeshesAtAnExportsFineness() {
        val turn = 15.0 * PI / 180.0
        val outcome = Tessellator(0.01, turn, longestSide = Double.POSITIVE_INFINITY, normalTurn = turn).mesh(Body(listOf(band)))
        assertTrue(outcome is Outcome.Done, "meshed: $outcome")
        assertTrue(outcome.value.faces.single().triangles.isNotEmpty(), "with triangles")
    }
}
