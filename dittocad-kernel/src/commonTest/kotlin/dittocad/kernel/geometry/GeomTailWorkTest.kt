package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GeomTailWorkTest {
    @Test
    fun clampingAndPartingBuildBasisOnceRegardlessOfRowCount() {
        fun unclampedSurface(rows: Int): BSplineSurface {
            val knotsU = List(rows + 4) { it.toDouble() }
            val knotsV = List(8) { it.toDouble() }
            val net = List(rows) { i ->
                List(4) { j -> Vec3(i.toDouble(), j.toDouble(), 0.2 * sin(i * 0.3) * cos(j * 0.5)) }
            }
            return BSplineSurface(3, 3, knotsU, knotsV, net)
        }

        val small = unclampedSurface(10)
        val large = unclampedSurface(1_000)

        ClampingWork.basisBuilt = 0L
        val clampedSmall = small.clamped()
        val smallClampBases = ClampingWork.basisBuilt

        ClampingWork.basisBuilt = 0L
        val clampedLarge = large.clamped()
        val largeClampBases = ClampingWork.basisBuilt

        // Exact point parity between original unclamped and clamped surface over the interior domain.
        for (k in 1..4) {
            val u = small.spanU.start + (small.spanU.endInclusive - small.spanU.start) * k / 5.0
            val v = small.spanV.start + (small.spanV.endInclusive - small.spanV.start) * k / 5.0
            assertTrue(clampedSmall.point(Vec2(u, v)).distanceTo(small.point(Vec2(u, v))) <= 1e-11)
        }
        // O(1) Basis builds per direction: 10 rows and 1,000 rows build the exact same number of bases!
        assertEquals(smallClampBases, largeClampBases, "clamped() basis builds must not grow with row count")

        ClampingWork.basisBuilt = 0L
        val (leftSmall, rightSmall) = clampedSmall.partedAlongV((clampedSmall.spanV.start + clampedSmall.spanV.endInclusive) / 2.0)
        val smallPartBases = ClampingWork.basisBuilt

        ClampingWork.basisBuilt = 0L
        clampedLarge.partedAlongV((clampedLarge.spanV.start + clampedLarge.spanV.endInclusive) / 2.0)
        val largePartBases = ClampingWork.basisBuilt

        assertEquals(smallPartBases, largePartBases, "partedAlongV() basis builds must not grow with row count")
        val uMid = (clampedSmall.spanU.start + clampedSmall.spanU.endInclusive) / 2.0
        val vLeft = (leftSmall.spanV.start + leftSmall.spanV.endInclusive) / 2.0
        val vRight = (rightSmall.spanV.start + rightSmall.spanV.endInclusive) / 2.0
        assertTrue(leftSmall.point(Vec2(uMid, vLeft)).distanceTo(clampedSmall.point(Vec2(uMid, vLeft))) <= 1e-11)
        assertTrue(rightSmall.point(Vec2(uMid, vRight)).distanceTo(clampedSmall.point(Vec2(uMid, vRight))) <= 1e-11)
    }

    @Test
    fun tubeSpacingSkipsBendEvaluationOnDistanceProvenClearSpans() {
        val cylA = Cylinder(Frame.WORLD, 2.0)
        val cylB = Cylinder(Frame(Vec3(30.0, 0.0, 0.0), Vec3.X, Vec3.Y), 2.0)
        val pair = assertNotNull(TubePair.of(cylA, cylB))
        val region = Aabb(Vec3(-5.0, -5.0, -5.0), Vec3(35.0, 5.0, 5.0))

        TubeSpacingWork.bendsEvaluated = 0L
        val spacing = pair.spacing(region, 1e-3)
        assertEquals(0L, TubeSpacingWork.bendsEvaluated, "clearly separated tubes need zero bend evaluations")
        assertTrue(spacing.holdsNone(Vec3(0.0, 0.0, 0.0), 1.0))
    }

    @Test
    fun easedSpineMitreSeamAndRunOnPreserveExactGeometry() {
        val easing = Easing(from = 1.0, to = 3.0, start = 0.0, end = 10.0)
        assertTrue(easing.keepsCirclesApart(1.0))
        assertEquals(0.375, easing.rateMost(0.0, 10.0), 1e-12)
        assertTrue(easing.bendMost(0.0, 10.0) > 0.0)

        val spine = EasedSpine(Line(Vec3.ZERO, Vec3.X), Vec3(0.0, 1.0, 1.0), spread = 0.0, size = easing, span = 0.0..10.0)
        val pt = spine.point(4.2)
        assertEquals(4.2, spine.parameter(pt), 1e-9)
        assertTrue(spine.extremes(Vec3.X).isEmpty())

        val p1 = PlanarPath.Straight(Line(Vec3.ZERO, Vec3.X), Vec3.Y)
        val p2 = PlanarPath.Straight(Line(Vec3.ZERO, Vec3.Y), Vec3.X)
        val seam = MitreSeam(p1, p2, Frame.WORLD, radius = 2.0, near = Vec3(2.0, 2.0, 0.0))
        val t = PI / 4
        assertEquals(t, seam.parameter(seam.point(t)), 1e-9)
        assertTrue(seam.extremes(Vec3.Z).isEmpty())

        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        val net = List(4) { i -> List(4) { j -> Vec3(i.toDouble(), j.toDouble(), 0.0) } }
        val flat = BSplineSurface(3, 3, knots, knots, net)
        val extended = assertNotNull(flat.ranOnTo(listOf(Vec3(5.0, 1.5, 0.0)), 1e-4))
        assertTrue(extended.spanU.endInclusive > flat.spanU.endInclusive)
        assertTrue(extended.point(Vec2(0.5, 0.5)).distanceTo(flat.point(Vec2(0.5, 0.5))) <= 1e-11)
    }
}
