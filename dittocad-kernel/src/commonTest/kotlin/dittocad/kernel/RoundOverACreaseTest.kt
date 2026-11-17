package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet whose end stands on several faces at once comes off (the door stop's upright radius 4 fillet, which ends on
 * a floor, the small fillet at the floor's edge and the round below it, was refused: "the offsets of the faces round a
 * corner do not meet at one point").
 */
class RoundOverACreaseTest {
    /** A bar along x whose top falls away in two slopes, the first narrow, with creases at y = 1 and y = 3. */
    private val bar: Body = Solids.extrude(
        Profile.polygon(listOf(Vec2(-30.0, 0.0), Vec2(30.0, 0.0), Vec2(30.0, 10.0), Vec2(3.0, 16.0), Vec2(1.0, 20.0), Vec2(-30.0, 20.0))),
        Frame(Vec3(-30.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0)),
        60.0,
        "bar",
    ).orThrow()

    /** A post standing in the bar, its upright edge at (0, 4.5) over the second slope. */
    private val post: Body =
        Solids.box(Vec3(20.0, 14.5, 35.0), "post", Frame(Vec3(0.0, -10.0, 5.0), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))).orThrow()

    /**
     * The post's upright edge rounded by 4: the fillet runs from y = 0.5 to y = 4.5 and so stands on the top, the narrow
     * slope and the wide one. Taken off, the post's two sides meet again and the body is the bar with the sharp post.
     */
    @Test
    fun aFilletStandingOnThreeFacesComesOff() {
        val upright = post.edges.filter { edge ->
            listOf(edge.startVertex, edge.endVertex).all { abs(it.position.x) < 1e-9 && abs(it.position.y - 4.5) < 1e-9 }
        }
        val rounded = Booleans.union(bar, Blends.fillet(post, upright, 4.0, "round").orThrow()).orThrow()
        val fillet = rounded.faces.single { it.surface is Cylinder }
        assertEquals(6, fillet.edges.size, "the fillet's two rails, its top and the three faces it stands on")
        val begun = MoveWork.begun
        val sharp = Rounds.remove(rounded, setOf(fillet.name)).orThrow()
        // The corner the fillet closes to is split a way at a time: few bodies are begun on to find the way that holds.
        assertTrue(MoveWork.begun - begun <= BEGUN, "${MoveWork.begun - begun} bodies begun on to take the fillet off")
        assertEquals(rounded.faces.size - 1, sharp.faces.size)
        assertNear(
            checkedProperties(Booleans.union(bar, post).orThrow()).volume,
            checkedProperties(sharp).volume,
            relative = 1e-9,
            what = "the bar with the sharp post",
        )
    }

    private companion object {
        /** The body, and for each of three ways at most the corner split and what is left of it split again; three were begun on when written. */
        const val BEGUN = 6L
    }
}
