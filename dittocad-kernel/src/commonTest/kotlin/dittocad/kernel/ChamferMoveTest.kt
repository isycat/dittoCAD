package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WedgeWork
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A chamfer's face moved along its normal by cutting the chamfer again, larger or smaller, through whatever crosses
 * it (report 381). Every moved body is held against the part made with
 * that chamfer in the first place, by features alone: a route that never touches the move.
 */
class ChamferMoveTest {
    private val tolerance = Tolerance.DEFAULT

    /** The post of [ChamferPullTest]: its rim chamfered [chamfer], or left sharp for none, and then [cuts] made in it. */
    private fun column(chamfer: Double, cuts: List<Body> = COLUMN_CUTS): Body {
        val post = cylinder(RADIUS, HEIGHT)
        val rim = Blends.edgesBetween(post, FaceName("cylinder.top"), FaceName("cylinder.side0"))
        val chamfered = if (chamfer <= 1e-9) post else Blends.chamfer(post, rim, chamfer, "c").orThrow()
        return cuts.fold(chamfered) { body, cut -> Booleans.subtract(body, cut).orThrow() }
    }

    private fun cone(body: Body): FaceName = body.faces.single { it.surface is Cone }.name

    /** The column's chamfer once its face has moved [by] along its normal: both its distances change by the same. */
    private fun widthAt(by: Double) = CHAMFER - by * sqrt(2.0)

    private fun moved(body: Body, face: FaceName, by: Double, work: WedgeWork = WedgeWork()): Outcome<Body> {
        val chamfer = assertNotNull(ChamferMoves.chamferOf(body, face), "$face is a chamfer")
        return ChamferMoves.moved(body, chamfer, by, tolerance, work)
    }

    private fun made(body: Body, face: FaceName, by: Double): Body =
        moved(body, face, by).let { assertIs<Outcome.Done<Body>>(it, "moved $by: $it").value }

    private fun refused(body: Body, face: FaceName, by: Double): Failure =
        moved(body, face, by).let { assertIs<Outcome.Failed>(it, "moved $by").failure }

    /** [moved] is a sound body of the volume of [native], the same part made by features. */
    private fun assertSame(native: Body, moved: Body, what: String) {
        assertEquals(emptyList(), BodyCheck.findings(moved, tolerance).map { it.message }, what)
        assertNear(checkedProperties(native).volume, checkedProperties(moved).volume, what = what)
    }

    @Test
    fun theColumnsConeIsAChamferBetweenItsTopAndItsWall() {
        val body = column(CHAMFER)
        val chamfer = assertNotNull(ChamferMoves.chamferOf(body, cone(body)))
        assertEquals(setOf(cone(body)), chamfer.faces)
        assertEquals(setOf("cylinder.top", "cylinder.side0"), (chamfer.first + chamfer.second).map { it.value }.toSet())
        assertNear(CHAMFER, chamfer.distances.first, what = "one distance")
        assertNear(CHAMFER, chamfer.distances.second, what = "the other")
        assertNear(CHAMFER / sqrt(2.0), chamfer.closesAt, what = "where it closes")
        assertEquals(null, ChamferMoves.chamferOf(body, FaceName("cylinder.top")), "the top is no chamfer")
        assertEquals(null, ChamferMoves.chamferOf(body, FaceName("cylinder.side0")), "nor the wall")
        assertEquals(null, ChamferMoves.chamferOf(body, FaceName("keyway.side0")), "nor a wall of the keyway")
    }

    /**
     * Every distance of [ChamferPullTest] and more, either way: within the range a face moved alone goes, where an edge
     * of the pocket's outline closes up, where a pocket cuts through the rim, a micrometre, and nearly all the top
     * taken. Each is the column made with that chamfer, to 1e-9 of its volume.
     */
    @Test
    fun aChamferMovedAnyDistanceIsTheColumnMadeWithThatChamfer() {
        val body = column(CHAMFER)
        DISTANCES.forEach { by -> assertSame(column(widthAt(by)), made(body, cone(body), by), "the chamfer's face moved $by") }
        assertEquals(22, DISTANCES.size, "the distances moved")
    }

    /** Pulled out to where it closes, the chamfer is gone and the rim sharp again; past that it is refused, saying how far it goes. */
    @Test
    fun aChamferPulledToWhereItClosesLeavesTheSharpEdgeAndGoesNoFurther() {
        val body = column(CHAMFER)
        val closes = CHAMFER / sqrt(2.0)
        val sharp = made(body, cone(body), closes)
        assertSame(column(0.0), sharp, "pulled out to where it closes")
        assertTrue(sharp.faces.none { it.surface is Cone }, "no chamfer is left")
        val past = refused(body, cone(body), closes + 0.1)
        assertEquals(FailureKind.INVALID_INPUT, past.kind)
        assertTrue("closes to a sharp edge once pulled out 2.8284 mm" in past.message, past.message)
        assertTrue(past.at.isNotEmpty() && cone(body) in past.faces && past.remedy != null, "it says where, which face and what to do")
    }

    /** The chamfer's limits come from its own section: out to where it closes, in to a micrometre short of taking the whole top. */
    @Test
    fun aChamfersEndsAreWhereItClosesAndWhereItLeavesNothingOfASide() {
        val body = column(CHAMFER)
        val chamfer = assertNotNull(ChamferMoves.chamferOf(body, cone(body)))
        val (low, high) = ChamferMoves.ends(body, chamfer)
        assertNear(CHAMFER / sqrt(2.0), assertNotNull(high), what = "out to where it closes")
        // The top is gone where the chamfer is as wide as the post's radius.
        assertNear((CHAMFER - RADIUS) / sqrt(2.0) + 1e-3, assertNotNull(low), what = "in to where the top is gone")
        assertSame(column(widthAt(low)), made(body, cone(body), low), "at its inner end")
        val gone = refused(body, cone(body), low - 0.01)
        assertTrue("leaves nothing of cylinder.top" in gone.message && gone.remedy != null, gone.message)
    }

    /**
     * Faces that are left keep their names, the chamfer's among them, whatever the chamfer has passed: a later feature
     * that names the top, the wall or a pocket's face still finds it. The same move made twice gives the same body,
     * and a moved chamfer is a chamfer still, which moved back gives the column it came from.
     */
    @Test
    fun facesKeepTheirNamesAndAMovedChamferMovesAgain() {
        val body = column(CHAMFER)
        val names = body.faces.map { it.name }.toSet()
        listOf(-1.3, -0.2, 0.9, 2.2).forEach { by ->
            val once = made(body, cone(body), by)
            assertTrue(names.containsAll(once.faces.map { it.name }), "moved $by: ${once.faces.map { it.name } - names}")
            assertEquals(once.faces.map { it.name }, made(body, cone(body), by).faces.map { it.name }, "moved $by, twice")
            assertEquals(cone(body), cone(once), "the chamfer keeps its name")
            listOf("cylinder.top", "cylinder.side0", "keyway.side0").forEach {
                assertNotNull(once.faceNamed(FaceName(it)), "$it, moved $by")
            }
        }
        // Pulled out 2.2 the rim has risen past the whole tooth pocket, which is still there under its own names.
        val past = made(body, cone(body), 2.2)
        listOf("tooth.bottom", "tooth.top", "tooth.side2").forEach { assertNotNull(past.faceNamed(FaceName(it)), it) }
        val back = made(past, cone(past), -2.2)
        assertSame(body, back, "pulled out 2.2 and pushed back")
        assertEquals(names, back.faces.map { it.name }.toSet(), "every face is back under its name")
        val there = made(made(body, cone(body), 0.9), cone(body), -0.9 - 1.3)
        assertSame(column(widthAt(-1.3)), there, "0.9 out, then 2.2 in")
    }

    /**
     * A rack tooth's gap as the owner's column has it, cut into the chamfer: two flanks, a flat root and the root's
     * corners rounded, each face running smoothly into the next. Pulled out, the gap goes on through the wedge by its
     * own outline, rounded corners and all, and comes to cut through the rim.
     */
    @Test
    fun aGapWithARoundedRootGoesOnThroughAChamferPulledPastIt() {
        val cuts = listOf(COLUMN_CUTS.first(), gap())
        val body = column(CHAMFER, cuts)
        assertEquals(2, body.faces.count { it.surface is Cylinder && it.name.value.startsWith("gap") }, "the root's two rounded corners")
        assertEquals(7, body.faces.count { it.name.value.startsWith("gap") }, "two flanks, the root, its corners and the gap's two ends")
        assertEquals(2, body.faces.single { it.surface is Cone }.loops.size, "the gap's outline is a hole in the chamfer")
        listOf(-1.5, -0.3, 0.05, 0.3, 0.8, 1.339, 2.0, CHAMFER / sqrt(2.0)).forEach { by ->
            assertSame(column(widthAt(by), cuts), made(body, cone(body), by), "the chamfer's face moved $by past the gap")
        }
    }

    /** A gap 10 mm long whose root lies 15 mm from the axis, its flanks leaning 20° apart from square to the root, its root's corners rounded 0.475. */
    private fun gap(): Body {
        val lean = 20.0 * PI / 180.0
        val round = 0.475
        val half = 0.4
        val corners = listOf(1.0, -1.0).map { side -> Vec2(15.0, 37.5 + half * side) to Vec2(cos(lean), sin(lean) * side) }
        // Each corner's arc: from the root's line to the flank's, about a centre the rounding's radius from both.
        val between = (PI / 2 + lean) / 2
        val arcs = corners.map { (corner, flank) ->
            val toCentre = Vec2(0.0, if (flank.y > 0.0) -1.0 else 1.0)
            val bisector = (toCentre + flank).let { it * (1.0 / it.length) }
            Triple(
                corner + toCentre * (round / tan(between)),
                corner + flank * (round / tan(between)),
                corner + bisector * (round / sin(between)),
            )
        }
        val (upper, lower) = arcs
        val far = corners.map { (corner, flank) -> corner + flank * 6.0 }
        val turn = { from: Vec2, to: Vec2, centre: Vec2 -> ((from - centre) cross (to - centre)) > 0.0 }
        val path = ProfileLoop.Path(
            far[0],
            listOf(
                Segment.LineTo(upper.second),
                Segment.ArcTo(upper.first, upper.third, turn(upper.second, upper.first, upper.third)),
                Segment.LineTo(lower.first),
                Segment.ArcTo(lower.second, lower.third, turn(lower.first, lower.second, lower.third)),
                Segment.LineTo(far[1]),
                Segment.LineTo(far[0]),
            ),
        )
        // Drawn where x runs out from the axis, against y, and y up: swept from x = 5 to x = -5.
        return Solids.extrude(Profile(path), Frame(Vec3(5.0, 0.0, 0.0), Vec3.Y * -1.0, Vec3.Z), 10.0, "gap").orThrow()
    }

    /**
     * A block 40 by 30 by 20 whose top front edge is cut back [down] down the front and [across] across the top, a
     * chamfer of two distances, and then [cuts] made in it; no chamfer for nothing.
     */
    private fun block(down: Double, across: Double, cuts: List<Body> = emptyList(), length: Double = 42.0): Body {
        val whole = box(40.0, 30.0, 20.0)
        if (down <= 1e-9) return cuts.fold(whole) { body, cut -> Booleans.subtract(body, cut).orThrow() }
        // Drawn where x runs back from the front and y up, swept along the edge: out beyond the corner and back.
        val section = Profile.polygon(listOf(Vec2(0.0, 20.0 - down), Vec2(-2.0, 22.0), Vec2(across, 20.0)))
        val bevel = Solids.extrude(section, Frame(Vec3(-1.0, 0.0, 0.0), Vec3.Y, Vec3.Z), length, "bevel").orThrow()
        return cuts.fold(Booleans.subtract(whole, bevel).orThrow()) { body, cut -> Booleans.subtract(body, cut).orThrow() }
    }

    /** The chamfer's face: a face the bevel's cut leaves that runs along the edge, the first by name where a slot parts it in two. */
    private fun bevel(body: Body): FaceName = body.faces.filter { face ->
        face.name.value.startsWith("bevel") && (face.surface as? Plane)?.let { abs(it.frame.z.x) < 0.5 } == true
    }
        .minOf { it.name }

    /** The block's chamfer of [down] and [across] with its face moved [by]: both distances scaled alike, the angle kept. */
    private fun blockAt(down: Double, across: Double, by: Double, cuts: List<Body>): Body {
        val scale = 1.0 - by / (down * across / hypot(down, across))
        return block(down * scale, across * scale, cuts)
    }

    /**
     * A straight chamfer crossed by a slot and by a round hole, equal and of two distances, either way and out to
     * where it closes: the slot and the hole go on through what is added, and the chamfer keeps its angle.
     */
    @Test
    fun aStraightChamferCrossedByASlotAndAHoleMovesEitherWay() {
        val cuts = listOf(
            box(4.0, 13.0, 7.0, Vec3(10.0, -1.0, 14.0), "slot"),
            cylinder(3.0, 24.0, Frame(Vec3(26.0, 4.0, -2.0), Vec3.X, Vec3.Y), "hole"),
        )
        listOf(4.0 to 4.0, 2.0 to 4.0).forEach { (down, across) ->
            val body = block(down, across, cuts)
            val chamfer = assertNotNull(ChamferMoves.chamferOf(body, bevel(body)), "the chamfer $down by $across")
            assertNear(down * across / hypot(down, across), chamfer.closesAt, what = "where $down by $across closes")
            assertEquals(
                setOf(down, across),
                setOf(chamfer.distances.first, chamfer.distances.second).map {
                    round(it * 1e9) / 1e9
                }.toSet(),
            )
            listOf(-1.0, -0.3, 0.3, 1.0, chamfer.closesAt).forEach { by ->
                assertSame(blockAt(down, across, by, cuts), made(body, bevel(body), by), "the chamfer $down by $across moved $by")
            }
        }
    }

    /**
     * A pocket that turns an outside corner where it opens into the chamfer, an L, does not go on as the space on the
     * open side of all its walls: pulled out, the chamfer is refused, naming two of its walls. Pushed in it is cut.
     */
    @Test
    fun aPocketWithAnOutsideCornerIsRefusedByNameWhenTheChamferIsPulledOut() {
        val ell = Profile.polygon(
            listOf(Vec2(18.0, -1.0), Vec2(24.0, -1.0), Vec2(24.0, 8.0), Vec2(21.0, 8.0), Vec2(21.0, 2.0), Vec2(18.0, 2.0)),
        )
        val cuts = listOf(Solids.extrude(ell, Frame(Vec3(0.0, 0.0, 10.0), Vec3.X, Vec3.Y), 12.0, "ell").orThrow())
        val body = block(4.0, 4.0, cuts)
        val said = refused(body, bevel(body), 1.0)
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, said.kind)
        assertTrue("belong to one pocket that turns an outside corner between them" in said.message, said.message)
        assertTrue(said.faces.size == 2 && said.faces.all { it.value.startsWith("ell.") } && said.at.isNotEmpty(), "${said.faces}")
        assertSame(blockAt(4.0, 4.0, -1.0, cuts), made(body, bevel(body), -1.0), "pushed in past the L")
    }

    /**
     * A pocket's rim on the chamfer that is itself chamfered: that small chamfer is cut from the edge between the
     * pocket and the chamfer, and belongs where that edge is. Carried on or cut as it lies it would be left where the
     * edge was, so the move is refused, naming it, either way.
     */
    @Test
    fun aPocketWhoseRimOnTheChamferIsChamferedIsRefusedByName() {
        val slotted = block(4.0, 4.0, listOf(box(4.0, 13.0, 7.0, Vec3(10.0, -1.0, 14.0), "slot")))
        val users = slotted.faces.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
        val wall = { face: dittocad.kernel.topology.Face ->
            face.name.value.startsWith("slot") && (face.surface as? Plane)?.let { abs(it.frame.z.x) > 0.5 } == true
        }
        val rim = slotted.edges.first { edge ->
            users.getValue(edge).let { faces ->
                faces.any(wall) &&
                    faces.any { it.name.value.startsWith("bevel") }
            }
        }
        val body = Blends.chamfer(slotted, listOf(rim), 0.5, "rim").orThrow()
        listOf(-0.5, 0.5).forEach { by ->
            val said = refused(body, bevel(body), by)
            assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, said.kind, "moved $by")
            assertTrue("is itself a chamfer" in said.message && said.faces.any { it.value.startsWith("rim") }, said.message)
        }
    }

    /** A pocket whose face is none the move carries on, a ball's, is refused by name when the chamfer is pulled out through it. */
    @Test
    fun aPocketOfAKindNotCarriedOnIsRefusedByName() {
        val half = ProfileLoop.Path(
            Vec2(0.0, -2.5),
            listOf(Segment.ArcTo(Vec2(0.0, 2.5), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -2.5))),
        )
        val ball = Solids.revolve(
            Profile(half),
            Frame(Vec3(30.0, 2.0, 18.0), Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            TWO_PI,
            "ball",
        ).orThrow()
        val body = block(4.0, 4.0, listOf(ball))
        val said = refused(body, bevel(body), 1.0)
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, said.kind)
        assertTrue("is not flat, a cylinder or a cone" in said.message && said.faces.single().value.startsWith("ball"), said.message)
        assertSame(blockAt(4.0, 4.0, -1.0, listOf(ball)), made(body, bevel(body), -1.0), "pushed in past the ball")
    }

    /**
     * What stands on the chamfer, a boss or the end of a chamfer that stops part way along its edge, is no pocket:
     * pulled out, the chamfer rises round it. Pushed in under it, it is refused by name.
     */
    @Test
    fun whatStandsOnAChamferStaysAsItIsPulledOutAndRefusesAPushByName() {
        val boss = box(4.0, 2.0, 8.0, Vec3(30.0, 1.0, 15.0), "boss")
        val bossed = Booleans.union(block(4.0, 4.0), boss).orThrow()
        assertSame(
            Booleans.union(blockAt(4.0, 4.0, 1.0, emptyList()), boss).orThrow(),
            made(bossed, bevel(bossed), 1.0),
            "pulled out round a boss",
        )
        val under = refused(bossed, bevel(bossed), -0.5)
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, under.kind)
        assertTrue("stands on the chamfer" in under.message && under.faces.any { it.value.startsWith("boss") }, under.message)

        val stopped = block(4.0, 4.0, length = 26.0)
        val scale = 1.0 - 1.0 / (16.0 / hypot(4.0, 4.0))
        assertSame(
            block(4.0 * scale, 4.0 * scale, length = 26.0),
            made(stopped, bevel(stopped), 1.0),
            "a chamfer that stops part way, pulled out",
        )
        val end = refused(stopped, bevel(stopped), -0.5)
        assertTrue("stands on the chamfer" in end.message && end.at.isNotEmpty(), end.message)
    }

    /**
     * A pocket in the wall whose top lies level with the chamfer's rim touches the chamfer along the rim and nowhere
     * else. Its top is no side of the chamfer: the wall is, which most of the rim lies on. Pulled out, nothing of the
     * pocket goes on through the wedge, which lies above it; pushed in, the chamfer is cut through it.
     */
    @Test
    fun aWallPocketWhoseEdgeLiesOnTheRimLeavesTheChamferAChamfer() {
        val cuts = listOf(box(16.0, 5.0, 1.5, Vec3(-8.0, -20.0, HEIGHT - CHAMFER - 1.5), "ledge"))
        val body = column(CHAMFER, cuts)
        val chamfer = assertNotNull(ChamferMoves.chamferOf(body, cone(body)), "still a chamfer")
        assertEquals(setOf("cylinder.top", "cylinder.side0"), (chamfer.first + chamfer.second).map { it.value }.toSet())
        listOf(-0.8, 0.5, 1.5).forEach { by ->
            assertSame(column(widthAt(by), cuts), made(body, cone(body), by), "moved $by past the ledge")
        }
    }

    /**
     * The work of the steps of a drag, counted: the faces looked at to find what crosses the chamfer, the Booleans run
     * and the pairs of faces whose boxes meet in them. A push is one Boolean, which also says what it took.
     * The first pull of a drag works out all the chamfer gains pulled out till it closes, every pocket that crosses it
     * carried on once; each pull after it, of the same body, cuts that off at the new chamfer and adds it: two
     * Booleans, however many pockets cross the chamfer, where each used to carry every pocket on again.
     */
    @Test
    fun theStepsOfADragDoBoundedWork() {
        val body = column(CHAMFER)
        val work = { by: Double -> WedgeWork().also { assertIs<Outcome.Done<Body>>(moved(body, cone(body), by, it), "moved $by") } }
        val said = { done: WedgeWork -> "${done.faces} faces, ${done.booleans} Booleans, ${done.pairs} pairs" }
        work(-1.3).let { assertTrue(it.faces == 0 && it.booleans <= 1 && it.pairs <= 40L, "pushed in 1.3: ${said(it)}") }
        work(0.9).let { assertTrue(it.faces <= 8 && it.booleans <= 12 && it.pairs <= 170L, "the first pull: ${said(it)}") }
        listOf(0.4, 1.5, 2.2).forEach { by ->
            work(by).let { assertTrue(it.faces == 0 && it.booleans <= 2 && it.pairs <= 100L, "a later pull, $by: ${said(it)}") }
        }
    }

    /**
     * A step gives back the faces it does not change as the very same faces, with all that has been worked out of
     * them: their bounds, their areas, what the check found of them, their meshes. Only the faces the chamfer's wedge
     * cuts or joins are made anew. The pocket under the rim and the post's foot are never touched by a small move.
     */
    @Test
    fun aStepGivesBackTheFacesItDoesNotChangeAsTheVerySameFaces() {
        val body = column(CHAMFER)
        listOf(-0.5, 0.5).forEach { by ->
            val moved = made(body, cone(body), by)
            val same = moved.faces.filter { face -> body.faces.any { it === face } }.map { it.name.value }
            val untouched = body.faces.map { it.name.value }.filter { it == "cylinder.bottom" || it.startsWith("under.") }
            assertTrue(same.containsAll(untouched), "moved $by: the same faces are $same")
            assertTrue(same.size >= 7, "moved $by: ${same.size} of ${body.faces.size} faces are the same: $same")
        }
    }

    private companion object {
        const val RADIUS = 17.5
        const val HEIGHT = 40.0
        const val CHAMFER = 4.0

        val COLUMN_CUTS = listOf(
            box(20.0, 12.0, HEIGHT + 2.0, Vec3(6.5, -6.0, -1.0), "keyway"),
            box(10.0, 5.0, 1.2, Vec3(-5.0, -20.0, 37.0), "tooth"),
            box(18.0, 5.0, 1.5, Vec3(-9.0, -20.0, 33.0), "under"),
        )

        /** [ChamferPullTest]'s fifteen distances, with ones nearer nothing and further in. */
        val DISTANCES = listOf(-9.0, -3.0, -2.0, -1.3, -1.0, -0.5, -0.2, -0.1, -0.05, -0.001, 0.001) +
            listOf(0.05, 0.1, 0.2, 0.35, 0.4, 0.6, 0.9, 1.5, 2.2, 2.8, 2.828)
    }
}
