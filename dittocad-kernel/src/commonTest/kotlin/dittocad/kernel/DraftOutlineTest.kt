package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.DraftOutline
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertNotNull

/**
 * A block with one upright corner cut out square, so its top is an L with one inward corner, and the top drafted to a
 * plane that crosses it: the plane lies under the top on one side of the crossing and over it on the other.
 */
class DraftOutlineTest {
    private val body = Booleans.subtract(
        box(SIZE, SIZE, HEIGHT),
        box(NOTCH, NOTCH, 2 * HEIGHT, Vec3(NOTCH, NOTCH, -HEIGHT / 2)),
        Tolerance.DEFAULT,
    ).orThrow()
    private val top = body.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }

    /**
     * The walls stand upright all round the top, so what is cut and filled stands over the L itself, inward corner and
     * all: its volume is the L's area times the plane's height over the L's middle.
     */
    @Test
    fun thePieceIsCutAndFilledOverTheWholeLAndNoFurther() {
        val flat = Plane(Frame.fromZ(Vec3(CROSSING, 0.0, HEIGHT), Vec3(-sin(ANGLE), 0.0, cos(ANGLE))))
        val drafted = assertNotNull(DraftOutline(body, top, Tolerance.DEFAULT).across(flat, true), "the L drafted across its top")
        val area = SIZE * SIZE - NOTCH * NOTCH
        val middle = (SIZE * SIZE * SIZE / 2 - NOTCH * NOTCH * (NOTCH + NOTCH / 2)) / area
        val added = area * (middle - CROSSING) * tan(ANGLE)
        assertNear(
            checkedProperties(body).volume + added,
            checkedProperties(drafted).volume,
            1e-9,
            "cut before the crossing, filled after:",
        )
    }

    /**
     * A block with one upright edge rounded: the round stands upright beside the top, so over its arc the piece ends
     * on the round carried on. Its volume is the top's area times the plane's height over the top's middle.
     */
    @Test
    fun thePieceEndsOnARoundWallOverItsArc() {
        val block = box(SIZE, SIZE, HEIGHT)
        val upright = block.edges.single { it.curve is Line && it.midpoint.distanceTo(Vec3(SIZE, SIZE, HEIGHT / 2)) < 1e-9 }
        val rounded = Blends.fillet(block, listOf(upright), ROUND, "round").orThrow()
        val over = rounded.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }
        val flat = Plane(Frame.fromZ(Vec3(CROSSING, 0.0, HEIGHT), Vec3(-sin(ANGLE), 0.0, cos(ANGLE))))
        val drafted =
            assertNotNull(DraftOutline(rounded, over, Tolerance.DEFAULT).across(flat, true), "the rounded block drafted across its top")
        // The corner the round takes off: its square less the quarter disc, each with its own middle.
        val (square, quarter) = ROUND * ROUND to PI * ROUND * ROUND / 4
        val area = SIZE * SIZE - square + quarter
        val moment = SIZE * SIZE * SIZE / 2 - square * (SIZE - ROUND / 2) + quarter * (SIZE - ROUND + 4 * ROUND / (3 * PI))
        val added = (moment - area * CROSSING) * tan(ANGLE)
        assertNear(
            checkedProperties(rounded).volume + added,
            checkedProperties(drafted).volume,
            1e-9,
            "cut before the crossing, filled after:",
        )
    }

    /**
     * The rounded block with a square hole through it between the round and the round's chord: the round's piece is
     * put on within the outer edge alone, so the hole's walls still bound what is filled and nothing stands over it.
     */
    @Test
    fun aRoundOfTheOuterEdgeCoversNoHoleAgain() {
        val block = box(SIZE, SIZE, HEIGHT)
        val upright = block.edges.single { it.curve is Line && it.midpoint.distanceTo(Vec3(SIZE, SIZE, HEIGHT / 2)) < 1e-9 }
        val rounded = Blends.fillet(block, listOf(upright), ROUND, "round").orThrow()
        val holed = Booleans.subtract(
            rounded,
            box(HOLE, HOLE, 2 * HEIGHT, Vec3(HOLE_AT, HOLE_AT, -HEIGHT / 2)),
            Tolerance.DEFAULT,
        ).orThrow()
        val over = holed.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }
        val flat = Plane(Frame.fromZ(Vec3(CROSSING, 0.0, HEIGHT), Vec3(-sin(ANGLE), 0.0, cos(ANGLE))))
        val drafted =
            assertNotNull(DraftOutline(holed, over, Tolerance.DEFAULT).across(flat, true), "the holed block drafted across its top")
        val (square, quarter, hole) = Triple(ROUND * ROUND, PI * ROUND * ROUND / 4, HOLE * HOLE)
        val area = SIZE * SIZE - square + quarter - hole
        val moment = SIZE * SIZE * SIZE / 2 - square * (SIZE - ROUND / 2) + quarter * (SIZE - ROUND + 4 * ROUND / (3 * PI)) -
            hole * (HOLE_AT + HOLE / 2)
        assertNear(
            checkedProperties(holed).volume + (moment - area * CROSSING) * tan(ANGLE),
            checkedProperties(drafted).volume,
            1e-9,
            "nothing filled over the hole:",
        )
    }

    /**
     * A block with a round groove along its top, its axis in the top's plane: the groove falls square from the half of
     * the top before it, along a line of its own. The piece keeps out of the groove carried on over the top, so it
     * ends where the plane meets the groove's round: in section a wedge under the plane less the part of the disc.
     */
    @Test
    fun thePieceEndsOnARoundWallMetAlongItsOwnLine() {
        val along = Frame.fromZ(Vec3(GROOVE + ROUND, -HEIGHT, HEIGHT), Vec3(0.0, 1.0, 0.0))
        val groove = Solids.cylinder(ROUND, SIZE + 2 * HEIGHT, "groove", along).orThrow()
        val grooved = Booleans.subtract(box(SIZE, SIZE, HEIGHT), groove, Tolerance.DEFAULT).orThrow()
        val before = grooved.faces.single {
            it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 && it.bounds.min.x < 1e-9
        }
        val flat = Plane(Frame.fromZ(Vec3(CROSSING, 0.0, HEIGHT), Vec3(-sin(ANGLE), 0.0, cos(ANGLE))))
        val drafted =
            assertNotNull(DraftOutline(grooved, before, Tolerance.DEFAULT).across(flat, true), "the grooved block drafted across its top")
        // Past the groove's edge by u the plane stands (u + lead) * slope high and the round sqrt(2 * ROUND * u - u * u).
        val (slope, lead) = tan(ANGLE) to GROOVE - CROSSING
        val half = ROUND - lead * slope * slope
        val met = (half - sqrt(half * half - (1 + slope * slope) * lead * lead * slope * slope)) / (1 + slope * slope)
        val left = ROUND - met
        val disc = (PI * ROUND * ROUND / 2 - left * sqrt(ROUND * ROUND - left * left) - ROUND * ROUND * asin(left / ROUND)) / 2
        val section = ((lead + met) * (lead + met) - CROSSING * CROSSING) * slope / 2 - disc
        assertNear(
            checkedProperties(grooved).volume + section * SIZE,
            checkedProperties(drafted).volume,
            1e-9,
            "cut before the crossing, filled after as far as the groove's round:",
        )
    }

    private companion object {
        const val ROUND = 3.0
        const val HOLE = 0.4
        const val HOLE_AT = 18.6
        const val GROOVE = 10.0
        const val SIZE = 20.0
        const val NOTCH = 10.0
        const val HEIGHT = 10.0
        const val CROSSING = 4.0
        const val ANGLE = PI / 60
    }
}
