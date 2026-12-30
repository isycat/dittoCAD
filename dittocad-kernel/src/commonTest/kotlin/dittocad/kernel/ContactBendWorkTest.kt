package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ContactBendWorkTest {
    private val round = Cylinder(Frame.WORLD, 1.0)
    private val origin = Vec3(1.25, 0.5, 0.0)

    private fun reads(spans: Int): Long {
        val ends = (0..spans).map(Int::toDouble)
        val knots = listOf(ends.first()) + ends + ends.last()
        val spine = BSplineCurve(1, knots, ends.map { origin + Vec3.Y * it })
        val contact = ContactCurve(spine, round)
        val before = spine.evaluations
        val pieces = contact.pieces(0.0 to 1.0)
        val asked = spine.evaluations - before
        val direct = ContactCurve(Line(origin, Vec3.Y), round)
        assertEquals(direct.pieces(0.0 to 1.0), pieces)
        assertTrue(pieces.all { it.third.isFinite() && it.third > 0.0 })
        assertEquals(2L * pieces.size + 1L, asked)
        return asked
    }

    @Test
    fun eachContactPieceReadsItsMiddleAndSharesItsEndsWithItsNeighbours() {
        assertEquals(reads(10), reads(1_000))
    }
}
