package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

private const val PIECES = 8
private const val INNER = 0.1
private const val OUTER = 3.0
private const val RISE = 0.2
private const val CURVE_SAMPLES = 200

/** The most nearest points searched for from the band's whole spread while one plane is met with it, a quarter above what it takes; 828 before. */
private const val MOST_SEARCHES = 530L

/**
 * The most the band is evaluated meanwhile, a quarter above what it takes; 163,275 before, and 88,800 while a patch
 * halved asked the middle of all four of its sides and its halves asked its own middle again.
 */
private const val MOST_EVALUATIONS = 95_000L

/**
 * A ruled band half way round a point, its inner border an arc of [INNER] about it: carried on past that border the
 * band's lines run together at the point, nearer than curves are followed past a border, as the ramp of a motor's
 * housing does in a file.
 */
private fun band(): BSplineSurface {
    val rim = { radius: Double ->
        (0 until PIECES + 3).map { i ->
            val angle = PI * i / (PIECES + 2)
            Vec3(radius * cos(angle), radius * sin(angle), RISE * radius * sin(2 * angle))
        }
    }
    return BSplineSurface(1, 3, listOf(0.0, 0.0, 1.0, 1.0), cubicKnots(PIECES), listOf(rim(INNER), rim(OUTER)))
}

/**
 * A plane across a band whose border bends tighter than curves are followed past it. Every patch past that border the
 * plane came near was asked for a seed as any cell is, its middle brought onto both surfaces by nearest points searched
 * for from the band's whole spread, and where the band's lines run together out there each seed found was then walked
 * from both ways and no step proven: a minute for one pick of a face beside such a band (cut bench motor "solid
 * 10709.face17", 62 s, 15 s since). The seed is now looked for along the border's own lines carried on, and one no
 * step can be proven from is not asked how far it is followed.
 */
class TightBorderSeedsTest {
    @Test
    fun aPlanePastATightBorderIsMetWithoutSearchingTheWholeBandForEveryPatchOutThere() {
        val band = band()
        val plane = Plane(Frame.fromZ(Vec3(0.005, 1.5, 0.0), Vec3(1.0, 0.0, 0.3).normalized()))
        val before = band.searches
        val evaluated = band.evaluations
        val met = intersect(plane, band, Tolerance.DEFAULT, band.box) as SurfaceIntersection.Curves
        val searched = band.searches - before
        val curves = met.curves.filterIsInstance<IntersectionCurve>()
        assertTrue(curves.isNotEmpty(), "the plane crosses the band")
        curves.forEach { curve ->
            (0..CURVE_SAMPLES).map { curve.point(curve.knots.last() * it / CURVE_SAMPLES) }.forEach {
                assertTrue(abs(plane.signedDistance(it)) + abs(band.signedDistance(it)) < 1e-9, "$it lies on both")
            }
        }
        assertTrue(searched <= MOST_SEARCHES, "$searched searches of the whole band")
        assertTrue(band.evaluations - evaluated <= MOST_EVALUATIONS, "${band.evaluations - evaluated} evaluations of the band")
    }
}
