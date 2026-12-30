package dittocad.kernel.construct

import dittocad.kernel.Alone
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Counts allocations across `ProfileLoop.Path`, `SweepPath`, `CourseReader`, `ArcLengthMap`, and `ShellChecks`
 * to prove O(1) per-query or O(N) linear scaling without whole-body walks or quadratic list copies.
 */
@Alone
class LoftSweepOffsetGarbageJvmTest {
    private val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    private var sink = 0.0

    @Test
    fun profilePathSignedAreaAndChecksAllocateConstantBytes() {
        val path = Profile.regularPolygon(10.0, 1_000).outer as ProfileLoop.Path
        val work = {
            sink += path.signedArea()
            if (path.isFinite && !path.hasDegeneratePiece(1e-6)) sink += 1.0
        }
        val each = bytesPerCall(WARMUP, ROUNDS, work)
        assertTrue(each <= MAX_CONST_BYTES, "$each bytes allocated per 1,000-segment ProfileLoop.Path pass")
    }

    @Test
    fun sweepPathLengthAllocatesConstantBytes() {
        val path = zigZagPath(1_000)
        val each = bytesPerCall(WARMUP, ROUNDS) { sink += path.length }
        assertTrue(each <= MAX_CONST_BYTES, "$each bytes allocated per 1,000-piece SweepPath.length call")
    }

    @Test
    fun courseReaderScalesLinearlyInAllocations() {
        val smallPath = zigZagPath(50)
        val largePath = zigZagPath(500)
        val smallBytes = bytesPerCall(50, 100) { sink += CourseReader(Frame.WORLD, smallPath, Tolerance.DEFAULT).read().legs.size }
        val largeBytes = bytesPerCall(20, 40) { sink += CourseReader(Frame.WORLD, largePath, Tolerance.DEFAULT).read().legs.size }
        val smallPerPiece = smallBytes / 50.0
        val largePerPiece = largeBytes / 500.0
        assertTrue(
            largePerPiece <= smallPerPiece * 2.0,
            "CourseReader grew super-linearly: $smallPerPiece B/piece (50) vs $largePerPiece B/piece (500)",
        )
    }

    @Test
    fun pathSweepScalesLinearlyAcrossLegs() {
        val profile = Profile.regularPolygon(0.4, 24)
        val smallCourse = CourseReader(Frame.WORLD, zigZagPath(10), Tolerance.DEFAULT).read()
        val largeCourse = CourseReader(Frame.WORLD, zigZagPath(100), Tolerance.DEFAULT).read()
        val smallBytes = bytesPerCall(5, 10) {
            sink += PathSweep(Frame.WORLD, smallCourse, "s", Tolerance.DEFAULT).build(profile).faces.size
        }
        val largeBytes = bytesPerCall(2, 5) {
            sink += PathSweep(Frame.WORLD, largeCourse, "l", Tolerance.DEFAULT).build(profile).faces.size
        }
        val smallPerLeg = smallBytes / 10.0
        val largePerLeg = largeBytes / 100.0
        assertTrue(
            largePerLeg <= smallPerLeg * 2.0,
            "PathSweep grew super-linearly: $smallPerLeg B/leg (10) vs $largePerLeg B/leg (100)",
        )
    }

    @Test
    fun arcLengthMapQueryDoesNotGrowWithSpanCount() {
        val smallMap = ArcLengthMap(wavySpline(10))
        val largeMap = ArcLengthMap(wavySpline(500))
        val smallBytes = bytesPerCall(WARMUP, ROUNDS) { sink += smallMap.parameterAt(0.73 * smallMap.totalLength) }
        val largeBytes = bytesPerCall(WARMUP, ROUNDS) { sink += largeMap.parameterAt(0.73 * largeMap.totalLength) }
        assertTrue(
            largeBytes <= smallBytes * 2 + 512L,
            "ArcLengthMap.parameterAt grew with span count: $smallBytes B (10 spans) vs $largeBytes B (500 spans)",
        )
    }

    @Test
    fun shellChecksEarlyRefusalDoesNotGrowWithUnrelatedFaces() {
        val (smallBody, smallTop) = frustumWithUnrelatedBoxes(10)
        val (largeBody, largeTop) = frustumWithUnrelatedBoxes(200)
        val smallMove = OffsetMove({ face -> if (face.name == smallTop.name) 0.0 else -1.5 }, Tolerance.DEFAULT)
        val largeMove = OffsetMove({ face -> if (face.name == largeTop.name) 0.0 else -1.5 }, Tolerance.DEFAULT)
        val checks = ShellChecks(1.5, Tolerance.DEFAULT)
        val smallBytes = bytesPerCall(10, 40) {
            sink += outcomeOf { checks.hollow(smallBody, listOf(smallTop), smallMove, "s") }.hashCode()
        }
        val largeBytes = bytesPerCall(10, 40) {
            sink += outcomeOf { checks.hollow(largeBody, listOf(largeTop), largeMove, "s") }.hashCode()
        }
        assertTrue(
            largeBytes <= smallBytes * 2 + 1_024L,
            "ShellChecks.hollow early refusal grew with unrelated faces: $smallBytes B (10 boxes) vs $largeBytes B (200 boxes)",
        )
    }

    private fun bytesPerCall(warmup: Int, rounds: Int, block: () -> Unit): Long {
        repeat(warmup) { block() }
        val threadId = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(threadId)
        repeat(rounds) { block() }
        return (bean.getThreadAllocatedBytes(threadId) - before) / rounds
    }

    private fun zigZagPath(count: Int): SweepPath {
        val pieces = ArrayList<PathPiece>(count)
        var x = 0.0
        var z = 0.0
        for (i in 0 until count) {
            if (i % 2 == 0) z += 2.0 else x += 2.0
            pieces.add(PathPiece.LineTo(Vec3(x, 0.0, z)))
        }
        return SweepPath(Vec3(0.0, 0.0, 0.0), pieces)
    }

    private fun wavySpline(spans: Int): BSplineCurve {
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

    private fun frustumWithUnrelatedBoxes(boxCount: Int): Pair<Body, Face> {
        val frustum = Lofts.loft(
            listOf(
                LoftSection.Planar(Profile.circle(3.0), Frame.WORLD),
                LoftSection.Planar(Profile.circle(0.5), Frame.WORLD.copy(origin = Vec3(0.0, 0.0, 10.0))),
            ),
            "frustum",
        ).orFail()
        val faces = ArrayList<Face>(frustum.faces.size + boxCount * 6)
        faces.addAll(frustum.faces)
        for (i in 0 until boxCount) {
            val box = Solids.box(Vec3(1.0, 1.0, 1.0), "b$i", Frame.WORLD.copy(origin = Vec3(20.0 + i * 3.0, 0.0, 0.0))).orFail()
            faces.addAll(box.faces)
        }
        val body = Body(faces)
        val top = checkNotNull(body.faceNamed(FaceName("frustum.${LoftRoles.END}")))
        // Prime body edge-face map once as in normal cached document usage.
        body.facesOn(top.edges.first())
        return body to top
    }

    private companion object {
        const val WARMUP = 200
        const val ROUNDS = 500
        const val MAX_CONST_BYTES = 128L
    }
}
