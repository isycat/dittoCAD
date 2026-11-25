package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet moved is the fillet of the radius whose middle lies where the move takes it, and a round on a shallow corner
 * grows by many times as much as it is moved. Round the outside corner of a hollow box, grown past what its wall holds,
 * it would open a hole through the wall: a move adds and cuts no face, so it is refused, saying the radius the fillet
 * grew to (decisions.md 20; the cut bench's cup, whose handle rounds take the cup's outside round through its wall).
 */
class FilletGrownThroughItsWallTest {
    @Test
    fun aFilletGrownThroughItsWallIsRefusedSayingTheRadius() {
        val body = hollow()
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.message }, "the part")
        val round = outerRound(body)
        val little = Shells.moveFace(body, round.name, -SMALL)
        assertTrue(little is Outcome.Done, "a little larger is made: $little")
        assertEquals(body.faces.size, little.value.faces.size, "with its faces")
        val moved = Shells.moveFace(body, round.name, -FAR)
        assertTrue(moved is Outcome.Failed, "refused")
        val said = moved.failure.message
        assertTrue("from 3 mm to " in said && "hole through" in said, "says the radius it grew to and why: $said")
    }

    /** A box rounded along one upright edge, hollow inside to walls thinner than the round, open through a hole in its top. */
    private fun hollow(): Body {
        val box = Solids.box(Vec3(SIZE, SIZE, SIZE), "p").orThrow()
        val upright = box.edges.single { edge ->
            val (a, b) = edge.startVertex.position to edge.endVertex.position
            abs(a.x) < 1e-9 && abs(b.x) < 1e-9 && abs(a.y) < 1e-9 && abs(b.y) < 1e-9
        }
        val rounded = Blends.fillet(box, listOf(upright), RADIUS, "f").orThrow()
        val inside = SIZE - 2 * WALL
        val hollow = Solids.box(Vec3(inside, inside, inside), "h", Frame.WORLD.copy(origin = Vec3(WALL, WALL, WALL))).orThrow()
        val hole = Solids.box(
            Vec3(HOLE, HOLE, 2 * WALL),
            "o",
            Frame.WORLD.copy(origin = Vec3(SIZE / 2, SIZE / 2, SIZE - 2 * WALL)),
        ).orThrow()
        return Booleans.subtract(Booleans.subtract(rounded, hollow).orThrow(), hole).orThrow()
    }

    private fun outerRound(body: Body): Face = body.faces.single { it.surface is Cylinder }

    private companion object {
        const val SIZE = 30.0
        const val RADIUS = 3.0
        const val WALL = 2.0
        const val HOLE = 5.0

        // In by these, a quarter round grows by about 2.4 times as much: to about 3.2 mm, and to about 10 mm.
        const val SMALL = 0.1
        const val FAR = 2.9
    }
}
