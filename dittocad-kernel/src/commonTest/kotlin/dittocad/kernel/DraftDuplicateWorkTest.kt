package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.construct.DraftBoolean
import dittocad.kernel.construct.DraftMove
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WedgeDraft
import dittocad.kernel.construct.calledAsBefore
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DraftDuplicateWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun wedgeDraftGeneralRunsOnceForNonRuledTarget() {
        val block = Solids.box(Vec3(10.0, 10.0, 10.0), "block").orThrow()
        val front = block.faces.single { f ->
            val p = f.surface as? Plane
            p != null && f.normalAt(f.edges.first().midpoint).x > 0.9
        }
        // A plane crossing through the middle of front is two-sided, so panels() returns null once instead of twice.
        val twoSidedPlane = Plane(Frame.fromZ(Vec3(10.0, 0.0, 5.0), Vec3(0.99, 0.0, 0.14106735979665885).normalized()))
        val wedge = WedgeDraft(block, front, twoSidedPlane, true, fit)
        assertNull(wedge.draftGeneralWedge())

        // A valid one-sided planar target where subtract fails on an open shell runs Booleans once, not twice.
        val neutral = Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3.Y)
        val move = DraftMove(setOf(front.name), PI / 18.0, neutral, fit)
        val target = move.surfaceOf(front)
        val forward = move.forwardOf(front)
        val back = block.faces.single { f ->
            val p = f.surface as? Plane
            p != null && f.normalAt(f.edges.first().midpoint).x < -0.9
        }
        val openStock = Body(block.faces.filter { it !== back })
        val failingWedge = WedgeDraft(openStock, front, target, forward, fit)
        val beforeRuns = BooleanWork.runs
        assertNull(failingWedge.draftGeneralWedge())
        val runs = BooleanWork.runs - beforeRuns
        assertEquals(1L, runs)
    }

    @Test
    fun draftCurvedToConeBuildsCandidateDomainsLazily() {
        val fullCyl = Solids.cylinder(5.0, 10.0, "cyl", Frame(Vec3.ZERO, Vec3.X, Vec3.Y), fit).orThrow()
        val halfBox = Solids.box(Vec3(12.0, 12.0, 14.0), "half", Frame(Vec3(0.0, -6.0, -2.0), Vec3.X, Vec3.Y)).orThrow()
        val halfCyl = Booleans.intersect(fullCyl, halfBox, fit).orThrow()
        val side = halfCyl.faces.single { it.surface is Cylinder }
        val neutral = Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3.Y)
        val move = DraftMove(setOf(side.name), PI / 36.0, neutral, fit)
        val cone = move.surfaceOf(side) as Cone
        val wedge = WedgeDraft(halfCyl, side, cone, move.forwardOf(side), fit)
        val beforeRuns = BooleanWork.runs
        val made = assertNotNull(wedge.draftCurvedToCone(cone))
        val runs = BooleanWork.runs - beforeRuns
        assertTrue(MassProperties.taken(halfCyl, made, halfCyl.bounds) > 0.1)
        // CurvedOffsetSlab succeeds on the open cylindrical face: 2 Booleans (no eager localClippedBox clips).
        assertEquals(2L, runs)
    }

    @Test
    fun calledAsBeforeScalesIndependentlyOfUnrelatedBoxes() {
        fun renameWork(count: Int, offsetY: Double): Pair<FaceName, Long> {
            val block = Solids.box(Vec3(10.0, 10.0, 10.0), "block", Frame(Vec3(0.0, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
            val far = List(count) { i ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(30.0 + 2.0 * i, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
            }
            val stock = Body(block.faces + far.flatMap { it.faces })
            val front = block.faces.first()
            val renamed = Face(front.surface, front.forward, front.loops, FaceName("${front.name.value}.draft"))
            val updated = carriedBody(stock, mapOf(front to listOf(renamed)), emptyList())
            val before = MeasureWork.points
            val restored = updated.calledAsBefore(stock, front, front.surface, fit)
            val points = MeasureWork.points - before
            return assertNotNull(restored.faceCalled(front.name)).name to points
        }
        val (name10, pts10) = renameWork(10, offsetY = 0.0)
        val (name1000, pts1000) = renameWork(1_000, offsetY = 50.0)
        assertEquals(name10, name1000)
        assertEquals(pts10, pts1000)
    }

    @Test
    fun planarDraftFailingOnSharpBlockSkipsDuplicateClearTangentPass() {
        val outer = Solids.box(Vec3(10.0, 10.0, 10.0), "outer").orThrow()
        val cut = Solids.box(Vec3(4.0, 4.0, 20.0), "hole", Frame(Vec3(3.0, 3.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
        val block = Booleans.subtract(outer, cut, fit).orThrow()
        val top = block.faces.first { f ->
            val p = f.surface as? Plane
            p != null && f.normalAt(f.edges.first().midpoint).z > 0.9
        }
        val neutral = Frame(Vec3(0.0, 0.0, 0.0), Vec3.Y, Vec3.Z)
        val openStock = Body(block.faces.filter { it !== block.faces.last() && it !== top } + top)
        val beforeRuns = BooleanWork.runs
        assertNull(DraftBoolean.draftedOrNull(openStock, top.name, PI / 36.0, neutral, fit))
        val runs = BooleanWork.runs - beforeRuns
        // 3 offsets x (prism intersect clipBox + openStock subtract) = 6 Booleans (no duplicate clearTangent=true pass, + 1 WedgeDraft).
        assertTrue(runs in 1L..8L, "expected no duplicate clearTangent pass (<= 8 Booleans), got $runs")
    }
}
