package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A contact curve's box holds the curve where it reaches furthest at a place two of its bounded pieces meet. The curve
 * is the inner edge of a wall under one groove of a knurled nut: the groove's end edge from the file moved onto the
 * wall's cylinder. Its box stopped 0.011 mm short of where it reaches furthest, and a union of two such walls missed
 * the cut beside it.
 */
class ContactExtremeAtAJoinTest {
    @Test
    fun theFurthestPointWherePiecesMeetIsInTheBox() {
        val contact = ContactCurve(spine, wall)
        val reached = contact.outermost(listOf(Vec3.X, Vec3.Y, Vec3.Z), FROM, TO) + listOf(FROM, TO)
        val box = Aabb.of(reached.map(contact::point))
        val spans = spine.knots.zipWithNext().filter { (a, b) -> b > a }
        val samples = spans.flatMap { (a, b) -> (0..STEPS).map { a + (b - a) * it / STEPS } }
        samples.map(contact::point).forEach { p ->
            assertTrue(box.contains(p, 1e-9), "$p lies outside the box $box")
        }
    }

    private val spine = BSplineCurve(
        3,
        listOf(
            -2.81681712994612E-4, -2.81681712994612E-4, -2.81681712994612E-4, -2.81681712994612E-4,
            0.0, 0.0, 0.0, 0.00531774796176962,
            0.00531774796176962, 0.0106354959235392, 0.0106354959235392, 0.0142551495847204,
            0.0142551495847204, 0.0178748032459015, 0.0178748032459015, 0.0214944569070827,
            0.0214944569070827, 0.0251141105682638, 0.0251141105682638, 0.0304318585300334,
            0.0304318585300334, 0.0357496064918031, 0.0357496064918031, 0.036031286446246,
            0.036031286446246, 0.036031286446246, 0.036031286446246,
        ),
        listOf(
            Vec3(-3.5, -1.0449854378434, -2.27112426667834),
            Vec3(-3.50066984535435, -1.04469327353592, -2.27052134681209),
            Vec3(-3.50133687047599, -1.04440845810004, -2.26991814995427),
            Vec3(-3.50200080064064, -1.04413094398805, -2.26931500056881),
            Vec3(-3.51453485278867, -1.03889187437399, -2.25792840262085),
            Vec3(-3.52813033417467, -1.03544478752968, -2.24455492251757),
            Vec3(-3.55384917516866, -1.03460118946719, -2.21659240107262),
            Vec3(-3.56598215400245, -1.03716036011484, -2.20201356346803),
            Vec3(-3.58243788831244, -1.04687112353375, -2.17915675384265),
            Vec3(-3.5887889802208, -1.05282678614412, -2.16924450034274),
            Vec3(-3.59756681785587, -1.06880934420453, -2.151615464863),
            Vec3(-3.6, -1.07882674928353, -2.14389328596716),
            Vec3(-3.6, -1.10032764946629, -2.132938030137),
            Vec3(-3.59756681785587, -1.11246310639831, -2.12937276205909),
            Vec3(-3.5887889802208, -1.13611960761767, -2.12680468804177),
            Vec3(-3.58243788831244, -1.14763943980166, -2.12781273220144),
            Vec3(-3.56598215400245, -1.17183883075192, -2.13339145517945),
            Vec3(-3.55384917516866, -1.18513760089706, -2.13989026837354),
            Vec3(-3.52813033417467, -1.2072639014516, -2.15700871126477),
            Vec3(-3.51453485278867, -1.21605712731863, -2.16765819747944),
            Vec3(-3.50133687462094, -1.22251446808443, -2.17916860051105),
            Vec3(-3.50066984927523, -1.22283505445859, -2.17975357141322),
            Vec3(-3.5, -1.22315109885537, -2.18034432816674),
        ),
    )

    private val wall = Cylinder(
        Frame(
            Vec3(-6.39478167062086E-17, -1.13497624934887, -2.22751631047092),
            Vec3(0.0, -0.4539904997395469, -0.8910065241883678),
            Vec3(0.0, -0.8910065241883678, 0.4539904997395469),
        ),
        0.5999999999999999,
    )

    private companion object {
        const val FROM = -2.81681712994612E-4
        const val TO = 0.036031286446246
        const val STEPS = 200
    }
}
