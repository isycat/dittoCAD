package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * What a search reads of a B-spline surface's shape is let go once nothing uses it, and read again, the same, when it
 * is asked for: on the RC buggy at rest the shapes the opening collision search read held about 280 MB of a 1.3 GB
 * heap. Those of the surfaces kept stay; the surfaces themselves are never let go. Counted in what is held, never timed.
 */
@Alone
class ShapeForgottenJvmTest {
    private fun surface(lift: Double): BSplineSurface {
        val knots = List(DEGREE) { 0.0 } + List(SPANS + 1) { it.toDouble() } + List(DEGREE) { SPANS.toDouble() }
        val size = SPANS + DEGREE
        val net = List(size) { i -> List(size) { j -> Vec3(i.toDouble(), j.toDouble(), lift + sin(i * 0.9) * cos(j * 0.7)) } }
        return BSplineSurface(DEGREE, DEGREE, knots, knots, net)
    }

    @Test
    fun whatIsReadOfAShapeIsLetGoButWhereKeptAndReadAgainTheSame() {
        val (gone, kept) = surface(0.0) to surface(5.0)
        val at = Vec3(2.0, 2.0, 0.5)
        val before = gone.bends.bound(at, REACH)
        kept.bends.bound(at, REACH)
        assertNotNull(gone.shapeRead.bends, "read once")
        val keptBends = kept.shapeRead.bends
        AtRest.forgetAllBut(setOf<Forgettable>(kept.shapeRead))
        assertNull(gone.shapeRead.bends, "what nothing keeps is let go")
        assertSame(keptBends, kept.shapeRead.bends, "what is kept stays as read")
        assertEquals(before, gone.bends.bound(at, REACH), "read again, the same")
        AtRest.forgetAllBut(emptySet<Forgettable>())
        assertNull(gone.shapeRead.bends, "read again and let go again: it was listed again as it was read")
        assertNull(kept.shapeRead.bends, "kept before, listed still, and let go once no longer kept")
    }

    /** How far a spread of its points lie apart and turn, what meshes' strides are read from, is let go and read again the same. */
    @Test
    fun howASurfacesSpreadTurnsIsLetGoAndReadAgainTheSame() {
        val gone = surface(0.0)
        val strides = { gone.strides(true, 0.0).map { listOf(it.from, it.to, it.length, it.bend) } }
        val before = strides()
        assertNotNull(gone.shapeRead.turns, "read once")
        AtRest.forgetAllBut(emptySet<Forgettable>())
        assertNull(gone.shapeRead.turns, "let go at rest")
        assertEquals(before, strides(), "read again, the same")
    }

    private companion object {
        const val DEGREE = 3
        const val SPANS = 6
        const val REACH = 0.5
    }
}
