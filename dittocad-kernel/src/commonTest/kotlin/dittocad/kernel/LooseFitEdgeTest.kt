package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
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
import dittocad.kernel.topology.withEdgesOnTheirFaces
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val MAIN = 10.0
private const val BRANCH = 4.0
private const val HEIGHT = 40.0
private const val CHORDS = 64

/** The side of a plate the pipe stands on, wide enough that its corners lie clear of it. */
private const val PLATE = 60.0

/** As far off its faces as NIST's CTC-01 has its edges, beyond what a solid of the model's resolution may stray. */
private const val FILE_FIT = 0.02

/**
 * A pipe with a branch let into its side, the edge where the two cylinders meet written as a writer fits it: a chain of
 * chords some thousandths of a millimetre off both faces at its middles, as NIST's CTC-01 writes the edges where its
 * crossed cylinders meet. Read as written, every fillet or Boolean on it fails its own check; laid on the curve where
 * the cylinders meet, it is the pipe it stands for.
 */
class LooseFitEdgeTest {
    private val exact: Body = Booleans.union(
        Solids.cylinder(MAIN, HEIGHT, "main").orThrow(),
        Solids.cylinder(BRANCH, 2 * MAIN, "branch", Frame(Vec3(0.0, 0.0, HEIGHT / 2), Vec3.Y, Vec3.Z)).orThrow(),
    ).orThrow()

    private val loose: Body = chorded(exact)

    /** [exact] with each edge on both cylinders, where they meet, a chain of chords through points of it. */
    private fun chorded(exact: Body): Body {
        val joints = exact.edges.filter { edge ->
            exact.faces.filter { edge in it.edges }.map { it.surface }.let { on -> on.size == 2 && on.all { it is Cylinder } }
        }
        assertTrue(joints.isNotEmpty(), "the cylinders meet along an edge")
        val chords = joints.associateWith { joint ->
            val points = (0..CHORDS).map { joint.curve.point(joint.start + (joint.end - joint.start) * it / CHORDS) }
            val knots = listOf(0.0) + (0..CHORDS).map { it.toDouble() / CHORDS } + 1.0
            Edge(BSplineCurve(1, knots, points), 0.0, 1.0, joint.startVertex, joint.endVertex)
        }
        return Body(
            exact.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.map { use -> chords[use.edge]?.let { Coedge(it, use.forward) } ?: use })
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            },
        )
    }

    @Test
    fun readAsWrittenItFailsItsCheck() {
        assertTrue(loose.fit > LOOSEST_FIT && loose.fit < FILE_FIT, "the chords stray ${loose.fit} mm, as a file's fit does")
        assertTrue(BodyCheck.findings(loose).isNotEmpty(), "read as written, the solid fails its check")
    }

    @Test
    fun anEditAwayFromTheJointCarriesItOverAsItWas() {
        val plate = Solids.box(Vec3(PLATE, PLATE, PLATE / 4), "plate", Frame.WORLD.copy(origin = Vec3(-PLATE / 2, -PLATE / 2, -PLATE / 4)))
        val stood = chorded(Booleans.union(exact, plate.orThrow()).orThrow())
        val upright = stood.edges.first { edge -> abs(edge.startVertex.position.z - edge.endVertex.position.z) == PLATE / 4 }
        // The fillet fails for nothing it made (report 405).
        val round = assertIs<Outcome.Done<Body>>(Blends.fillet(stood, listOf(upright), 1.0, "round"), "a fillet away from it").value
        assertTrue(BodyCheck.findings(round).isNotEmpty(), "the fillet's solid still holds the joint as it was read")
    }

    @Test
    fun anEditMadeWellOfAFaceTheJointLiesOnLeavesItAsItWas() {
        val round = assertIs<Outcome.Done<Body>>(Blends.fillet(loose, listOf(top(loose)), 1.0, "round"), "a fillet beside it").value
        assertTrue(BodyCheck.findingsSince(round, listOf(loose), Tolerance.DEFAULT).isEmpty(), "the fillet adds no finding")
        assertEquals(loose.fit, round.fit, "and the joint lies as the file wrote it")
    }

    @Test
    fun laidOnTheCylindersItIsThePipeItStandsFor() {
        val laid = loose.withEdgesOnTheirFaces(Tolerance.DEFAULT)
        assertTrue(laid.fit <= Tolerance.DEFAULT.linear, "the edge lies on both cylinders, ${laid.fit} mm off")
        assertTrue(BodyCheck.findings(laid).isEmpty(), "the solid passes its check")
        val (volume, wanted) = laid.properties.volume to exact.properties.volume
        assertTrue(abs(volume - wanted) <= wanted * 1e-9, "the pipe holds $volume, as the exact one holds $wanted")
        assertIs<Outcome.Done<Body>>(Blends.fillet(laid, listOf(top(laid)), 1.0, "round"), "a fillet on it passes its check")
        val cut = Solids.box(Vec3(30.0, 6.0, 6.0), "cut", Frame.WORLD.copy(origin = Vec3(-15.0, 0.0, HEIGHT / 2 - 3.0))).orThrow()
        assertIs<Outcome.Done<Body>>(Booleans.subtract(laid, cut), "and so does a cut through the joint")
    }

    /** The circle round the top of the main cylinder. */
    private fun top(body: Body): Edge = body.edges.single { edge -> (edge.curve as? Circle)?.let { it.frame.origin.z == HEIGHT } == true }
}
