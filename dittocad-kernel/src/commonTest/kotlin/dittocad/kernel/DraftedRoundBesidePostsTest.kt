package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.DraftThrough
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * A boss's rounded corner drafted flat, on a plate where posts stand too. The cut stops at the plate, and at a wall square
 * to the side the round runs into: what else stands on the plate has no say in it, and costs it nothing.
 */
class DraftedRoundBesidePostsTest {
    /** A boss from (0, 0) to (12, 12), its corner at the origin rounded. */
    private val cornered = Profile(
        ProfileLoop.Path(
            Vec2(RADIUS, 0.0),
            listOf(
                Segment.LineTo(Vec2(SIDE, 0.0)),
                Segment.LineTo(Vec2(SIDE, SIDE)),
                Segment.LineTo(Vec2(0.0, SIDE)),
                Segment.LineTo(Vec2(0.0, RADIUS)),
                Segment.ArcTo(Vec2(RADIUS, 0.0), Vec2(RADIUS, RADIUS), true),
            ),
        ),
    )

    /** The boss on its plate, with [posts] square posts standing in line past it. */
    private fun body(posts: Int): Body {
        fun raised(profile: Profile, name: String) =
            Solids.extrude(profile, Frame(Vec3(0.0, 0.0, PLATE), Vec3.X, Vec3.Y), HEIGHT, name).orThrow()
        val plate = Solids.extrude(Profile.rectangle(90.0, 30.0), Frame(Vec3(-10.0, -10.0, 0.0), Vec3.X, Vec3.Y), PLATE, "plate").orThrow()
        val standing = (1..posts).map { post ->
            val x = SIDE + 5.0 * post
            raised(Profile.polygon(listOf(Vec2(x, 2.0), Vec2(x + 3.0, 2.0), Vec2(x + 3.0, 5.0), Vec2(x, 5.0))), "post$post")
        }
        return (listOf(raised(cornered, "corner")) + standing).fold(plate) { whole, piece -> Booleans.union(whole, piece).orThrow() }
    }

    /** How many pairs of faces the draft of the corner of [body] looks at, its shape checked. */
    private fun pairsMet(body: Body): Long {
        val round = body.faces.single { it.surface is Cylinder }
        // The plane through the round's edge on the side x = 0, leaning 3 degrees from square to that side.
        val leaning = Plane(Frame.fromZ(Vec3(0.0, RADIUS, PLATE), Vec3(-sin(ANGLE), -cos(ANGLE), 0.0)))
        val before = BooleanWork.pairs
        val drafted = assertNotNull(DraftThrough(body, round, Tolerance.DEFAULT).further(body, leaning, true))
        val met = BooleanWork.pairs - before
        // Over the corner the quarter disc goes, but for the wedge the flat face leaves above the plate's far side.
        val taken = HEIGHT * (PI * RADIUS * RADIUS / 4 - RADIUS * RADIUS * tan(ANGLE) / 2)
        assertNear(taken, checkedProperties(body).volume - checkedProperties(drafted).volume, 1e-9, "the corner cut away:")
        assertEquals(body.faces.size + 1, drafted.faces.size, "a wall added where the side runs on, and no other face")
        return met
    }

    @Test
    fun theCutLooksAtNothingPastTheCorner() = assertEquals(pairsMet(body(posts = 1)), pairsMet(body(posts = 8)))

    private companion object {
        const val PLATE = 10.0
        const val HEIGHT = 8.0
        const val SIDE = 12.0
        const val RADIUS = 2.0
        const val ANGLE = 3 * PI / 180
    }
}
