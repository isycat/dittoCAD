package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

private const val RADIUS = 24.0
private const val CHORD = 0.02

/**
 * A B-spline edge's chords each take an even share of what the curve asks for, not of its parameter. A file's arc, a
 * third of a circle in one rational piece, runs its parameter twice as fast at its middle as at its ends: chords even
 * in the parameter were twice as long there, and strayed from the arc by four times as much (the wabeco file, report 335).
 */
class BSplineDivisionTest {
    private val half = PI / 3
    private val arc = BSplineCurve(
        2,
        listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
        listOf(
            Vec3(RADIUS * cos(half), -RADIUS * sin(half), 0.0),
            Vec3(RADIUS / cos(half), 0.0, 0.0),
            Vec3(RADIUS * cos(half), RADIUS * sin(half), 0.0),
        ),
        listOf(1.0, cos(half), 1.0),
    )

    /** How many chords within [CHORD] of it an arc of [length] bending by [curvature] takes, as the mesher counts them. */
    private fun chordsFor(length: Double, curvature: Double): Double = length * curvature / (4.0 * asin(sqrt(CHORD * curvature / 2.0)))

    @Test
    fun anArcWhoseParameterRunsUnevenlyIsDividedIntoEvenChords() {
        val points = arc.division(arc.from, arc.to, ::chordsFor).map(arc::point)
        val lengths = points.zipWithNext { a, b -> a.distanceTo(b) }
        assertTrue(lengths.max() / lengths.min() < 1.05, "chords from ${lengths.min()} to ${lengths.max()} long")
        // A chord of a circle strays from it by the square of its half-length over twice the radius.
        val stray = lengths.max().let { it * it / (8.0 * RADIUS) }
        assertTrue(stray <= CHORD * 1.02, "the longest chord strays $stray")
        assertTrue(
            lengths.size < 2.0 * RADIUS * 2.0 * half / sqrt(8.0 * RADIUS * CHORD),
            "no more chords than twice the arc needs: ${lengths.size}",
        )
    }
}
