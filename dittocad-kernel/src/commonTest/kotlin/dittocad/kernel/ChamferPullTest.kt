package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.EdgeCrossings
import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A chamfer's face pulled along its normal (report 381). The part is the
 * owner's column in small: a round post of 17.5 mm with its top rim chamfered 4 mm, a keyway 12 mm wide cut from near
 * the middle out through the rim and down the whole wall, a pocket cut into the chamfer and a pocket in the wall under
 * its rim, both 15 mm from the axis as a rack's teeth are. The chamfer's cone is then one face of two loops: a C that
 * ends on the keyway's walls, and the pocket's outline as a hole in it.
 *
 * Pulled out by d the chamfer is 4 - d√2 wide, its rim on the wall rises d√2 and its hole grows. While the faces meet
 * as they did ([WITHIN]), the part is the one made with that chamfer in the first place, which is the second route
 * here. Past 0.71 mm the rim has risen past the bottom of the pocket cut into the chamfer, and pushed in past 1.06 mm
 * it has sunk into the pocket under it ([THROUGH]): the faces would meet differently. Such a move was built all the
 * same, the hole's loop left hanging below the rim it had crossed, and the body check passed it, since every edge was
 * used twice and the face's area was more than nothing. Between the two ([BETWEEN]) an edge of the hole closes up
 * first, a lesser change that a move may come to carry through.
 *
 * To build against (the chamfer taken off and cut again at its new size): [THROUGH], [BETWEEN] and [FLIPPED] hold each
 * distance with the volume of the column made with that chamfer. Today [THROUGH] is refused, [BETWEEN] is built right
 * or refused, and [FLIPPED], where the edge that closes is given up for the one between the faces at its ends, is built
 * right; once the others are built, assert every one of them as [WITHIN] is asserted.
 */
class ChamferPullTest {
    private val tolerance = Tolerance.DEFAULT

    /** The column with its rim chamfered [chamfer]: the keyway and the pockets are cut after the chamfer, as through it. */
    private fun column(chamfer: Double): Body {
        val post = cylinder(RADIUS, HEIGHT)
        val rim = Blends.edgesBetween(post, FaceName("cylinder.top"), FaceName("cylinder.side0"))
        val chamfered = Blends.chamfer(post, rim, chamfer, "c").orThrow()
        val cuts = listOf(
            box(20.0, 12.0, HEIGHT + 2.0, Vec3(6.5, -6.0, -1.0), "keyway"),
            box(10.0, 5.0, 1.2, Vec3(-5.0, -20.0, 37.0), "tooth"),
            box(18.0, 5.0, 1.5, Vec3(-9.0, -20.0, 33.0), "under"),
        )
        return cuts.fold(chamfered) { body, cut -> Booleans.subtract(body, cut).orThrow() }
    }

    private fun cone(body: Body): FaceName = body.faces.single { it.surface is Cone }.name

    /** The chamfer's width once its face has moved [by] along its normal, out where that is more than nothing. */
    private fun widthAt(by: Double) = CHAMFER - by * sqrt(2.0)

    @Test
    fun theChamfersFaceIsOneConeOfTwoLoops() {
        val body = column(CHAMFER)
        val face = body.faces.single { it.surface is Cone }
        assertEquals(listOf(4, 6), face.loops.map { it.coedges.size }.sorted(), "a C ending on the keyway's walls, and the tooth's outline")
        checkedProperties(body)
    }

    /** Six distances inside the range, either way: each is the column made with the chamfer that wide, to 1e-9 of its volume. */
    @Test
    fun aChamferPulledWhileItsFacesMeetAsTheyDidIsTheColumnMadeWithThatChamfer() {
        val body = column(CHAMFER)
        WITHIN.forEach { by ->
            val moved = Shells.moveFace(body, cone(body), by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved, tolerance).map { it.message }, "moved $by")
            assertNear(
                checkedProperties(column(widthAt(by))).volume,
                checkedProperties(moved).volume,
                what = "the chamfer's face moved $by",
            )
        }
        assertEquals(6, WITHIN.size, "the distances moved")
    }

    /**
     * Past where a pocket cuts through the rim, and where an edge of the hole closes up first: a press-pull of a
     * chamfer's face cuts the chamfer again at its new size ([dittocad.kernel.construct.ChamferMoves]), so each is
     * the column made with that chamfer, where a face moved alone was refused or left a loop hanging outside its face.
     */
    @Test
    fun aChamferPulledPastWhereItsFacesMeetAsTheyDidIsTheColumnMadeWithThatChamfer() {
        val body = column(CHAMFER)
        (THROUGH + BETWEEN).forEach { (by, volume) ->
            val moved = Shells.moveFace(body, cone(body), by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved, tolerance).map { it.message }, "moved $by")
            assertNear(volume, checkedProperties(moved).volume, what = "moved $by")
        }
        assertEquals(7, (THROUGH + BETWEEN).size, "the distances moved")
    }

    /** Where an edge of the hole closes up as the chamfer is pulled out, the move is the column made with that chamfer. */
    @Test
    fun aChamferPulledOutPastWhereAnEdgeOfItsHoleClosesIsTheColumnMadeWithThatChamfer() {
        val body = column(CHAMFER)
        FLIPPED.forEach { (by, volume) ->
            assertNear(volume, checkedProperties(Shells.moveFace(body, cone(body), by).orThrow()).volume, what = "moved $by")
        }
        assertEquals(2, FLIPPED.size, "the distances moved")
    }

    /**
     * The chamfer's face moved alone, its faces kept meeting as they do, past where they would meet differently: it is
     * refused in words that can be acted on, which edge would close up or which would cross which, with those faces to
     * show, the chamfer and the pocket's among them. A face that is no chamfer stops so.
     */
    @Test
    fun aFaceMovedAloneIsRefusedNamingTheEdgeThatWouldCloseOrCrossAndItsFaces() {
        val body = column(CHAMFER)
        listOf(0.9, 1.5).forEach { by ->
            val alone = OffsetMove({ if (it.name == cone(body)) by else 0.0 }, tolerance)
            val refused = assertIs<Outcome.Failed>(outcomeOf { Resurfacing(body, alone, tolerance).result() }, "moved $by").failure
            val said = refused.message
            assertTrue(said.startsWith("$MEETS_ANEW: the edge between "), said)
            assertTrue(said.endsWith(" would close up") || " would cross " in said, said)
            assertTrue(cone(body) in refused.faces && refused.faces.any { it.value.startsWith("tooth.") }, "${refused.faces}")
            assertTrue(refused.at.isNotEmpty(), "it says where")
        }
    }

    /** The volumes held for the distances beyond the range are those of the column made with each chamfer. */
    @Test
    fun theColumnMadeWithEachChamferBeyondTheRangeIsSoundAndOfTheVolumeHeldForIt() {
        (THROUGH + BETWEEN + FLIPPED).forEach { (by, volume) ->
            assertNear(volume, checkedProperties(column(widthAt(by))).volume, relative = 1e-9, what = "chamfer ${widthAt(by)}")
        }
    }

    /**
     * The net under every move. An offset of a whole body is no single face's move, and no test of a moved edge
     * against its neighbours covers it: a block with a blind hole 1 mm from its side, every face moved in 0.6 mm,
     * came back with the hole's circle across the top's outline, and a post with a hole bored into its wall 1 mm
     * under its top with the hole's rim across the top's, each passing the check. Two edges of a face that share no
     * corner cross there, and the check says which faces pass through each other, on a cylinder as on a flat face.
     */
    @Test
    fun aBodyWithTwoEdgesOfAFaceCrossingFailsItsCheck() {
        val block = Booleans.subtract(
            box(40.0, 30.0, 20.0),
            cylinder(4.0, 6.0, Frame(Vec3(20.0, 5.0, 15.0), Vec3.X, Vec3.Y), "hole"),
        ).orThrow()
        val post = Booleans.subtract(
            cylinder(10.0, 20.0),
            cylinder(2.0, 6.0, Frame(Vec3(5.0, 0.0, 17.0), Vec3.Y, Vec3.Z), "hole"),
        ).orThrow()
        listOf(block to "two edges of box.top cross", post to "two edges of cylinder.side0 cross").forEach { (body, said) ->
            checkedProperties(Shells.offset(body, -0.45).orThrow())
            val refused = assertIs<Outcome.Failed>(Shells.offset(body, -0.6)).failure
            assertTrue(said in refused.message && "hole.side0" in refused.message, refused.message)
            assertTrue(refused.at.isNotEmpty(), "it says where")
        }
    }

    /**
     * The check's work is counted in pairs of edges asked whether they cross: only pairs that share no corner and whose
     * boxes meet. The column has 17 faces and 39 edges, 741 pairs of edges in all; its check asks 4.
     */
    @Test
    fun theCheckAsksFewPairsOfEdgesWhetherTheyCross() {
        val body = column(CHAMFER)
        val crossings = EdgeCrossings(tolerance)
        assertEquals(null, crossings.of(body), "no two edges of the column cross")
        assertTrue(crossings.asked <= PAIRS, "pairs asked: ${crossings.asked}")
    }

    private companion object {
        const val RADIUS = 17.5
        const val HEIGHT = 40.0
        const val CHAMFER = 4.0
        const val MEETS_ANEW = "moved this far its faces would meet differently, which is not built yet"

        /** Distances along the cone's normal at which the faces meet as they did: its range is -0.21 to 0.36. */
        val WITHIN = listOf(-0.2, -0.1, -0.05, 0.1, 0.2, 0.35)

        /** Distances at which a pocket cuts through the chamfer's rim, each with the volume of the column made with that chamfer. */
        val THROUGH = listOf(
            -2.0 to 31399.13405536778,
            -1.3 to 31871.895437579966,
            0.9 to 32961.61328142212,
            1.5 to 33133.83618672599,
            2.2 to 33261.402727762965,
        )

        /** Distances pushed in at which an edge of the hole has closed up and no pocket yet cuts the rim, with the same volumes. */
        val BETWEEN = listOf(-1.0 to 32061.54196537304, -0.5 to 32352.147091370432)

        /** Distances pulled out at which an edge of the hole has closed up, with the same volumes: built, the edge given up. */
        val FLIPPED = listOf(0.4 to 32778.305508567406, 0.6 to 32856.16068901374)

        /** The most pairs of edges the column's check may ask. */
        const val PAIRS = 8L
    }
}
