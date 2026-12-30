package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Unrounding
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Delete on faces of any solid: the faces go and the faces round them close the gap. */
class HealsTest {
    private val plate = box(60.0, 40.0, 10.0, name = "plate")
    private val plateFaces = plate.faces.map { it.name }.toSet()

    @Test
    fun aHolesWallDeletedFillsTheHole() {
        val drilled = Booleans.subtract(plate, cylinder(6.0, 30.0, Frame.WORLD.copy(origin = Vec3(30.0, 20.0, -10.0)), "hole")).orThrow()
        val filled = Heals.deleteFaces(drilled, setOf(FaceName("hole.side0"))).orThrow()
        assertNear(60.0 * 40.0 * 10.0, checkedProperties(filled).volume, 1e-9, "the plate whole")
        assertEquals(plateFaces, filled.faces.map { it.name }.toSet())
    }

    @Test
    fun aBlindHolesWallAndFloorDeletedFillIt() {
        val drilled = Booleans.subtract(plate, cylinder(6.0, 20.0, Frame.WORLD.copy(origin = Vec3(30.0, 20.0, 4.0)), "hole")).orThrow()
        val hole = drilled.faces.filter { it.name.value.startsWith("hole") }.map { it.name }.toSet()
        assertEquals(2, hole.size, "its wall and its floor")
        assertNear(60.0 * 40.0 * 10.0, checkedProperties(Heals.deleteFaces(drilled, hole).orThrow()).volume, 1e-9)
    }

    @Test
    fun aBossesFacesDeletedLeaveThePlate() {
        val bossed = Booleans.union(plate, cylinder(5.0, 8.0, Frame.WORLD.copy(origin = Vec3(30.0, 20.0, 10.0)), "boss")).orThrow()
        val boss = bossed.faces.filter { it.name.value.startsWith("boss") }.map { it.name }.toSet()
        val healed = Heals.deleteFaces(bossed, boss).orThrow()
        assertNear(60.0 * 40.0 * 10.0, checkedProperties(healed).volume, 1e-9)
        assertEquals(plateFaces, healed.faces.map { it.name }.toSet())
    }

    @Test
    fun aFilletDeletedLeavesTheSharpEdge() {
        val front = plate.faces.first { it.surface is Plane && it.bounds.maxY < 1e-9 }.name
        val rounded = Blends.fillet(plate, Blends.edgesBetween(plate, front, FaceName("plate.top")), 4.0, "edge").orThrow()
        val round = rounded.faces.single { it.name.value.startsWith("edge") }.name
        assertNear(60.0 * 40.0 * 10.0, checkedProperties(Heals.deleteFaces(rounded, setOf(round)).orThrow()).volume, 1e-9)
    }

    /**
     * A pocket cut across the edge between the front and the top, open to both: its wall and floor deleted, the two
     * pieces of that edge become one edge again and the plate is whole (regression case 425: a magnet's pocket that
     * broke through the fillet above it could not be deleted).
     */
    @Test
    fun aPocketOpenAcrossAnEdgeDeletedLeavesTheEdgeWhole() {
        val along = Frame(Vec3(30.0, -10.0, 7.0), Vec3.Z, Vec3.X)
        val notched = Booleans.subtract(plate, cylinder(6.0, 15.0, along, "pocket")).orThrow()
        val pocket = notched.faces.filter { it.name.value.startsWith("pocket") }.map { it.name }.toSet()
        assertEquals(2, pocket.size, "its wall and its floor")
        val healed = Heals.deleteFaces(notched, pocket).orThrow()
        assertNear(60.0 * 40.0 * 10.0, checkedProperties(healed).volume, 1e-9, "the plate whole")
        assertEquals(plateFaces, healed.faces.map { it.name }.toSet())
        assertEquals(plate.edges.size, healed.edges.size, "the edge in one piece")
    }

    /** A notch in a disc's rim, wherever round it: deleted, the rim's circle closes again, across its own vertex too. */
    @Test
    fun aNotchInARimDeletedLeavesTheRimWhole() {
        val disc = cylinder(20.0, 10.0, name = "disc")
        listOf(-23.0, 17.0).forEach { x ->
            val notched = Booleans.subtract(disc, box(6.0, 6.0, 6.0, Vec3(x, -3.0, 7.0), "notch")).orThrow()
            val notch = notched.faces.filter { it.name.value.startsWith("notch") }.map { it.name }.toSet()
            val healed = Heals.deleteFaces(notched, notch).orThrow()
            assertNear(PI * 400.0 * 10.0, checkedProperties(healed).volume, 1e-9, "the disc whole, the notch at $x")
            assertEquals(disc.faces.map { it.name }.toSet(), healed.faces.map { it.name }.toSet())
        }
    }

    /**
     * A fillet round a disc's rim with a pocket in the wall below that breaks into it: the fillet deleted, the wall goes
     * on up to the sharp rim and the pocket's rim lies whole in it, as the disc drilled before it was rounded
     * (regression case 425: the fillet round the top of the reference part, a magnet's pocket cutting into it, would
     * not come off).
     */
    @Test
    fun aFilletComesOffWhereAPocketBesideItCutsIntoIt() {
        val disc = cylinder(20.0, 10.0, name = "disc")
        val pocket = cylinder(3.5, 15.0, Frame(Vec3(-30.0, 0.0, 5.0), Vec3.Y, Vec3.Z), "pocket")
        val rim = Blends.edgesBetween(disc, FaceName("disc.top"), FaceName("disc.side0"))
        val cut = Booleans.subtract(Blends.fillet(disc, rim, 2.0, "rim").orThrow(), pocket).orThrow()
        val round = cut.faces.single { it.name.value.startsWith("rim") }
        val cutsIn = round.edges.any { edge -> cut.faces.any { it.name.value.startsWith("pocket") && edge in it.edges } }
        assertTrue(cutsIn, "the pocket cuts into the fillet")
        val sharp = Heals.deleteFaces(cut, setOf(round.name)).orThrow()
        val drilled = Booleans.subtract(disc, pocket).orThrow()
        assertNear(drilled.properties.volume, checkedProperties(sharp).volume, 1e-9, "the disc drilled, its rim sharp")
        assertEquals(drilled.faces.map { it.name }.toSet(), sharp.faces.map { it.name }.toSet())
    }

    /** The same along a straight edge, the pocket parting the fillet's edge on the wall in two pieces either side of it. */
    @Test
    fun aStraightFilletComesOffWhereAPocketBesideItCutsIntoIt() {
        val front = plate.faces.first { it.surface is Plane && it.bounds.maxY < 1e-9 }.name
        val pocket = cylinder(3.5, 15.0, Frame(Vec3(30.0, -10.0, 5.0), Vec3.Z, Vec3.X), "pocket")
        val rounded = Blends.fillet(plate, Blends.edgesBetween(plate, front, FaceName("plate.top")), 2.0, "edge").orThrow()
        val cut = Booleans.subtract(rounded, pocket).orThrow()
        val round = cut.faces.single { it.name.value.startsWith("edge") }
        assertEquals(6, round.edges.size, "two ends, the edge on the top, and the edge on the wall in two pieces with the pocket's between")
        val sharp = Heals.deleteFaces(cut, setOf(round.name)).orThrow()
        assertNear(60.0 * 40.0 * 10.0 - PI * 3.5 * 3.5 * 5.0, checkedProperties(sharp).volume, 1e-9, "the plate drilled, its edge sharp")
        assertEquals(plateFaces + cut.faces.map { it.name }.filter { it.value.startsWith("pocket") }, sharp.faces.map { it.name }.toSet())
    }

    /** A chamfer deleted closes along the edge its two sides meet on, as a fillet does, and not to a point. */
    @Test
    fun aChamferDeletedLeavesTheSharpEdge() {
        val front = plate.faces.first { it.surface is Plane && it.bounds.maxY < 1e-9 }.name
        val cut = Blends.chamfer(plate, Blends.edgesBetween(plate, front, FaceName("plate.top")), 3.0, "edge").orThrow()
        val chamfer = cut.faces.single { it.name.value.startsWith("edge") }.name
        val sharp = Heals.deleteFaces(cut, setOf(chamfer)).orThrow()
        assertNear(60.0 * 40.0 * 10.0, checkedProperties(sharp).volume, 1e-9, "the plate whole")
        assertEquals(plateFaces, sharp.faces.map { it.name }.toSet())
    }

    /** A face whose neighbours cannot close over it is refused, saying so, the solid left as it was. */
    @Test
    fun aFaceNothingCanCloseOverIsRefused() {
        val failed = Heals.deleteFaces(plate, setOf(FaceName("plate.top")))
        assertTrue(failed is Outcome.Failed, "a block's top: its sides never meet above it")
    }

    /**
     * Sides a hair off parallel, as a file writes them, meet too far off for any corner to be known to lie there: the
     * face between them is refused as the block's top is, and no solid is made with corners out where numbers are
     * spaced wider than the tolerance (regression case 425: the bottom of a block of the reference STEP file, its two walls
     * written a sixteenth decimal apart, was closed into a solid of no volume).
     */
    @Test
    fun aFaceWhoseSidesMeetOnlyImmeasurablyFarOffIsRefused() {
        val hair = 1e-15
        val leaning = Body(
            plate.faces.map { face ->
                val frame = (face.surface as Plane).frame
                val lean = { v: Vec3 -> v + (Vec3.Z cross v) * hair }
                val leant = Plane(Frame(frame.origin, lean(frame.x), lean(frame.y)))
                if (face.name == FaceName("plate.side0")) Face(leant, face.forward, face.loops, face.name) else face
            },
        )
        assertEquals(emptyList(), BodyCheck.findings(leaning).map { it.message }, "the block, one side a hair off square:")
        leaning.faces.forEach { face ->
            val made = Heals.deleteFaces(leaning, setOf(face.name))
            assertTrue(made is Outcome.Failed, "${face.name.value} of a block: its sides meet nowhere a corner could be told to lie")
        }
    }

    /** A block of 20 with a facet cut across the upright below one corner of its top, leaving half a millimetre of the upright. */
    private fun facetted(): Body {
        val across = Vec3(1.0, -1.0, 0.0).normalized()
        val out = Vec3(1.0, 1.0, -1.0).normalized()
        val frame = Frame(Vec3(20.0, 20.0, 19.5) - (across + (out cross across)) * 30.0, across, out cross across)
        return Booleans.subtract(
            box(20.0, 20.0, 20.0, name = "block"),
            Solids.box(Vec3(60.0, 60.0, 30.0), "facet", frame).orThrow(),
        ).orThrow()
    }

    /** The edges of [body]'s top with the two sides the facet cuts, and with [uprightToo] the upright between those. */
    private fun rimOf(body: Body, uprightToo: Boolean): List<Edge> {
        val sides = listOf(FaceName("block.side1"), FaceName("block.side2"))
        val upright = if (uprightToo) Blends.edgesBetween(body, sides.first(), sides.last()) else emptyList()
        return upright + sides.flatMap { Blends.edgesBetween(body, it, FaceName("block.top")) }
    }

    /**
     * Two fillets of 2 on a top's edges that meet above a facet half a millimetre down the upright: they run out on the
     * facet, which the top never met. Either deleted, both come off, and where they closed the corner's four faces part
     * again into the top's corner and the facet's: corners a fillet left to be met anew stay so through a change in how
     * the faces meet (found on the reference door-stop STEP fixture, a fillet of 4 that touched a strip the faces it rounded never met).
     */
    @Test
    fun filletsThatRanOntoAFaceTheirEdgesNeverMetComeOff() {
        val sharp = facetted()
        val rounded = Blends.fillet(sharp, rimOf(sharp, uprightToo = false), 2.0, "rim").orThrow()
        val rims = rounded.faces.filter { it.name.value.startsWith("rim") }
        assertEquals(2, rims.size)
        assertEquals(5, rounded.faces.single { it.name == FaceName("facet.bottom") }.edges.size, "the fillets run out on the facet")
        rims.forEach { rim ->
            val left = Heals.deleteFaces(rounded, setOf(rim.name)).orThrow()
            assertNear(sharp.properties.volume, checkedProperties(left).volume, 1e-9, "without ${rim.name}:")
            assertEquals(sharp.faces.map { it.name }.toSet(), left.faces.map { it.name }.toSet())
        }
    }

    /** The ball where three fillets meet is part of them: deleted, it takes them off as any one of them does. */
    @Test
    fun theBallWhereThreeFilletsMeetDeletedTakesThemOff() {
        val sharp = facetted()
        val rounded = Blends.fillet(sharp, rimOf(sharp, uprightToo = true), 1.0, "rim").orThrow()
        val ball = rounded.faces.single { it.surface is Sphere }
        val left = Heals.deleteFaces(rounded, setOf(ball.name)).orThrow()
        assertNear(sharp.properties.volume, checkedProperties(left).volume, 1e-9, "the block sharp again:")
        assertEquals(sharp.faces.map { it.name }.toSet(), left.faces.map { it.name }.toSet())
    }

    /** The ball alone closed up, its three fillets staying: they run on to the one point all three meet at. */
    @Test
    fun theBallAloneClosedUpLeavesItsFilletsMeetingAtOnePoint() {
        val radius = 4.0
        val rounded = Blends.fillet(plate, plate.edges.filter { it.touchesOrigin() }, radius, "edge").orThrow()
        val ball = rounded.faces.single { it.surface is Sphere }
        val closed = Resurfacing(rounded, Unrounding(setOf(ball.name), emptySet()), Tolerance.DEFAULT).result()
        val gained = radius * radius * radius * (2.0 - sqrt(2.0) - PI / 6.0)
        assertNear(checkedProperties(rounded).volume + gained, checkedProperties(closed).volume, 1e-9, "three crossing rounds")
        val apex = radius - radius / sqrt(2.0)
        val corner = closed.vertices.minBy { it.position.length }.position
        assertTrue(corner.distanceTo(Vec3(apex, apex, apex)) < 1e-9, "at $corner")
    }

    private fun Edge.touchesOrigin(): Boolean = minOf(startVertex.position.length, endVertex.position.length) < 1e-9

    /**
     * A wall 2 thick with a block standing on it over [blocks] of its length, sharp, and with fillets of 1 round both
     * rims of its near side: where no block stands the two fillets meet, the side between them of no width, and are one
     * half-round face; under a block the lower one runs on alone below the side.
     */
    private fun wall(blocks: List<Pair<Double, Double>>): Pair<Body, Body> {
        val sharp = blocks.foldIndexed(box(30.0, 10.0, 2.0, name = "wall")) { index, made, (from, to) ->
            Booleans.union(made, box(to - from, 10.0, 2.0, at = Vec3(from, 0.0, 2.0), name = "block$index")).orThrow()
        }
        val ball = cylinder(1.0, 34.0, Frame(Vec3(-2.0, 1.0, 1.0), Vec3.Y, Vec3.Z), "round")
        val bare = (blocks.map { it.second } + 0.0).sorted().zip((blocks.map { it.first } + 30.0).sorted()).filter { (a, b) -> b > a }
        val wedges = bare.map { (from, to) -> box(to - from, 1.0, 2.0, at = Vec3(from, 0.0, 0.0), name = "wedge") } +
            blocks.map { (from, to) -> box(to - from, 1.0, 1.0, at = Vec3(from, 0.0, 0.0), name = "wedge") }
        val rounded = wedges.fold(sharp) { made, wedge -> Booleans.subtract(made, Booleans.subtract(wedge, ball).orThrow()).orThrow() }
        return sharp to rounded
    }

    /**
     * Two fillets that are one face where the side between them has no width, as a file writes the rims of a wall as
     * thick as both fillets (regression case 425, the door stop's fillets of 1 either side of a wall 2 thick): deleted,
     * both come off, the side there again between the two sharp edges and one face with its pieces under the blocks.
     */
    @Test
    fun twoFilletsThatAreOneFaceComeOffTogether() {
        listOf(listOf(0.0 to 10.0, 20.0 to 30.0), listOf(12.0 to 30.0), listOf(8.0 to 14.0)).forEach { blocks ->
            val (sharp, rounded) = wall(blocks)
            val round = rounded.faces.filter { it.name.value.startsWith("round") }
            assertEquals(1, round.size, "one face for both fillets, blocks at $blocks: ${rounded.faces.map { it.name.value }}")
            val left = Heals.deleteFaces(rounded, setOf(round.single().name)).orThrow()
            assertNear(sharp.properties.volume, checkedProperties(left).volume, 1e-9, "the wall sharp again, blocks at $blocks:")
            assertEquals(sharp.faces.size, left.faces.size, "blocks at $blocks: ${left.faces.map { it.name.value }}")
        }
    }

    /**
     * A fillet with a later one laid over its end, as a block's rounded upright under the round of its top's rim: the
     * later one rounds an edge of it, and the two are told apart by that, the earlier one rounding no edge of the later.
     * Deleted together the later one comes off first, as it went on last, and the earlier one then (regression case 425,
     * the door stop's radius 1 fillets under its radius 4 ones). The later one still comes off alone.
     */
    @Test
    fun aFilletUnderALaterOneComesOffWithIt() {
        val block = Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow()
        val uprights = block.edges.filter { edge -> abs(edge.curve.derivative(edge.start).normalized().z) > UPRIGHT }
        val cornered = Blends.fillet(block, uprights, 6.0, "corner").orThrow()
        val rimmed = Blends.fillet(cornered, cornered.faces.single { it.name == FaceName("block.top") }.edges, 2.0, "rim").orThrow()
        val rim = rimmed.faces.filter { it.name.value.startsWith("rim") }.map { it.name }.toSet()
        val corners = rimmed.faces.filter { it.name.value.startsWith("corner") }
        assertEquals(uprights.size, corners.size, "the uprights' fillets: ${rimmed.faces.map { it.name.value }}")

        assertEquals(emptySet(), Rounds.withLater(rimmed, setOf(rim.first())), "nothing lies over the rim's fillet")
        val unrimmed = Heals.deleteFaces(rimmed, setOf(rim.first())).orThrow()
        assertNear(cornered.properties.volume, checkedProperties(unrimmed).volume, 1e-9, "the later fillet off alone:")

        corners.forEach { corner ->
            val both = Rounds.withLater(rimmed, setOf(corner.name))
            assertEquals(rim + corner.name, both, "${corner.name} with the rim's fillet over its end")
            val left = Heals.deleteFaces(rimmed, both).orThrow()
            val others = uprights.filter { edge -> edge.midpoint.distanceTo(corner.bounds.center) > NEAR }
            val sharp = Blends.fillet(block, others, 6.0, "corner").orThrow()
            assertNear(sharp.properties.volume, checkedProperties(left).volume, 1e-9, "without ${corner.name} and the rim's fillet:")
            assertEquals(sharp.faces.map { it.name }.toSet(), left.faces.map { it.name }.toSet(), "the faces left")
        }
    }

    /**
     * A fillet taken off as a fillet, as deleting a file's fillet takes it off, from under a later one comes off as a face
     * deleted does: the later one comes off with it and is laid back on what is left (Wabeco tongue's end round, under the
     * round of the rim along its foot).
     */
    @Test
    fun aFilletTakenOffFromUnderALaterOneLeavesTheLaterOne() {
        val block = Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow()
        val uprights = block.edges.filter { edge -> abs(edge.curve.derivative(edge.start).normalized().z) > UPRIGHT }
        val cornered = Blends.fillet(block, uprights, 6.0, "corner").orThrow()
        val rimmed = Blends.fillet(cornered, cornered.faces.single { it.name == FaceName("block.top") }.edges, 2.0, "rim").orThrow()
        val corner = rimmed.faces.first { it.name.value.startsWith("corner") }
        val left = Rounds.remove(rimmed, setOf(corner.name)).orThrow()
        val others = uprights.filter { edge -> edge.midpoint.distanceTo(corner.bounds.center) > NEAR }
        val sharp = Blends.fillet(block, others, 6.0, "corner").orThrow()
        val afresh = Blends.fillet(sharp, sharp.faces.single { it.name == FaceName("block.top") }.edges, 2.0, "rim").orThrow()
        assertNear(afresh.properties.volume, checkedProperties(left).volume, 1e-9, "without ${corner.name}, the rim's fillet kept:")
        assertEquals(afresh.faces.map { it.name }.toSet(), left.faces.map { it.name }.toSet(), "the faces left, named as they were")
    }

    /**
     * The earlier fillet deleted alone goes from under the later one, which is laid back on what is left: the block's
     * upright sharp again and its top's rim rounded over the sharp corner (the door stop's radius 1 fillet off, its
     * radius 4 ones kept).
     */
    @Test
    fun aFilletDeletedFromUnderALaterOneLeavesTheLaterOne() {
        val block = Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow()
        val uprights = block.edges.filter { edge -> abs(edge.curve.derivative(edge.start).normalized().z) > UPRIGHT }
        val cornered = Blends.fillet(block, uprights, 6.0, "corner").orThrow()
        val rimmed = Blends.fillet(cornered, cornered.faces.single { it.name == FaceName("block.top") }.edges, 2.0, "rim").orThrow()
        val corner = rimmed.faces.first { it.name.value.startsWith("corner") }
        val left = Heals.deleteFaces(rimmed, setOf(corner.name)).orThrow()
        val others = uprights.filter { edge -> edge.midpoint.distanceTo(corner.bounds.center) > NEAR }
        val sharp = Blends.fillet(block, others, 6.0, "corner").orThrow()
        val afresh = Blends.fillet(sharp, sharp.faces.single { it.name == FaceName("block.top") }.edges, 2.0, "rim").orThrow()
        assertNear(afresh.properties.volume, checkedProperties(left).volume, 1e-9, "without ${corner.name}, the rim's fillet kept:")
        assertEquals(afresh.faces.map { it.name }.toSet(), left.faces.map { it.name }.toSet(), "the faces left, named as they were")
        assertTrue(left.faces.none { it.name == corner.name }, "the corner's fillet is gone")
    }

    private companion object {
        const val UPRIGHT = 0.5
        const val NEAR = 10.0
    }
}
