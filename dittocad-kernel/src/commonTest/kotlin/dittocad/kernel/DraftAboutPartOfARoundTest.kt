package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.halfSpaceBox
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A round bar drafted about a plane that leans to its axis, where only pieces of the bar's edge lie in that plane. The
 * bar drafts as one, whichever pieces are left: cut before the draft or after it, the same solid comes out.
 */
class DraftAboutPartOfARoundTest {
    private val along = Vec3(cos(LEAN), 0.0, -sin(LEAN))
    private val neutral = Frame(Vec3(0.0, 0.0, HEIGHT), along, Vec3.Y)
    private val bar = cylinder(RADIUS, 2 * HEIGHT)

    private fun drafted(body: Body): Body {
        val round = body.faces.single { it.surface is Cylinder }
        return Shells.draft(body, setOf(round.name), ANGLE, neutral).orThrow()
    }

    private fun assertDraftsAsOne(whole: Body, cut: Body) {
        val volume = { body: Body -> checkedProperties(body).volume }
        val before = drafted(Booleans.subtract(whole, cut).orThrow())
        val after = Booleans.subtract(drafted(whole), cut).orThrow()
        assertTrue(volume(after) - volume(Booleans.subtract(whole, cut).orThrow()) > 1.0, "the draft adds to the bar")
        assertNear(volume(after), volume(before), 1e-3, "drafted after the cut as before it:")
    }

    /** A slot across the top leaves the edge in two pieces round one ellipse. */
    @Test
    fun aRoundWhoseEdgeASlotPartsDraftsAboutAllOfIt() {
        val above = Plane(neutral)
        val whole = Booleans.subtract(
            bar,
            checkNotNull(halfSpaceBox(above, true, bar.bounds to HEIGHT, "above", Tolerance.DEFAULT)),
        ).orThrow()
        assertDraftsAsOne(whole, box(4 * RADIUS, 2.0, 2 * HEIGHT, Vec3(-2 * RADIUS, -1.0, HEIGHT - RADIUS)))
    }

    /** A notch in the bar's side has the leaning floor the bar is drafted about, a short way round it. */
    @Test
    fun aRoundWithAShortPieceOfItsEdgeDraftsAllRound() {
        val column = box(RADIUS, 3.0, 2 * HEIGHT, Vec3(RADIUS / 2, -1.5, HEIGHT / 2))
        val notch = Booleans.intersect(
            column,
            checkNotNull(halfSpaceBox(Plane(neutral), true, column.bounds to HEIGHT, "over", Tolerance.DEFAULT)),
        ).orThrow()
        assertDraftsAsOne(bar, notch)
    }

    private companion object {
        const val RADIUS = 10.0
        const val HEIGHT = 20.0
        const val LEAN = PI / 18
        const val ANGLE = PI / 60
    }
}
