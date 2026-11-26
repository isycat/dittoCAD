package dittocad.model

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.evaluation.Locating
import kotlin.math.PI
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A rotation solved again where it already stands comes out as it is written, never as the other way to write the same
 * turn: near a quarter turn about Y, where A and C turn about nearly one line, the two ways flipped each time an aimed
 * plane was solved, so its links were never held (CON-03).
 */
class RotationNearTest {
    @Test
    fun aRotationWrittenComesBackAsWritten() {
        val random = Random(SEED)
        val written = listOf(
            degrees(-90.0, -89.9989, 99.4623),
            degrees(90.0, -89.9986, -80.5377),
            degrees(9.462322208, -90.0, 0.0),
            degrees(30.0, 90.0, -45.0),
            degrees(0.0, 0.0, 0.0),
            degrees(170.0, -10.0, -175.0),
        ) + List(SAMPLES) {
            val near = random.nextInt(3) == 0
            Vec3(
                turnOf(random),
                if (near) {
                    (if (random.nextBoolean()) 1 else -1) * (PI / 2 - 1e-6 - random.nextDouble() * 1e-4)
                } else {
                    turnOf(random) /
                        2
                },
                turnOf(random),
            )
        }
        for (angles in written) {
            val again = Locating.rotationNear(Locating.turnOf(angles), angles)
            assertTrue((again - angles).length <= SAME, "$angles came back as $again")
        }
    }

    @Test
    fun itTurnsAsTheTurnItIsFoundFrom() {
        val random = Random(SEED)
        repeat(SAMPLES) {
            val turn = Locating.turnOf(Vec3(turnOf(random), turnOf(random) / 2, turnOf(random)))
            val found = Locating.turnOf(Locating.rotationNear(turn, Vec3(turnOf(random), turnOf(random), turnOf(random))))
            assertTrue(apart(turn, found) <= SAME, "turns as $turn, not $found")
        }
    }

    private fun turnOf(random: Random) = (random.nextDouble() * 2 - 1) * PI

    private fun degrees(a: Double, b: Double, c: Double) = Vec3(a, b, c) * (PI / HALF_TURN)

    private fun apart(one: Transform, other: Transform) =
        (one.row0 - other.row0).length + (one.row1 - other.row1).length + (one.row2 - other.row2).length

    private companion object {
        const val SEED = 7
        const val SAMPLES = 2000
        const val SAME = 1e-9
        const val HALF_TURN = 180.0
    }
}
