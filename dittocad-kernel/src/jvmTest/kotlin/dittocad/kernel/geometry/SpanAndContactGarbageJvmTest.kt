package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.blend.ContactSheet
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies per-evaluation and per-build heap allocation ceilings for [SpanPatch], [Piecing], and [ContactSheet]
 * using thread allocated bytes after warmup.
 */
@Alone
class SpanAndContactGarbageJvmTest {
    private val patch = SpanPatch(
        DEGREE,
        DEGREE,
        ParameterSpan(0.0, 1.0, 0.0, 1.0),
        DoubleArray((DEGREE + 1) * (DEGREE + 1) * 4) { k ->
            val point = k / 4
            val part = k % 4
            val i = point / (DEGREE + 1)
            val j = point % (DEGREE + 1)
            when (part) {
                0 -> i.toDouble()
                1 -> j.toDouble()
                2 -> 0.6 * sin(i * 1.1) * cos(j * 0.8)
                else -> 1.0
            }
        },
    )

    private fun gridSurface(spans: Int): BSplineSurface {
        val knots = List(DEGREE) { 0.0 } + List(spans + 1) { it.toDouble() } + List(DEGREE) { spans.toDouble() }
        val size = spans + DEGREE
        val net = List(size) { i ->
            List(size) { j -> Vec3(i.toDouble(), j.toDouble(), 0.4 * sin(i * 0.5) * cos(j * 0.4)) }
        }
        return BSplineSurface(DEGREE, DEGREE, knots, knots, net)
    }

    @Test
    fun spanPatchDerivativesIntoAndPointLeaveMinimalGarbage() {
        val buf = DoubleArray(18)
        val evalWork = {
            patch.derivativesInto(0.37, 0.61, buf)
            val pt = patch.point(0.37, 0.61)
            val first = patch.pointAndSlopes(0.37, 0.61)
            sink += buf[0] + buf[3] + pt.x + first.du.y
        }
        repeat(WARMUP) { evalWork() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().id
        val before = bean.getThreadAllocatedBytes(id)
        repeat(ASKED) { evalWork() }
        val each = (bean.getThreadAllocatedBytes(id) - before) / ASKED
        assertTrue(each <= EVAL_BYTES_EACH, "$each bytes allocated per point + derivativesInto + pointAndSlopes")
    }

    @Test
    fun spanPatchesBuildLeavesLittlePerSpan() {
        val surface = gridSurface(GRID_SPANS)
        repeat(BUILD_WARMUP) { sink += surface.spanPatches().size }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().id
        val before = bean.getThreadAllocatedBytes(id)
        val patches = surface.spanPatches()
        val perSpan = (bean.getThreadAllocatedBytes(id) - before) / patches.size
        sink += patches.size
        assertTrue(perSpan <= BUILD_BYTES_PER_SPAN, "$perSpan bytes per span in spanPatches()")
    }

    @Test
    fun pieceBuildAndContactSheetStayWithinAllocationCeilings() {
        val piecing = Piecing(Tolerance.DEFAULT.linear, 1e-3)
        repeat(PIECE_WARMUP) { sink += piecing.root(patch).size }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().id
        val beforePiece = bean.getThreadAllocatedBytes(id)
        repeat(PIECE_ASKED) { sink += piecing.root(patch).size }
        val perPiece = (bean.getThreadAllocatedBytes(id) - beforePiece) / PIECE_ASKED
        assertTrue(perPiece <= PIECE_BYTES_EACH, "$perPiece bytes per root Piece")

        val torus = Torus(Frame.WORLD, major = 20.0, minor = 4.0)
        val angle = 0.2
        val basis = ContactSheet.Directions(Vec3(20.0, 0.0, 0.0), Vec3.X, Vec3.Y, Vec3.Z)
        val sheet = ContactSheet(basis, torus, radius = 3.0, cosine = cos(angle), sine = sin(angle), accuracy = 1e-4)
        repeat(SHEET_WARMUP) { sink += assertNotNull(sheet.patch(1.0)).net.size }
        val beforeSheet = bean.getThreadAllocatedBytes(id)
        repeat(SHEET_ASKED) { sink += assertNotNull(sheet.patch(1.0)).net.size }
        val perSheet = (bean.getThreadAllocatedBytes(id) - beforeSheet) / SHEET_ASKED
        assertTrue(perSheet <= SHEET_BYTES_EACH, "$perSheet bytes per ContactSheet.patch(1.0)")
    }

    private var sink = 0.0

    private companion object {
        const val DEGREE = 3
        const val WARMUP = 2_000
        const val ASKED = 20_000
        const val GRID_SPANS = 20
        const val BUILD_WARMUP = 10
        const val PIECE_WARMUP = 500
        const val PIECE_ASKED = 5_000
        const val SHEET_WARMUP = 20
        const val SHEET_ASKED = 100
        const val EVAL_BYTES_EACH = 512L
        const val BUILD_BYTES_PER_SPAN = 2_048L
        const val PIECE_BYTES_EACH = 8_192L
        const val SHEET_BYTES_EACH = 1_500_000L
    }
}
