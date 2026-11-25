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
        val patchesBefore = TracingWork.patches
        val followedBefore = TracingWork.followedMeetings
        val unfollowedBefore = TracingWork.unfollowed
        val evaluation = Evaluator().evaluate(part.copy(features = features))
        val cells = TracingWork.cells - before
        val patches = TracingWork.patches - patchesBefore
        val followed = TracingWork.followedMeetings - followedBefore
        val unfollowed = TracingWork.unfollowed - unfollowedBefore
        assertEquals(emptyList(), evaluation.problems.map { it.toString() })
        assertTrue(cells <= MOST_CELLS, "both rims' fillets looked at $cells cells")
        assertTrue(patches <= MOST_PATCHES, "both rims' fillets halved $patches patches")
        assertTrue(followed >= LEAST_FOLLOWED, "only $followed meetings followed from their stops, $unfollowed searched")
        assertTrue(unfollowed <= MOST_UNFOLLOWED, "$unfollowed meetings searched, not followed from their stops")
    }

    private companion object {
        val RIM = FeatureId("F11")

        /**
         * Searching the boxes the faces share, the two fillets looked at about 322 000 cells; only where the faces are,
         * 167 000; following the meetings from their stops, about 104 000, all in the few meetings of the two fillets'
         * tubes crossing too shallowly to follow; finding those tubes' loops on their equators, about 15 000.
         */
        const val MOST_CELLS = 20_000L

        /** Patches halved ruling out loops in the followed meetings: about 2 500. */
        const val MOST_PATCHES = 3_000L

        /** All of about 50 meetings are followed from their stops, the fillets' tubes crossing each other shallowly too. */
        const val LEAST_FOLLOWED = 50L
        const val MOST_UNFOLLOWED = 0L
    }
}
