package dittocad.kernel

import dittocad.kernel.blend.Section
import dittocad.kernel.blend.orHollowBevelled
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * A chamfer round the bowed side of a half round island in a groove wider than the chamfer: carried on past its ends, its
 * bevel comes all the way round to itself without leaving the groove, and no length between has to be tried to see so.
 */
class ChamferWholeRoundInAGrooveTest {
    @Test
    fun aBevelThatNeverLeavesItsGrooveIsTriedShortAndLong() {
        val plate = Solids.box(Vec3(6.0, 6.0, 1.0), "plate", Frame(Vec3(-3.0, -3.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val bow = Segment.ArcTo(Vec2(0.0, ISLAND), Vec2(0.0, 0.0), counterclockwise = true)
        val island = ProfileLoop.Path(Vec2(0.0, -ISLAND), listOf(bow, Segment.LineTo(Vec2(0.0, -ISLAND))))
        val ring = Profile(ProfileLoop.Round(Vec2(0.0, 0.0), 4 * ISLAND), listOf(island))
        val groove = Solids.extrude(ring, Frame(Vec3.Z * (1.0 - DEEP), Vec3.X, Vec3.Y), 1.0, "groove").orThrow()
        val body = Booleans.subtract(plate, groove).orThrow()
        val foot = body.edges.single { edge ->
            (edge.curve as? Circle)?.radius?.let { it < 2 * ISLAND } == true && edge.midpoint.z < 1.0 - DEEP / 2
        }
        val refused = Outcome.Failed(Failure(FailureKind.UNSUPPORTED_GEOMETRY, "not made"))
        val before = Booleans.runs
        assertSame(refused, refused.orHollowBevelled(body, listOf(foot), Section.Flat(0.5), "c", Tolerance.DEFAULT))
        assertEquals(CUTS, Booleans.runs - before)
    }

    private companion object {
        const val ISLAND = 0.5
        const val DEEP = 0.1

        /** One that finds the hollow, and one for the bevel at its shortest and one at its longest. */
        const val CUTS = 3L
    }
}
