package dittocad.kernel

import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.showsCutter
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One straight edge of a plate with round ends, rounded without the arcs it runs on into: the cut's flat ends stay
 * standing where the arcs begin, as no wall of the plate stands there to trim them. Asked for only what walls trim, as a
 * fillet already made with such ends is, it is told so before anything is cut.
 */
class FilletEndedByNoWallWorkTest {
    private fun plate() = Solids.extrude(
        Profile(
            ProfileLoop.Path(
                Vec2(-HALF, -ROUND),
                listOf(
                    Segment.LineTo(Vec2(HALF, -ROUND)),
                    Segment.ArcTo(Vec2(HALF, ROUND), Vec2(HALF, 0.0), counterclockwise = true),
                    Segment.LineTo(Vec2(-HALF, ROUND)),
                    Segment.ArcTo(Vec2(-HALF, -ROUND), Vec2(-HALF, 0.0), counterclockwise = true),
                ),
            ),
        ),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Y),
        THICK,
        "plate",
    ).orThrow()

    private fun booleans(work: () -> Unit): Long = BooleanWork.runs.let { before ->
        work()
        BooleanWork.runs - before
    }

    @Test
    fun aFilletNoWallEndsIsNotMadeAgain() {
        val body = plate()
        val edge = body.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.y - ROUND) <= 1e-9 && abs(edge.midpoint.z - THICK) <= 1e-9
        }
        val made = { trimmed: Boolean ->
            CarriedCut.of(body, listOf(edge), Section.Round(1.0), "round", Tolerance.DEFAULT, trimmed = trimmed)
        }
        assertEquals(0L, booleans { assertNull(made(true)) }, "Booleans where no wall can end the fillet")
        assertTrue(booleans { assertNotNull(made(false)).let { assertTrue(it.showsCutter(body, "round")) } } > 0)
    }

    private companion object {
        const val HALF = 10.0
        const val ROUND = 5.0
        const val THICK = 4.0
    }
}
