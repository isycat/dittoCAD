package dittocad.kernel

import dittocad.kernel.blend.MadeUpEnds
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.construct.CavityShells
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.SmoothRegionBatcher
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SectionCutAndShellWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun sectionCutVolume(count: Int, offsetY: Double): Pair<Double, Long> {
        val block = Solids.box(Vec3(10.0, 10.0, 10.0), "block", Frame(Vec3(0.0, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val edge = block.edges.first()
        val far = List(count) { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(30.0 + 2.0 * i, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val stock = Body(block.faces + far.flatMap { it.faces })
        // Warm cached topology maps on stock so SectionCut.of work reflects only per-edit lookups.
        stock.usesOf
        stock.edgesAt
        val beforeMeasures = MeasureWork.points
        val cut = assertNotNull(SectionCut.of(stock, listOf(edge), Section.Round(1.0), "fillet", fit))
        val made = cut.result()
        val points = MeasureWork.points - beforeMeasures
        assertTrue(BodyCheck.wholeSince(made, listOf(stock), fit))
        return MassProperties.taken(stock, made, block.bounds) to points
    }

    @Test
    fun sectionCutOfAndCutScaleIndependentlyOfUnrelatedBoxes() {
        val (taken10, points10) = sectionCutVolume(10, offsetY = 0.0)
        val (taken1000, points1000) = sectionCutVolume(1_000, offsetY = 50.0)
        assertEquals(taken10, taken1000, fit.linear)
        assertEquals(points10, points1000)
    }

    @Test
    fun finishCavityPerShellMeasuresEachShellOnce() {
        val outer = Solids.box(Vec3(20.0, 20.0, 20.0), "outer").orThrow()
        val c1 = Solids.box(Vec3(4.0, 4.0, 4.0), "c1", Frame(Vec3(2.0, 2.0, 2.0), Vec3.X, Vec3.Y)).orThrow()
        val c2 = Solids.box(Vec3(4.0, 4.0, 4.0), "c2", Frame(Vec3(12.0, 12.0, 12.0), Vec3.X, Vec3.Y)).orThrow()
        val cavity = Body(c1.faces + c2.faces)
        val singlePassPoints = run {
            val fresh1 = Solids.box(Vec3(4.0, 4.0, 4.0), "f1", Frame(Vec3(2.0, 2.0, 102.0), Vec3.X, Vec3.Y)).orThrow()
            val fresh2 = Solids.box(Vec3(4.0, 4.0, 4.0), "f2", Frame(Vec3(12.0, 12.0, 102.0), Vec3.X, Vec3.Y)).orThrow()
            val b = MeasureWork.points
            MassProperties.of(fresh1)
            MassProperties.of(fresh2)
            MeasureWork.points - b
        }
        val before = MeasureWork.points
        val finished = assertNotNull(CavityShells.finish(outer, cavity, emptyList(), "shell", fit))
        val used = MeasureWork.points - before
        assertEquals(singlePassPoints, used)
        assertEquals(outer.properties.volume - c1.properties.volume - c2.properties.volume, finished.properties.volume, 1e-3)
    }

    @Test
    fun smoothRegionBatcherMarksSingleRegionPreferredAsTried() {
        val stock = Solids.box(Vec3(10.0, 10.0, 10.0), "stock").orThrow()
        // A slab overlapping the stock completely yields an empty subtraction, triggering fallback.
        val fullSlab = Solids.box(Vec3(12.0, 12.0, 12.0), "slab", Frame(Vec3(-1.0, -1.0, -1.0), Vec3.X, Vec3.Y)).orThrow()
        var fallbackCalls = 0
        var sawTriedPreferred = false
        val batcher = SmoothRegionBatcher(
            fit = fit,
            buildPreferred = { fullSlab },
            subtractOne = { _, _, triedPreferred ->
                fallbackCalls++
                sawTriedPreferred = triedPreferred
                null
            },
            compact = { it },
        )
        val handled = LinkedHashSet<Face>()
        val result = batcher.subtractAll(stock, listOf(listOf(stock.faces.first())), handled)
        assertEquals(stock, result)
        assertEquals(1, fallbackCalls)
        assertTrue(sawTriedPreferred)
    }

    @Test
    fun deMorganShellHollowMeasuresOnlyChangedFacesBesideUnrelatedBoxes() {
        fun shellWork(count: Int, offsetY: Double): Pair<Double, Long> {
            val block = Solids.box(Vec3(10.0, 10.0, 10.0), "block", Frame(Vec3(0.0, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
            val top = block.faces.single { face ->
                val p = face.surface as? Plane
                p != null && p.frame.z.z > 0.9 && face.forward
            }
            val far = List(count) { i ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(30.0 + 2.0 * i, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
            }
            val stock = Body(block.faces + far.flatMap { it.faces })
            val before = MeasureWork.points
            val hollowed = assertNotNull(DeMorganShell.hollow(stock, 1.0, setOf(top.name), "shell", fit))
            val points = MeasureWork.points - before
            return MassProperties.taken(stock, hollowed, block.bounds) to points
        }
        val (taken10, points10) = shellWork(10, offsetY = 0.0)
        val (taken1000, points1000) = shellWork(1_000, offsetY = 50.0)
        assertEquals(taken10, taken1000, 1e-3)
        assertTrue(points10 > 0)
        assertEquals(points10, points1000)
    }

    @Test
    fun madeUpEndsIsCleanerDoesNotRepeatWholeSinceWhenFitEqualsTolerance() {
        val box = Solids.box(Vec3(10.0, 10.0, 10.0), "box").orThrow()
        val flipped = Body(
            box.faces.mapIndexed { idx, f ->
                if (idx == 0) Face(f.surface, !f.forward, f.loops.map(Loop::reversed), FaceName("fillet.low")) else f
            },
        )
        // Warm cached operand findings on box so CheckWork.solids counts only wholeSince calls on flipped.
        BodyCheck.findings(box, fit)
        val ends = MadeUpEnds(box, listOf(box.edges.first()), 1.0, "fillet", fit)
        val beforeSolids = CheckWork.solids
        val cleaner = ends.isCleaner(box, flipped)
        val solidsChecked = CheckWork.solids - beforeSolids
        assertTrue(!cleaner)
        assertEquals(1L, solidsChecked)
    }
}
