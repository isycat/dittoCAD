package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.coneSolid
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/** A pocket's round wall between a flat wall and a boss, drafted about the flat wall so far that it passes the boss clear. */
class DraftFillsToTheNextWallTest {
    private val about = box(SIZE, WIDTH, HEIGHT + FLOOR + 1, Vec3(0.0, 0.0, -FLOOR)).bounds
    private val pocket = Booleans.subtract(
        box(POCKET, DEPTH, HEIGHT + 1, Vec3(0.0, NEAR, 0.0)),
        checkNotNull(coneSolid(Cone(Frame.WORLD, RADIUS, -tan(TAPER)), about, SIZE, "cone", Tolerance.DEFAULT)),
    ).orThrow()
    private val boss = cylinder(BOSS, HEIGHT + 2, Frame(Vec3(BOSS_X, BOSS_Y, -1.0), Vec3.X, Vec3.Y))
    private val body = Booleans.subtract(
        box(SIZE, WIDTH, HEIGHT + FLOOR, Vec3(0.0, 0.0, -FLOOR)),
        Booleans.subtract(pocket, boss).orThrow(),
    ).orThrow()

    @Test
    fun aRoundWallDraftedPastTheBossBesideItRunsOnToTheFarWall() {
        val wall = body.faces.filter { it.surface is Cone }.minBy { it.bounds.min.y }
        val drafted = Shells.draft(body, setOf(wall.name), ANGLE, Frame(Vec3(0.0, NEAR, 0.0), Vec3.Z, Vec3.X)).orThrow()
        val added = checkedProperties(drafted).volume - checkedProperties(body).volume
        assertNear(filled(), added, 1e-5, "all between the drafted wall, the old one and the boss filled in:")
        assertEquals(body.faces.size - 2, drafted.faces.size, "the boss's side and the round wall past it are buried")
    }

    /** The area filled at each height, summed over the height by Simpson's rule. */
    private fun filled(): Double = HEIGHT / 6 * (filledAt(0.0) + 4 * filledAt(HEIGHT / 2) + filledAt(HEIGHT))

    private fun filledAt(z: Double): Double {
        val radius = RADIUS - z * tan(TAPER)
        val hinge = sqrt(radius * radius - NEAR * NEAR)
        val lean = tan(ANGLE) / cos(atan(radius * tan(TAPER) / hinge))
        return hinge * DEPTH - lean * DEPTH * DEPTH / 2 - (underArc(radius, NEAR + DEPTH) - underArc(radius, NEAR)) - bossPast(radius)
    }

    private fun underArc(radius: Double, y: Double) = (y * sqrt(radius * radius - y * y) + radius * radius * asin(y / radius)) / 2

    /** The part of the boss's circle outside the round wall's: the circle less the lens the two share. */
    private fun bossPast(radius: Double): Double {
        val apart = sqrt(BOSS_X * BOSS_X + BOSS_Y * BOSS_Y)
        val onWall = (apart * apart + radius * radius - BOSS * BOSS) / (2 * apart)
        fun segment(r: Double, to: Double) = r * r * acos(to / r) - to * sqrt(r * r - to * to)
        return PI * BOSS * BOSS - segment(radius, onWall) - segment(BOSS, apart - onWall)
    }

    private companion object {
        const val SIZE = 30.0
        const val WIDTH = 18.0
        const val HEIGHT = 4.0
        const val FLOOR = 2.0
        const val POCKET = 26.0
        const val NEAR = 4.0
        const val DEPTH = 10.0
        const val RADIUS = 20.0
        const val TAPER = PI / 180
        const val BOSS = 1.5
        const val BOSS_X = 17.4
        const val BOSS_Y = 9.0
        const val ANGLE = PI / 60
    }
}
