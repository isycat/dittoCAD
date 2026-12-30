package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BasisWork
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.conicArc
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LoftSweepOffsetSpeedTest {
    private class CountingMove(private val inner: SurfaceMove) : SurfaceMove by inner {
        var surfaceCalls: Int = 0

        override fun surfaceOf(face: Face): Surface {
            surfaceCalls++
            return inner.surfaceOf(face)
        }
    }

    @Test
    fun shellChecksNothingBehindScalesOnlyWithStayingFaceNeighbours() {
        val (smallCalls, smallMsg) = runShellRefusal(unrelatedBoxes = 10)
        val (largeCalls, largeMsg) = runShellRefusal(unrelatedBoxes = 200)
        assertTrue(smallMsg.contains("leave nothing behind"), smallMsg)
        assertTrue(largeMsg.contains("leave nothing behind"), largeMsg)
        assertEquals(1, smallCalls, "frustum top has one side neighbour")
        assertEquals(smallCalls, largeCalls, "unrelated faces must not be visited by nothingBehind")
    }

    @Test
    fun arcLengthMapMatchesReferenceAndUsesConstantBasisWork() {
        val smallCurve = wavyCubicSpline(spans = 10)
        val largeCurve = wavyCubicSpline(spans = 500)
        val smallMap = ArcLengthMap(smallCurve)
        val largeMap = ArcLengthMap(largeCurve)
        val refSmall = fineArcLength(smallCurve, smallCurve.from, smallCurve.to, samples = 4_000)
        assertEquals(refSmall, smallMap.totalLength, 1e-4)

        val fractions = listOf(0.1, 0.37, 0.5, 0.73, 0.91)
        for (f in fractions) {
            val t = smallMap.parameterAt(f * smallMap.totalLength)
            val measured = fineArcLength(smallCurve, smallCurve.from, t, samples = 2_000)
            assertEquals(f * smallMap.totalLength, measured, 1e-4)
        }

        // Prime any per-curve caches, then count basis fills per parameterAt query across 10 vs 500 spans.
        smallMap.parameterAt(0.73 * smallMap.totalLength)
        largeMap.parameterAt(0.73 * largeMap.totalLength)
        val smallBefore = BasisWork.filled
        smallMap.parameterAt(0.73 * smallMap.totalLength)
        val smallFills = BasisWork.filled - smallBefore

        val largeBefore = BasisWork.filled
        largeMap.parameterAt(0.73 * largeMap.totalLength)
        val largeFills = BasisWork.filled - largeBefore

        assertTrue(smallFills > 0L)
        assertEquals(smallFills, largeFills, "ArcLengthMap.parameterAt must do O(1) basis evaluations regardless of span count")
    }

    @Test
    fun smoothAndSegmentedLoftsProduceSoundExactSolids() {
        val smoothSections = (0 until 5).map { k ->
            val z = k * 4.0
            val rx = 6.0 + sin(k * 0.7) * 1.5
            val ry = 4.0 + cos(k * 0.5) * 1.0
            val spline = closedEllipseSpline(rx, ry)
            val start = Vec2(spline.points.first().x, spline.points.first().y)
            val end = Vec2(spline.points.last().x, spline.points.last().y)
            val loop = ProfileLoop.Path(start, listOf(Segment.CurveTo(end, spline)))
            LoftSection.Planar(Profile(loop), Frame.WORLD.copy(origin = Vec3(0.0, 0.0, z)))
        }
        val smooth = Lofts.loft(
            smoothSections,
            "smoothLoft",
            startEnd = LoftEnd.Normal(0.5),
            finishEnd = LoftEnd.Normal(0.5),
        ).orFail()
        assertTrue(BodyCheck.findings(smooth).isEmpty(), "smooth multi-section spline loft must be sound")
        assertTrue(MassProperties.of(smooth).volume > 500.0)

        val polySections = (0 until 6).map { k ->
            val z = k * 3.0
            val r = 5.0 + (k % 3) * 1.2
            val sides = if (k % 2 == 0) 6 else 12
            LoftSection.Planar(Profile.regularPolygon(r, sides), Frame.WORLD.copy(origin = Vec3(0.0, 0.0, z)))
        }
        val poly = Lofts.loft(polySections, "polyLoft").orFail()
        assertTrue(BodyCheck.findings(poly).isEmpty(), "multi-section segmented loft must be sound")
        assertTrue(MassProperties.of(poly).volume > 500.0)
    }

    @Test
    fun sweepPathAndCourseReaderMatchExactGeometryOnLargePath() {
        val count = 500
        val path = zigZagSweepPath(count)
        assertEquals(count * 2.0, path.length, 1e-9)
        assertTrue(path.isFinite)

        val roundTrip = path.reversed().reversed()
        assertEquals(path.start, roundTrip.start)
        assertEquals(path.length, roundTrip.length, 1e-9)

        val portion = 0.37
        val partial = path.upTo(portion)
        assertEquals(path.length * portion, partial.length, 1e-9)

        val distances = listOf(0.0, 5.0, path.length * 0.5, path.length)
        val moves = path.motions(distances, follows = false)
        assertEquals(distances.size, moves.size)
        assertTrue(moves.first().point(path.start).distanceTo(path.start) <= 1e-9)
        assertTrue(moves.last().point(path.start).distanceTo(path.pieces.last().end) <= 1e-9)

        val course = CourseReader(Frame.WORLD, path, Tolerance.DEFAULT).read()
        assertEquals(count, course.legs.size)
        assertEquals(count - 1, course.mitres.size)
        assertFalse(course.closed)

        val shortPath = zigZagSweepPath(20)
        val shortCourse = CourseReader(Frame.WORLD, shortPath, Tolerance.DEFAULT).read()
        val swept = PathSweep(Frame.WORLD, shortCourse, "sw", Tolerance.DEFAULT).build(Profile.regularPolygon(0.4, 16))
        assertTrue(BodyCheck.findings(swept).isEmpty(), "multi-leg PathSweep must be sound")
        assertTrue(MassProperties.of(swept).volume > 10.0)
    }

    @Test
    fun profilePathOperationsMatchExactGeometryOnThousandSegments() {
        val sides = 1_000
        val radius = 10.0
        val path = Profile.regularPolygon(radius, sides).outer as ProfileLoop.Path
        val expectedArea = 0.5 * sides * radius * radius * sin(TWO_PI / sides)

        assertTrue(path.isFinite)
        assertFalse(path.hasDegeneratePiece(1e-6))
        assertEquals(expectedArea, path.signedArea(), 1e-7)
        assertEquals(-expectedArea, path.reversed().signedArea(), 1e-7)

        val spline = closedEllipseSpline(8.0, 5.0)
        val start = Vec2(spline.points.first().x, spline.points.first().y)
        val piece = ProfilePiece(start, start, null, true, "curve", true, spline)
        assertTrue(abs(piece.leastX - (-8.0)) < 0.05, "leastX=${piece.leastX}")
    }

    private fun runShellRefusal(unrelatedBoxes: Int): Pair<Int, String> {
        val frustum = Lofts.loft(
            listOf(
                LoftSection.Planar(Profile.circle(3.0), Frame.WORLD),
                LoftSection.Planar(Profile.circle(0.5), Frame.WORLD.copy(origin = Vec3(0.0, 0.0, 10.0))),
            ),
            "frustum",
        ).orFail()
        val faces = ArrayList<Face>(frustum.faces.size + unrelatedBoxes * 6)
        faces.addAll(frustum.faces)
        for (i in 0 until unrelatedBoxes) {
            val box = Solids.box(Vec3(1.0, 1.0, 1.0), "b$i", Frame.WORLD.copy(origin = Vec3(20.0 + i * 3.0, 0.0, 0.0))).orFail()
            faces.addAll(box.faces)
        }
        val body = Body(faces)
        val top = checkNotNull(body.faceNamed(FaceName("frustum.${LoftRoles.END}")))
        val move = CountingMove(OffsetMove({ face -> if (face.name == top.name) 0.0 else -1.5 }, Tolerance.DEFAULT))
        val result = outcomeOf { ShellChecks(1.5, Tolerance.DEFAULT).hollow(body, listOf(top), move, "shell") }
        val failed = assertIs<Outcome.Failed>(result)
        return move.surfaceCalls to failed.failure.message
    }

    private fun wavyCubicSpline(spans: Int): BSplineCurve {
        val degree = 3
        val pointCount = spans + degree
        val knots = ArrayList<Double>(pointCount + degree + 1)
        repeat(degree + 1) { knots.add(0.0) }
        for (i in 1 until spans) knots.add(i.toDouble() / spans)
        repeat(degree + 1) { knots.add(1.0) }
        val pts = List(pointCount) { i ->
            val u = i.toDouble() / (pointCount - 1)
            Vec3(u * 20.0, sin(u * 4.0 * PI) * 2.0, cos(u * 3.0 * PI))
        }
        return BSplineCurve(degree, knots, pts)
    }

    private fun closedEllipseSpline(rx: Double, ry: Double): BSplineCurve =
        conicArc(Vec3.ZERO, Vec3(rx, 0.0, 0.0), Vec3(0.0, ry, 0.0), 0.0, TWO_PI)

    private fun fineArcLength(curve: BSplineCurve, from: Double, to: Double, samples: Int): Double {
        val h = (to - from) / samples
        var sum = 0.0
        for (i in 0 until samples) {
            val mid = from + (i + 0.5) * h
            sum += curve.derivative(mid).length
        }
        return sum * h
    }

    private fun zigZagSweepPath(count: Int): SweepPath {
        val pieces = ArrayList<PathPiece>(count)
        var x = 0.0
        var z = 0.0
        for (i in 0 until count) {
            if (i % 2 == 0) z += 2.0 else x += 2.0
            pieces.add(PathPiece.LineTo(Vec3(x, 0.0, z)))
        }
        return SweepPath(Vec3(0.0, 0.0, 0.0), pieces)
    }
}
