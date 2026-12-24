package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

private const val RADIUS = 0.5
private const val HEIGHT = 0.1
private const val LENGTH = 2.0
private const val TURN = PI / 180
private const val SHORT = 0.15
private const val BEND = PI / 3

/** A letter lower than the fillet: past each end of the picked edge its wall turns away by one degree. */
class RollPastLowWallEndTest {
    /** How far from the rim the ball passing through it rests on the floor. */
    private val reach = sqrt(HEIGHT * (2 * RADIUS - HEIGHT))

    /** The height the fill stands at [d] from the rim. */
    private fun fill(d: Double) = RADIUS - sqrt(RADIUS * RADIUS - (reach - d) * (reach - d))

    private fun integral(to: Double, f: (Double) -> Double): Double = (0 until 2000).sumOf { k ->
        val (a, b) = to * k / 2000 to to * (k + 1) / 2000
        (b - a) / 6 * (f(a) + 4 * f((a + b) / 2) + f(b))
    }

    /** The volume swung through [angle] round the rim's end, no wall in the way nearer than the reach. */
    private fun swung(angle: Double) = angle * integral(reach) { it * fill(it) }

    private fun check(outline: List<Vec2>, ends: Double) {
        val plate = Solids.extrude(
            Profile.polygon(listOf(Vec2(-9.0, -9.0), Vec2(9.0, -9.0), Vec2(9.0, 9.0), Vec2(-9.0, 9.0))),
            Frame(-Vec3.Z, Vec3.X, Vec3.Y),
            1.0,
            "plate",
        ).orThrow()
        val letter = Solids.extrude(Profile.polygon(outline), Frame.WORLD, HEIGHT, "letter").orThrow()
        val model = Booleans.union(plate, letter).orThrow()
        val picked = model.edges.single { it.midpoint.distanceTo(Vec3(LENGTH / 2, 0.0, 0.0)) <= 1e-9 }
        val made = Blends.fillet(model, listOf(picked), RADIUS, "round").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        assertEquals(3, made.faces.size - model.faces.size + 1, "the wall gone, the round and its two swings made")
        assertNear(LENGTH * integral(reach, ::fill) + ends, made.properties.volume - model.properties.volume, 1e-7, "volume:")
    }

    private fun way(angle: Double) = Vec2(cos(angle), sin(angle))

    @Test
    fun theBallSwingsRoundTheRimsEndsToTheNextWalls() {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(LENGTH, 0.0), Vec2(LENGTH, 0.0) + way(TURN) * 1.0, Vec2(1.0, 3.0), way(PI - TURN) * 1.0)
        check(outline, 2 * swung(PI / 2 + TURN))
    }

    @Test
    fun theSwingGoesOnOverAWallShorterThanItsReach() {
        val end = Vec2(LENGTH, 0.0)
        val bend = end + way(TURN) * SHORT
        val outline = listOf(Vec2(0.0, 0.0), end, bend, bend + way(TURN + BEND) * 2.0, Vec2(1.0, 4.0), way(PI - TURN) * 1.0)
        // Past the short wall the fill lies between the line of the next one and the reach.
        val beyond = integral(BEND) { angle ->
            val wall = SHORT * sin(BEND) / sin(BEND - angle.coerceAtMost(BEND - 1e-12))
            if (wall >= reach) 0.0 else integral(reach) { it * fill(it) } - integral(wall) { it * fill(it) }
        }
        check(outline, 2 * swung(PI / 2 + TURN) + beyond)
    }
}
