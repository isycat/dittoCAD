package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test

private const val ROUND = 3.88

/** Where the round runs into the wall y = 10: its axis lies above it. */
private const val TANGENT_X = 40.0 - ROUND

/** The area of the round within the tolerance of the wall that the hole's rim parts, in square millimetres. */
private const val SLIVER_AREA = 0.08 * 0.6

/** The tolerance a file's part is worked at where its edges lie a micron off its faces, as a 3D-printed case's do. */
private val FILE = Tolerance(linear = 1.185e-3)

/**
 * A pocket's upright inside corner filled as a round, beside a hole through the wall that reaches 0.08 mm past where
 * the round runs into the wall: there the round lies within the tolerance of the wall, and the hole's rim on the wall
 * cuts the fill's cylinder and its wall side alike into two pieces bounded by the same three edges, the two sides of a
 * sliver of the fill a micron thick. Both were kept, three faces met at the rim, and taking the hole out of the filled
 * corner again failed: the nozzle case's floor round could not be moved inward.
 */
class RoundCuspHoleTest {
    private fun box(size: Vec3, at: Vec3, name: String) = Solids.box(size, name, Frame(at, Vec3.X, Vec3.Y), FILE).orThrow()

    private fun cylinder(radius: Double, height: Double, frame: Frame, name: String) =
        Solids.cylinder(radius, height, name, frame, FILE).orThrow()

    private val hole = cylinder(2.2, 8.0, Frame(Vec3(34.0, 4.0, 8.0), Vec3.Z, Vec3.X), "hole")

    private val fill: Body = Booleans.subtract(
        box(Vec3(ROUND, ROUND, 5.0), Vec3(TANGENT_X, 10.0, 3.0), "corner"),
        cylinder(ROUND, 7.0, Frame(Vec3(TANGENT_X, 10.0 + ROUND, 2.0), Vec3.X, Vec3.Y), "round"),
        FILE,
    ).orThrow()

    private fun volume(body: Body) = MassProperties.of(body).volume

    @Test
    fun theHoleIsCutFromTheFilledCornerAgain() {
        val block = box(Vec3(20.0, 16.0, 8.0), Vec3(26.0, 4.0, 0.0), "block")
        val pocketed = Booleans.subtract(block, box(Vec3(14.0, 10.0, 6.0), Vec3(26.0, 10.0, 3.0), "pocket"), FILE).orThrow()
        val filled = Booleans.union(Booleans.subtract(pocketed, hole, FILE).orThrow(), fill, FILE).orThrow()
        val whole = volume(Booleans.subtract(filled, hole, FILE).orThrow())
        val cut = volume(Booleans.subtract(filled, Booleans.intersect(fill, hole, FILE).orThrow(), FILE).orThrow())
        // Within the volume of a sliver the tolerance thick over the 0.08 by 0.6 mm where the hole's rim lies on the round.
        assertNear(
            whole,
            cut,
            relative = SLIVER_AREA * FILE.linear / whole,
            what = "the hole's piece in the fill takes what the whole hole takes:",
        )
    }
}
