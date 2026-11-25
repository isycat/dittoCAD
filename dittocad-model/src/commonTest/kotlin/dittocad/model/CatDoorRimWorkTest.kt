package dittocad.model

import dittocad.kernel.geometry.TracingWork
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Evaluator
import dittocad.model.files.CAT_DOOR_HANDLE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Both of the cat door handle's rims filleted a little over half the wall's width, a basic action that must rebuild at
 * once: the searches for where the fillets' tubes meet the walls and each other look only where both faces are, not
 * across the whole of the boxes the faces share. Counted in cells looked at, never in time.
 */
class CatDoorRimWorkTest {
    private val part = DocumentFormat.decode(CAT_DOOR_HANDLE).parts.single()

    @Test
    fun bothRimsFilletedLookOnlyWhereTheFacesAre() {
        val blend = part.feature(RIM).definition as BlendFeature
        val chosen = blend.copy(size = "1.01 mm", shape = BlendShape.FILLET)
        val features = part.features.map { if (it.id == RIM) it.copy(definition = chosen) else it }
        val before = TracingWork.cells
        val evaluation = Evaluator().evaluate(part.copy(features = features))
        val cells = TracingWork.cells - before
        assertEquals(emptyList(), evaluation.problems.map { it.toString() })
        assertTrue(cells <= MOST_CELLS, "both rims' fillets looked at $cells cells")
    }

    private companion object {
        val RIM = FeatureId("F11")

        /** Searching the boxes the faces share, the two fillets looked at about 322 000 cells; only where the faces are, 167 000. */
        const val MOST_CELLS = 200_000L
    }
}
