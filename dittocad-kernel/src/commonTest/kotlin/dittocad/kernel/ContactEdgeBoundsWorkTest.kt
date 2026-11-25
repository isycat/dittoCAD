package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.ContactWork
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The box of an edge on a fillet's contact with a round: its extremes along X, Y and Z are searched over the same
 * pieces, halved alike, so each of the contact's tangents is measured once for all three, not once for each. A new
 * fillet face's box asked this way cost about 30 ms on a motor's housing, three times what one tangent each costs.
 */
class ContactEdgeBoundsWorkTest {
    private val round = Torus(Frame.WORLD, MAJOR, MINOR)
    private val centres = Circle(Frame(Vec3(0.0, 0.0, (MINOR + BALL) * sin(LEAN)), Vec3.X, Vec3.Y), MAJOR + (MINOR + BALL) * cos(LEAN))
    private val contact = ContactCurve(centres, round)

    @Test
    fun aContactEdgesBoxMeasuresEachTangentOnce() {
        val edge = Edge(contact, FROM, TO, Vertex(contact.point(FROM)), Vertex(contact.point(TO)))
        val before = ContactWork.rates
        val box = edge.bounds
        val asked = ContactWork.rates - before
        val beforeApart = ContactWork.rates
        val apart = listOf(Vec3.X, Vec3.Y, Vec3.Z).flatMap { contact.extremes(it, FROM, TO) }
        val askedApart = ContactWork.rates - beforeApart
        assertEquals(Aabb.of((listOf(FROM, TO) + apart).map(contact::point)), box, "the box is the one each axis's extremes give")
        // Each of the pieces' ends is measured once, not once for each axis.
        assertTrue(asked <= askedApart - 2 * PIECE_ENDS, "the box took $asked tangents, the axes apart $askedApart")
        assertTrue(asked <= RATES, "the box took $asked tangents")
    }

    private companion object {
        const val MAJOR = 12.0
        const val MINOR = 0.8
        const val BALL = 4.8
        const val LEAN = 0.4
        const val FROM = 0.3
        const val TO = 2.5
        const val PIECE_ENDS = 65

        // 73 405 measured once for each axis.
        const val RATES = 68_000L
    }
}
