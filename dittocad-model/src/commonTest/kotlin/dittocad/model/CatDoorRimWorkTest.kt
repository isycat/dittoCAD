package dittocad.model

import dittocad.kernel.geometry.CurveContactWork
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

    /**
     * Past half the wall the inner rim's fillet passes the cavity's bottom round, its ball grazing the round's tube at one
     * point at each of two corners: both meetings are shown to share that point alone from the tubes' spines. The
     * cutters' sides start on the faces the blends rest on, crossing them at a clear angle along that edge, and are
     * followed from the edge's ends. No meeting is searched in cells.
     */
    @Test
    fun bothRimsFilletedPastHalfTheWallSearchNoCells() = assertNoCellsSearched(BlendShape.FILLET)

    @Test
    fun bothRimsChamferedJustPastHalfTheWallFollowTheirShallowCrossings() = assertNoCellsSearched(BlendShape.CHAMFER, "1.01 mm")

    /** Both rims chamfered past half the wall: the chamfers' faces and the cutters' sides cross the faces they start on. */
    @Test
    fun bothRimsChamferedPastHalfTheWallSearchNoCells() = assertNoCellsSearched(BlendShape.CHAMFER)

    /**
     * Both rims filleted at 2.5 mm, and the result checked: the check asks whether points lie in faces bounded by the
     * fillets' traced edges, each along a scan of its own, as a torus's plane through its axis at the point's angle round.
     * A traced edge is asked only where a scan's plane may cross it, not for its extremes along each scan's normal.
     */
    @Test
    fun bothRimsFilletedScanTheirTracedEdgesOnlyWhereTheScansCross() {
        val blend = part.feature(RIM).definition as BlendFeature
        val chosen = blend.copy(size = "2.5 mm", shape = BlendShape.FILLET)
        val features = part.features.map { if (it.id == RIM) it.copy(definition = chosen) else it }
        val before = TracingWork.curvePoints
        val evaluation = Evaluator().evaluate(part.copy(features = features))
        val points = TracingWork.curvePoints - before
        assertEquals(emptyList(), evaluation.problems.map { it.toString() })
        assertTrue(points <= MOST_CURVE_POINTS, "both rims' fillets found $points points of traced curves")
    }

    /**
     * Both rims chamfered at 1.6 mm: where each chamfer's cut meets a flat face is asked only along the stretches of it
     * that may come near the face, told from boxes about its edge grown by the chamfer's distance, not at every place
     * along it, each a foot solved for.
     */
    @Test
    fun bothRimsChamferedAskTheirCutsOnlyNearTheFacesTheyMeet() {
        val blend = part.feature(RIM).definition as BlendFeature
        val chosen = blend.copy(size = "1.6 mm", shape = BlendShape.CHAMFER)
        val features = part.features.map { if (it.id == RIM) it.copy(definition = chosen) else it }
        val before = CurveContactWork.distances
        val evaluation = Evaluator().evaluate(part.copy(features = features))
        val asked = CurveContactWork.distances - before
        assertEquals(emptyList(), evaluation.problems.map { it.toString() })
        assertTrue(asked <= MOST_CONTACT_DISTANCES, "both rims' chamfers asked $asked points their distances from faces they may meet")
    }

    private fun assertNoCellsSearched(shape: BlendShape, size: String = "1.6 mm") {
        val blend = part.feature(RIM).definition as BlendFeature
        val chosen = blend.copy(size = size, shape = shape)
        val features = part.features.map { if (it.id == RIM) it.copy(definition = chosen) else it }
        val before = TracingWork.cells
        val unfollowedBefore = TracingWork.unfollowed
        val evaluation = Evaluator().evaluate(part.copy(features = features))
        val cells = TracingWork.cells - before
        val unfollowed = TracingWork.unfollowed - unfollowedBefore
        assertEquals(emptyList(), evaluation.problems.map { it.toString() })
        assertTrue(cells <= MOST_CELLS, "both rims' blends looked at $cells cells")
        assertTrue(unfollowed <= MOST_UNFOLLOWED, "$unfollowed meetings searched, not followed from their stops")
    }

    private companion object {
        val RIM = FeatureId("F11")

        /**
         * Searching the boxes the faces share, the two fillets looked at about 322 000 cells; only where the faces are,
         * 167 000; following the meetings from their stops, about 104 000, all in the few meetings of the two fillets'
         * tubes crossing too shallowly to follow; finding those tubes' loops on their equators, about 15 000; following
         * the cutters' sides along the faces they start on, none. At 1.6 mm the fillets took about 40 000 with their
         * grazing meetings searched, 13 812 with those shown from the spines, the chamfers 24 792; now none.
         */
        const val MOST_CELLS = 0L

        /** Patches halved ruling out loops in the followed meetings: about 2 500. */
        const val MOST_PATCHES = 3_000L

        /** All of about 50 meetings are followed from their stops, the fillets' tubes crossing each other shallowly too. */
        const val LEAST_FOLLOWED = 50L
        const val MOST_UNFOLLOWED = 0L

        /**
         * Points of traced curves found filleting both rims at 2.5 mm: about 852 000 with each scan asking an edge's
         * extremes along its normal over the whole branch the edge lies on, about 508 000 asking only where it may cross.
         */
        const val MOST_CURVE_POINTS = 600_000L

        /**
         * Points asked their distances from faces they may meet chamfering both rims at 1.6 mm: about 77 600 with each
         * chamfer's cut asked at every place sampled along it, about 24 500 asked only where its edge's box, grown by the
         * chamfer's distance, comes near the face.
         */
        const val MOST_CONTACT_DISTANCES = 30_000L
    }
}
