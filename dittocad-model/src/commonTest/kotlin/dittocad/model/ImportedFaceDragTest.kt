package dittocad.model

import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceReference
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A drag of a flat face of a solid read from a file computes the solid's feature anew at each step, its face locations
 * carried one after another from the solid as read. Each step starts from the solid as read the step before, not one
 * made anew, so what was worked out of it, and of the faces carried before the one dragged, is kept: a step carries the
 * dragged face alone (a Voron toolhead's flat face: a step on a solid made anew took two to three times as long).
 */
class ImportedFaceDragTest {
    private val blockFile = StepExport.write(
        "block",
        listOf(StepSolid("block", Solids.box(Vec3(34.0, 20.0, 10.0), "block", Frame.WORLD).orThrow())),
        "",
    )

    private val imported: Pair<Part, dittocad.model.document.FeatureId> =
        Part().adding("Block", ImportedFeature("block.step", PackedText.of(blockFile)))

    /** The name of the block's flat face whose outward normal is [out]. */
    private fun faceFacing(out: Vec3): FaceReference {
        val body = Evaluator().evaluate(imported.first).bodies.values.single()
        val face = body.faces.single { face ->
            face.surface is Plane && (face.normalAt(face.edges.first().midpoint) dot out) > 1.0 - 1e-9
        }
        return FaceReference(face.name.value)
    }

    private fun located(vararg locations: FaceLocation): Part =
        imported.first.updating(imported.second) { it.copy(faceLocations = locations.toList()) }

    /** The moves begun by evaluating [next] on an evaluator that evaluated [first] last, as one drag step after another. */
    private fun begunBy(first: Part, next: Part): Long {
        val evaluator = Evaluator()
        evaluator.evaluate(first)
        val before = MoveWork.begun
        val evaluation = evaluator.evaluate(next)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        return MoveWork.begun - before
    }

    @Test
    fun aDragStepOfOneFaceOfASolidReadFromAFileCarriesThatFaceAlone() {
        val top = faceFacing(Vec3(0.0, 0.0, 1.0))
        val side = faceFacing(Vec3(1.0, 0.0, 0.0))
        val up = { mm: Int -> FaceLocation(top, listOf("0 mm", "0 mm", "$mm mm")) }
        val out = FaceLocation(side, listOf("2 mm", "0 mm", "0 mm"))
        val alone = begunBy(located(up(1)), located(up(2)))
        assertTrue(alone > 0, "the top carried at the step")
        assertEquals(alone, begunBy(located(out, up(1)), located(out, up(2))), "the side, carried before, carried again at the step")
    }
}
