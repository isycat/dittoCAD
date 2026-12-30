package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.DraftBoolean
import dittocad.kernel.construct.DraftBooleanWork
import dittocad.kernel.construct.DraftCarriedWork
import dittocad.kernel.construct.NO_PIVOT_LINE
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.roundsCarried
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.EdgesNearEditWork
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Counted work and exact-refusal checks for fast draft refusals and scoped draft helpers:
 * - [Body.roundsCarried] inspects only faces touching the drafted frontier (identical work beside 10 vs 1,000 unrelated
 *   cylinders), while still carrying multi-hop rounded uprights between drafted sides.
 * - Missing-neutral-pivot refusals (`NO_PIVOT_LINE`, etc.) fail immediately without running `WallsRunOn`,
 *   `withFilletsLaidBack`, `DraftBoolean`, or `laidBeside` on loose-edged bodies.
 * - [DraftBoolean.draftedOrNull] memoizes `BodyCheck.wholeSince` per candidate body inside `dispatch`, cutting
 *   duplicate whole-body checks from 2-3x to 1x on planar and coaxial drafts.
 */
class RefusedDraftFastWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun unrelatedCylinders(count: Int) = (1..count).flatMap { i ->
        val at = Vec3(OFFSET + (i % ROW) * STEP, (i / ROW) * STEP, 0.0)
        Solids.cylinder(FAR_RADIUS, FAR_HEIGHT, "c$i", Frame(at, Vec3.X, Vec3.Y), fit).orThrow().faces
    }

    @Test
    fun roundsCarriedScalesIndependentlyOfUnrelatedCylindersAndCarriesRoundedUpright() {
        val block = box(BLOCK_SIZE, BLOCK_SIZE, BLOCK_SIZE, name = "b")
        val vertical = block.edges.first { it.curve is Line && it.midpoint.x == BLOCK_SIZE && it.midpoint.y == BLOCK_SIZE }
        val rounded = Blends.fillet(block, listOf(vertical), FILLET_RADIUS, "r", fit).orThrow()
        val upright = rounded.faces.single { it.surface is Cylinder }.name
        val sides = setOf(FaceName("b.side1"), FaceName("b.side2"))

        val checked = listOf(SMALL_COUNT, LARGE_COUNT).map { count ->
            val body = Body(rounded.faces + unrelatedCylinders(count))
            body.facesOf
            val before = DraftCarriedWork.facesChecked
            val carried = body.roundsCarried(sides, Vec3.Z, fit)
            val delta = DraftCarriedWork.facesChecked - before
            assertEquals(setOf(upright), carried)
            delta
        }
        assertEquals(checked.first(), checked.last(), "roundsCarried must not scan unrelated cylinders from $SMALL_COUNT to $LARGE_COUNT")
    }

    @Test
    fun missingNeutralPivotSkipsFallbacksAndLaidBesideOnLooseFilletedBody() {
        val block = box(BLOCK_SIZE, BLOCK_SIZE, BLOCK_SIZE, name = "l")
        val topEdge = block.edges.first { it.curve is Line && it.midpoint.z == BLOCK_SIZE && it.midpoint.y == 0.0 }
        val rounded = Blends.fillet(block, listOf(topEdge), FILLET_RADIUS, "f", fit).orThrow()
        val bottom = rounded.faces.single { it.name == FaceName("l.bottom") }
        val shifted = Plane(Frame(Vec3(0.0, 0.0, -LOOSE_STRAY), Vec3.X, Vec3.Y))
        val loose = Body(rounded.faces.map { if (it === bottom) Face(shifted, it.forward, it.loops, it.name, it.origins) else it })
        assertTrue(loose.strayMost > fit.linear)

        val touchedBefore = EdgesNearEditWork.edgesTouched
        val booleansBefore = Booleans.runs
        val out = assertIs<Outcome.Failed>(Shells.draft(loose, setOf(FaceName("l.top")), DRAFT_ANGLE, Frame.WORLD, fit))
        assertEquals(FailureKind.INVALID_INPUT, out.failure.kind)
        assertEquals(NO_PIVOT_LINE, out.failure.message)
        assertEquals(0L, EdgesNearEditWork.edgesTouched - touchedBefore, "missing neutral pivot must not run laidBeside")
        assertEquals(0L, Booleans.runs - booleansBefore, "missing neutral pivot must not fall back to filletsLaidBack or DraftBoolean")
    }

    @Test
    fun draftBooleanChecksEachCandidateBodyOnceInDispatch() {
        val stock = box(BLOCK_SIZE, BLOCK_SIZE, BLOCK_SIZE, name = "d")
        val planarBefore = DraftBooleanWork.wholeChecks
        val planarMade = assertNotNull(DraftBoolean.draftedOrNull(stock, FaceName("d.side0"), DRAFT_ANGLE, Frame.WORLD, fit))
        val planarChecks = DraftBooleanWork.wholeChecks - planarBefore
        assertTrue(planarMade.properties.volume < stock.properties.volume)
        assertEquals(1L, planarChecks, "PlanarDraft convex candidate must run BodyCheck.wholeSince once, not twice")

        val cyl = Solids.cylinder(CYL_RADIUS, BLOCK_SIZE, "cyl", Frame.WORLD, fit).orThrow()
        val side = cyl.faces.single { it.surface is Cylinder }.name
        val coaxialBefore = DraftBooleanWork.wholeChecks
        val coaxialMade = assertNotNull(DraftBoolean.draftedOrNull(cyl, side, DRAFT_ANGLE, Frame.WORLD, fit))
        val coaxialChecks = DraftBooleanWork.wholeChecks - coaxialBefore
        assertTrue(coaxialMade.properties.volume < cyl.properties.volume)
        assertEquals(1L, coaxialChecks, "CoaxialDraft single-band candidate must run BodyCheck.wholeSince once, not three times")
    }

    private companion object {
        const val BLOCK_SIZE = 10.0
        const val FILLET_RADIUS = 2.0
        const val CYL_RADIUS = 4.0
        const val DRAFT_ANGLE = 5.0 * PI / 180.0
        const val LOOSE_STRAY = 5e-4
        const val FAR_RADIUS = 1.0
        const val FAR_HEIGHT = 2.0
        const val OFFSET = 50.0
        const val STEP = 5.0
        const val ROW = 40
        const val SMALL_COUNT = 10
        const val LARGE_COUNT = 1_000
    }
}
