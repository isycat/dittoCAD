package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The pieces a surface's bends are bounded on keep their bounds, never the derivatives each bound was worked out from:
 * a piece kept its patch with every derivative worked out, against a question few pieces are asked, and the RC buggy's
 * collision search held over a gigabyte of them at once (2026-12-01). Nor the stretch, a copy of its patch or its bound
 * as boxed numbers: a fifth of what each piece held; nor, once halved, its patch, made again from the first's where asked.
 */
class BendPiecesHeldJvmTest {
    private val surface: BSplineSurface = run {
        val knots = List(4) { 0.0 } + List(SIZE - 4) { it + 1.0 } + List(4) { SIZE - 3.0 }
        val net = List(SIZE) { i -> List(SIZE) { j -> Vec3(i.toDouble(), j.toDouble(), 0.6 * sin(i * 1.1) * cos(j * 0.8)) } }
        BSplineSurface(3, 3, knots, knots, net)
    }

    @Test
    fun boundedPiecesKeepNoDerivatives() {
        val span = SIZE - 3.0
        repeat(ASKED) { k ->
            val uv = Vec2(span * ((k * 0.618034) % 1.0), span * ((k * 0.414214) % 1.0))
            surface.bends.bound(surface.point(uv) + Vec3(0.0, 0.0, 0.1), REACH)
        }
        val bends = surface.bends
        assertTrue(retainedOf(bends, "Piece") > 1, "pieces made")
        assertEquals(0, retainedOf(bends, "Numerators"), "derivatives kept with the pieces")
        assertEquals(0, retainedOf(bends, "Stretch"), "the stretch a bound was worked from kept with the pieces")
        assertEquals(0, retainedOf(bends, "Triple"), "bounds kept as boxed numbers")
        // A piece holds its patch until halved, the first of each span always; a half's are made again from it where asked.
        val holding = retainedAll(bends, "Piece").count { piece -> read(piece, "halves") == null || read(piece, "parent") == null }
        assertEquals(holding, retainedOf(bends, "SpanPatch"), "patches kept by pieces already halved, or a copy of one")
    }

    private fun read(of: Any, field: String): Any? = of.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(of)

    private companion object {
        const val SIZE = 9
        const val ASKED = 200
        const val REACH = 0.5
    }
}
