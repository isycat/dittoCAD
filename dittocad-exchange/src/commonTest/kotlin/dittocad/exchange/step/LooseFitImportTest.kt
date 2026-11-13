package dittocad.exchange.step

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val MAIN = 10.0
private const val BRANCH = 4.0
private const val HEIGHT = 40.0
private const val CHORDS = 64

/**
 * A file whose edge where two crossed cylinders meet is fitted some thousandths of a millimetre off them, as NIST's
 * CTC-01 writes its own, within the accuracy the file states: read, the edge lies on both, and the solid and what is
 * made of it pass their checks at the model's resolution.
 */
class LooseFitImportTest {
    private val exact: Body = Booleans.union(
        Solids.cylinder(MAIN, HEIGHT, "main").orThrow(),
        Solids.cylinder(BRANCH, 2 * MAIN, "branch", Frame(Vec3(0.0, 0.0, HEIGHT / 2), Vec3.Y, Vec3.Z)).orThrow(),
    ).orThrow()

    /** [exact] with each edge where the cylinders meet a chain of chords through points of it, as a writer fits it. */
    private val written: String = run {
        val joints = exact.edges.filter { edge -> exact.faces.filter { edge in it.edges }.count { it.surface is Cylinder } == 2 }
        val chords = joints.associateWith { joint ->
            val points = (0..CHORDS).map { joint.curve.point(joint.start + (joint.end - joint.start) * it / CHORDS) }
            Edge(
                BSplineCurve(
                    1,
                    listOf(0.0) + (0..CHORDS).map {
                        it.toDouble() / CHORDS
                    } + 1.0,
                    points,
                ),
                0.0,
                1.0,
                joint.startVertex,
                joint.endVertex,
            )
        }
        val loose = Body(
            exact.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.map { use -> chords[use.edge]?.let { Coedge(it, use.forward) } ?: use })
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            },
        )
        assertTrue(joints.isNotEmpty() && loose.fit > LOOSEST_FIT, "the file's edge strays ${loose.fit} mm from its faces")
        StepExport.write("pipe", listOf(StepSolid("pipe", loose)), "2026-11-13T00:00:00")
    }

    @Test
    fun aLooseEdgeIsReadOnItsFacesAndWhatIsMadeOfItPassesItsCheck() {
        val solid = StepImport.read(written).single()
        assertTrue(solid.findings.isEmpty(), "read, the solid passes its check: ${solid.findings.map { it.said }}")
        assertTrue(solid.body.fit <= Tolerance.DEFAULT.linear, "its edges lie on their faces, ${solid.body.fit} mm off")
        val top = solid.body.edges.single { edge -> (edge.curve as? Circle)?.let { it.frame.origin.z == HEIGHT } == true }
        assertIs<Outcome.Done<Body>>(Blends.fillet(solid.body, listOf(top), 1.0, "round"), "a fillet on it passes its check")
    }
}
