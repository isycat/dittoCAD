package dittocad.model

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.model.document.DocumentFormat
import dittocad.model.evaluation.Evaluator
import dittocad.model.files.CAT_DOOR_HANDLE
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A small chamfer round both rims of a shelled, filleted box builds and is drawn whole: where the rims' straight runs
 * meet their curved ends, every face it made meshes, as the window meshes it.
 */
class CatDoorChamferTest {
    @Test
    fun rimChamferAfterShellAndFilletsBuildsAndMeshes() {
        val evaluation = Evaluator().evaluate(DocumentFormat.decode(CAT_DOOR_HANDLE).parts.single())
        assertEquals(emptyList(), evaluation.problems)
        val refused = evaluation.bodies.values.flatMap { body ->
            body.faces.mapNotNull { face ->
                val mesh = Tessellator(CHORD).mesh(Body(listOf(face)))
                (mesh as? Outcome.Failed)?.let { "${face.name}: ${it.failure.said}" }
            }
        }
        assertEquals(emptyList(), refused, "every face is drawn")
    }

    private companion object {
        // The window's chord tolerance.
        const val CHORD = 0.02
    }
}
