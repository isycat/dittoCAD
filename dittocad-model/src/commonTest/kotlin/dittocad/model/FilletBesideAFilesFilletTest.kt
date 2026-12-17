package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Two faces of a file's solid that meet both across a fillet the file made and along a sharp edge elsewhere: the file's
 * Fillet holds its round, and a Fillet picked later on the sharp edge rounds that edge, as the file's does not.
 */
class FilletBesideAFilesFilletTest {
    /** A 40 by 30 by 20 mm block with a 10 mm notch across the middle of its top front edge, the edge's left piece rounded. */
    private fun notchedAndRounded(): Body {
        val block = Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow()
        val notch = Solids.box(Vec3(10.0, 6.0, 5.0), "notch", Frame(Vec3(15.0, -1.0, 16.0), Vec3.X, Vec3.Y)).orThrow()
        val notched = Booleans.subtract(block, notch).orThrow()
        val left = notched.edges.single { edge ->
            notched.facesOn(edge).all(::topOrFront) && edge.midpoint.x < 15.0
        }
        return Blends.fillet(notched, listOf(left), RADIUS, "round").orThrow()
    }

    private fun topOrFront(face: Face): Boolean = (face.surface as? Plane)?.let { plane ->
        val normal = face.normalAt(face.edges.first().midpoint)
        (abs(normal.z - 1.0) <= 1e-9 && abs(plane.signedDistance(Vec3(0.0, 0.0, 20.0))) <= 1e-9) ||
            (abs(normal.y + 1.0) <= 1e-9 && abs(plane.signedDistance(Vec3.ZERO)) <= 1e-9)
    } ?: false

    private fun volumeOf(part: Part): Double {
        val evaluation = Evaluator().evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        return evaluation.solids.values.single().properties.volume
    }

    @Test
    fun aFilletPickedOnTheSharpEdgeRoundsIt() {
        val step = StepExport.write("block", listOf(StepSolid("block", notchedAndRounded())), "")
        val read = StepDocuments.read(step, "block.step", asDocument = false).document.parts.single()
        assertEquals(1, read.features.count { it.definition is BlendFeature }, "the file's fillet is a row as the file is read")
        val body = Evaluator().evaluate(read).solids.values.single()
        val (top, front) = body.faces.filter(::topOrFront).sortedBy { it.normalAt(it.edges.first().midpoint).y }.map { it.name.value }
        assertEquals(1, body.edges.count { edge -> body.facesOn(edge).map { it.name.value }.toSet() == setOf(top, front) })
        val edge = EdgeReference(FaceReference(front), FaceReference(top))
        val picked = read.adding("picked", BlendFeature(listOf(edge), "$RADIUS mm")).first
        // The right piece of the edge, 15 mm long, rounded: a round's section takes r² (1 - π/4) along it.
        val taken = RADIUS * RADIUS * (1 - PI / 4) * 15.0
        assertEquals(volumeOf(read) - taken, volumeOf(picked), 1e-6 * volumeOf(read))
    }

    private companion object {
        const val RADIUS = 2.0
    }
}
