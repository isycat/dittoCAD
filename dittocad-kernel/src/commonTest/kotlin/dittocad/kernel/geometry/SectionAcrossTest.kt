package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SectionAcrossTest {
    @Test
    fun aMirroredFilletKeepsTheArcAcrossItsSeam() {
        val pipe = Pipe(Line(Vec3.Z, Vec3.X), 1.0, Plane(Frame.WORLD), 0.0)
        val cutter = Plane(Frame.fromZ(Vec3.ZERO, Vec3.X))
        val mirror = Transform.reflection(Vec3.ZERO, Vec3.X)
        val left = TWO_PI - PI / 4
        val right = TWO_PI + PI / 4
        for ((from, to) in listOf(left to right, right to left)) {
            val cut = SectionAcross(pipe, cutter, 0.0, from, to)
            val reflected = cut.transformed(mirror)
            for (at in listOf(0.0, 0.5, 1.0)) {
                assertTrue(mirror.point(cut.point(at)).distanceTo(reflected.point(at)) <= Tolerance.DEFAULT.linear)
                assertTrue(mirror.direction(cut.derivative(at)).distanceTo(reflected.derivative(at)) <= Tolerance.DEFAULT.linear)
            }
        }
    }

    @Test
    fun reflectingPipeSectionsOnlySolvesTheOneAskedFor() {
        val pipe = Pipe(Line(Vec3.Z, Vec3.X), 1.0, Plane(Frame.WORLD), 0.0)
        val mirror = Transform.reflection(Vec3.ZERO, Vec3.X)
        fun crossings(count: Int): Long {
            val before = SectionWork.crossings
            val cuts = List(count) { index ->
                val cutter = Plane(Frame.fromZ(Vec3.X * index.toDouble(), Vec3.X))
                SectionAcross(pipe, cutter, index.toDouble(), -PI / 4, PI / 4).transformed(mirror)
            }
            assertEquals(before, SectionWork.crossings)
            assertTrue(cuts.first().point(0.5).length <= Tolerance.DEFAULT.linear)
            return SectionWork.crossings - before
        }
        assertEquals(crossings(10), crossings(1_000))
    }

    @Test
    fun aChamferOnASplineFindsTheCrossingWithinItsContactAtEveryParameterScale() {
        val round = Cylinder(Frame.WORLD, sqrt(0.5))
        for (span in listOf(0.001, 1.0, 1000.0)) {
            val guide = BSplineCurve(1, listOf(0.0, 0.0, span, span), listOf(Vec3.ZERO, Vec3.X))
            val first = NormalFoot(guide, Plane(Frame.WORLD), 0.5, 1.0)
            val second = NormalFoot(guide, Plane(Frame.fromZ(Vec3.ZERO, Vec3.Y)), 0.5, -1.0)
            val band = Ruled(first, second)
            val cut = SectionAcross(band, round, 0.0, 0.0, 1.0)
            assertEquals(0.5, cut.point(0.0).x, 1e-9)
            val beyond = SectionAcross(band, Cylinder(Frame.WORLD, 2.0), 0.0, 0.0, 1.0)
            assertTrue(outcomeOf { beyond.point(0.0) } is Outcome.Failed)
        }
    }

    /**
     * A blend ending on a round its edge runs into: the round's surface runs along the blend where the cut starts, so
     * Newton's step there is without end. The cut is still found, on the round, the section's width from where it starts.
     */
    @Test
    fun aCutByAFaceThatRunsAlongTheBlendWhereItStartsIsFoundOnThatFace() {
        val radius = 5.0
        // Sections run along x at each height y from 0 to 1; the round stands on the plane, touching the line y = 0 at x = 0.
        val blend = Plane(Frame.fromZ(Vec3.ZERO, Vec3.Z, Vec3.X))
        val round = Cylinder(Frame.fromZ(Vec3(0.0, radius, 0.0), Vec3.Z, Vec3.X), radius)
        val cut = SectionAcross(blend, round, 0.0, 0.0, 1.0)
        assertEquals(0.0, cut.point(0.0).length, 1e-9, "where it starts")
        listOf(0.25, 0.5, 1.0).forEach { height ->
            val p = cut.point(height)
            assertEquals(height, p.y, 1e-9, "on its section")
            assertEquals(sqrt(2.0 * radius * height - height * height), abs(p.x), 1e-9, "on the round at height $height")
            assertTrue(abs(round.signedDistance(p)) <= 1e-9, "on the round")
        }
    }

    /** A tube is crossed twice by a section, on its outer side and its inner one: a cut whose ends lie outside stays outside. */
    @Test
    fun aCutAcrossATubeStaysOnTheSideItsEndsLieOn() {
        val across = Vec3(0.0, 0.55, 0.8)
        val blend = Plane(Frame(Vec3(0.0, -5.3, -0.4), Vec3.X, across.normalized()))
        val cut = SectionAcross(blend, Torus(Frame.WORLD, 8.0, 0.5), 3.0, 0.0, across.length)
        (0..8).map { cut.point(it / 8.0) }.forEach { p -> assertTrue(hypot(p.x, p.y) > 8.0, "outside the tube's middle at $p") }
    }

    /** A cutter a section never reaches is sought there once, however often the cut is asked for its end. */
    @Test
    fun aMissedEndIsSoughtOnce() {
        val blend = Plane(Frame.fromZ(Vec3.ZERO, Vec3.Z, Vec3.X))
        val cut = SectionAcross(blend, Plane(Frame.fromZ(Vec3(0.0, 5.0, 0.0), Vec3.Y)), 0.0, 0.0, 1.0)
        val before = SectionWork.searches
        repeat(3) { assertTrue(outcomeOf { cut.point(0.0) } is Outcome.Failed) }
        assertEquals(1L, SectionWork.searches - before)
    }
}
