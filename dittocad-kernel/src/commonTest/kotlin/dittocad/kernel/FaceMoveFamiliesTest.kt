package dittocad.kernel

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The generated face drags ([FaceMoveFamilies]), family by family, each held to its answer. What still does not come out
 * right is listed here by kind, family and cause, and the list only shrinks: a drag that goes wrong anew fails, and so
 * does one listed that comes out right, so it is taken off. A refusal on the list is a gap, never a pass. The sweep's
 * size is its count of drags, held here; nothing is timed.
 */
class FaceMoveFamiliesTest {
    private fun swept(drags: List<FaceMoveFamilies.Drag>) = FaceMoveFamilies().also { it.run(drags) }

    @Test
    fun outlinesKnowTheirAreaAndWhereTheyChange() {
        val square = FaceMoveOutlines(FaceMoveFamilies.OUTLINES.getValue("square"), List(4) { -FaceMoveFamilies.LEAN })
        val inset = kotlin.math.tan(FaceMoveFamilies.LEAN)
        assertNear(400.0, square.area(0.0))
        assertNear((20 - 2 * inset * 3) * (20 - 2 * inset * 3), square.area(3.0), what = "inset by the lean each side")
        assertNear(10 / inset, square.changes().single(), what = "the square closes to its middle")
        val swept = (0..1000).sumOf { (20 - 2 * inset * it / 100.0).let { side -> side * side } } / 100.0
        assertNear(swept, square.swept(0.0, 10.0) + (400.0 + square.area(10.0)) / 200.0, 1e-4, "summed in thin slices")
    }

    @Test
    fun leaningWalls() {
        val sweep = swept(FaceMoveFamilies.leaningWalls())
        assertEquals(LEANING, sweep.table())
        assertEquals(LEANING_DRAGS, sweep.tried, "the drags tried")
    }

    @Test
    fun blendsRidingAlong() {
        val sweep = swept(FaceMoveFamilies.blendsRidingAlong())
        assertEquals(BLENDS, sweep.table())
        assertEquals(BLEND_DRAGS, sweep.tried, "the drags tried")
    }

    @Test
    fun curvedWalls() {
        val sweep = swept(FaceMoveFamilies.curvedWalls())
        assertEquals(CURVED, sweep.table())
        assertEquals(CURVED_DRAGS, sweep.tried, "the drags tried")
    }

    @Test
    fun farFaces() {
        val sweep = swept(FaceMoveFamilies.farFaces())
        assertEquals(FAR, sweep.table())
        assertEquals(FAR_DRAGS, sweep.tried, "the drags tried")
    }

    @Test
    fun builtAgain() {
        val sweep = swept(FaceMoveRebuilt.drags())
        assertEquals(REBUILT, sweep.table())
        assertEquals(REBUILT_DRAGS, sweep.tried, "the drags tried")
    }

    private companion object {
        /**
         * An U whose one wall leans in, dragged up to where that wall reaches the notch: the top lies where it was sent,
         * but not under its own name. Dragged far past every change of shape with leans of both signs, its outline crosses
         * itself and the drag is refused.
         */
        val LEANING = listOf(
            "misplaced 1 | leaning walls | the face dragged is not where it was sent | e.g. leaning walls: U -0000000, by 19.8564",
            "refused 1 | leaning walls | an offset that closes faces up or turns them inside out is not built yet: with its faces " +
                "moved, the boundary of prism.top crosses itself | e.g. leaning walls: U --0-+00+, by 96.9615",
        )
        const val LEANING_DRAGS = 209
        val BLENDS = emptyList<String>()
        const val BLEND_DRAGS = 50

        /** A cone's top pushed down onto its foot leaves a solid of no volume, where no solid holds the face. */
        val CURVED = listOf("made where no solid holds the face 2 | curved walls | volume 0 | e.g. curved walls: narrowing cone, by -10")
        const val CURVED_DRAGS = 17
        val FAR = emptyList<String>()
        const val FAR_DRAGS = 10

        /**
         * A leaning square's top pushed down under its rounded rim leaves an edge off its corner. Round faces offset beside
         * a fillet or chamfer give another solid than the one built again with the fillet's radius or the chamfer's size kept.
         */
        val REBUILT = listOf(
            "unsound 1 | built again | an edge's start vertex is off its curve | e.g. built again: square, walls leaning in, rim filleted: top down, by -2",
            "wrong volume 1 | built again | volume 4980.6222, answer 4973.3547 | " +
                "e.g. built again: stepped shaft, shoulder filleted, end chamfered: small diameter down, offset -0.5",
            "wrong volume 1 | built again | volume 5427.5531, answer 5443.9313 | " +
                "e.g. built again: stepped shaft, shoulder filleted, end chamfered: small diameter up, offset 0.5",
            "wrong volume 1 | built again | volume 7857.6957, answer 7843.0349 | " +
                "e.g. built again: round boss, foot filleted, rim chamfered: boss narrower, offset -1",
            "wrong volume 1 | built again | volume 8392.0815, answer 8450.7246 | " +
                "e.g. built again: round boss, foot filleted, rim chamfered: boss wider, offset 1",
            "wrong volume 1 | built again | volume 8967.6236, answer 8932.8043 | e.g. built again: countersunk hole: hole wider, offset -1",
            "wrong volume 1 | built again | volume 9298.538, answer 9349.0653 | e.g. built again: countersunk hole: hole narrower, offset 1",
        )
        const val REBUILT_DRAGS = 45
    }
}
