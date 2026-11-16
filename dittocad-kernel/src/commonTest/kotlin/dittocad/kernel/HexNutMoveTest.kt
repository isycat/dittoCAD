package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Report 410: a hex nut's flats moved out and in (the Wabeco assembly's "Ecrou H M8", whose twelve flat moves all came
 * out wrong). A regular hexagon is also a triangle with its corners cut off, so each flat could be read as a chamfer of
 * the corner its two neighbours would meet in; it is not one, being no narrower than they are, and moves as a face:
 * its neighbours run on to meet it. Its bore, written in two halves as files write it, keeps both halves and their
 * names, which no Boolean merges, and every move taken back gives the nut it started as.
 */
class HexNutMoveTest {
    /** A nut of flats [SIDE] long and [TALL] high, bored [BORE] round through, the bore's wall in two halves. */
    private fun nut(): Body {
        val corners = (0 until 6).map { Vec2(SIDE * cos(it * PI / 3), SIDE * sin(it * PI / 3)) }
        val hexagon = Profile(ProfileLoop.Path(corners.first(), (corners.drop(1) + corners.first()).map(Segment::LineTo)))
        val prism = Solids.extrude(hexagon, Frame.WORLD, TALL, "nut").orThrow()
        val bored = Booleans.subtract(prism, cylinder(BORE, 3 * TALL, Frame.WORLD.copy(origin = Vec3(0.0, 0.0, -TALL)), "bore")).orThrow()
        return halvedWall(bored, FaceName("bore.side0"), ownNames = true)
    }

    private val flats = (0 until 6).map { FaceName("nut.side$it") }

    @Test
    fun aFlatIsNoChamferOfTheCornerItsNeighboursWouldMeetIn() {
        val body = nut()
        flats.forEach { assertNull(ChamferMoves.chamferOf(body, it), "$it is a flat as wide as its neighbours, no chamfer") }
    }

    @Test
    fun eachFlatMovedOutAndInIsTheNutWithThatFlatMovedAndMovesBack() {
        val body = nut()
        val volume = checkedProperties(body).volume
        val names = body.faces.map { it.name }.toSet()
        flats.forEach { flat ->
            listOf(0.005, 0.5, -0.005, -0.5).forEach { by ->
                val moved = Shells.moveFace(body, flat, by).orThrow()
                assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "$flat moved $by")
                // The flat's neighbours turn in towards it at 60° and run on to meet it: a trapezoid along the nut, the
                // flat shorter by 2·by·tan 30° moved out and longer moved in.
                val gained = TALL * by * (SIDE - by * tan(PI / 6))
                assertNear(volume + gained, checkedProperties(moved).volume, 1e-9, "$flat moved $by:")
                assertEquals(names, moved.faces.map { it.name }.toSet(), "$flat moved $by: every face named as it was")
                assertMovesBack(body, flat, by, moved)
            }
        }
    }

    /** A Boolean that cuts nowhere near the bore leaves its two halves as they were, each under its own name. */
    @Test
    fun aCutElsewhereLeavesTheBoresHalvesAndTheirNames() {
        val body = nut()
        val notched = Booleans.subtract(body, box(2.0, 2.0, 2.0, Vec3(SIDE - 1.0, -1.0, TALL - 1.0), "notch")).orThrow()
        val halves = setOf(FaceName("bore.side0.a"), FaceName("bore.side0.b"))
        assertEquals(halves, notched.faces.map { it.name }.filter { it in halves }.toSet())
        halves.forEach { half ->
            assertEquals(body.faces.single { it.name == half }.loops.size, notched.faces.single { it.name == half }.loops.size, "$half")
        }
    }

    private companion object {
        const val SIDE = 7.5
        const val TALL = 6.5
        const val BORE = 3.4
    }
}
