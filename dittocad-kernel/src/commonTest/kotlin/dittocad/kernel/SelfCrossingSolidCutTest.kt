package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val WIDE = 10.0
private const val HIGH = 6.0
private const val CUT = 2.0
private const val CLEAR = 10.0
private const val SUMS = 1e-9

/**
 * A block one of whose walls runs on through another before it turns back to meet it, as a file's wall does where it
 * was thickened round a fillet tighter than the wall is thick: a public bottle's neck is written so, its two cones
 * through each other for half a millimetre. The solid is the file's, and a cut across the two walls is made: the cut
 * face's edges cross where the walls do, which is the solid's own, carried over as it is. Before, the cut was refused,
 * the faces beside the cut said to pass through each other. Each part is made and the two hold what the block holds.
 */
class SelfCrossingSolidCutTest {
    private val block: Body = Solids.extrude(
        Profile(
            ProfileLoop.Path(
                Vec2(-1.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(WIDE, 0.0)),
                    Segment.LineTo(Vec2(WIDE, WIDE)),
                    Segment.LineTo(Vec2(0.0, WIDE)),
                    // Down the side past where the next wall crosses it, round, and back up through it.
                    Segment.ArcTo(Vec2(0.0, 4.0), Vec2(-20.0, 7.0), counterclockwise = false),
                    Segment.LineTo(Vec2(1.0, 5.0)),
                    Segment.ArcTo(Vec2(-1.0, 7.0), Vec2(15.0, 21.0), counterclockwise = false),
                    Segment.LineTo(Vec2(-1.0, 0.0)),
                ),
            ),
        ),
        Frame.WORLD,
        HIGH,
        "block",
    ).orThrow()

    @Test
    fun aCutAcrossWallsThatPassThroughEachOtherIsMade() {
        val reach = WIDE + 2 * CLEAR
        val tool = Solids.box(Vec3(reach, reach, CUT + CLEAR), "half", Frame(Vec3(-CLEAR, -CLEAR, -CLEAR), Vec3.X, Vec3.Y)).orThrow()
        val (inside, outside) = listOf(Booleans.intersect(block, tool), Booleans.subtract(block, tool))
            .map { assertIs<Outcome.Done<Body>>(it, "the cut: $it").value.properties.volume }
        val whole = block.properties.volume
        assertTrue(abs(inside + outside - whole) <= whole * SUMS, "the parts hold $inside and $outside, the block $whole")
        assertTrue(abs(inside * HIGH - whole * CUT) <= whole * SUMS, "the part below the cut holds $inside of $whole")
    }
}
