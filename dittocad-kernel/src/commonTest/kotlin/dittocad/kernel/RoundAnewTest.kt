package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.PathPiece
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RolledRound
import dittocad.kernel.construct.RoundAnew
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val THICK = 10.0
private const val HOLE = 3.0
private const val SINK = 2.0
private const val LIP = 0.8
private const val ROOT = 1.5
private const val TALL = 12.0

/**
 * A flat face with rounds beside it that run on into faces leaning away from the move (report 379) moves in one move,
 * each round made anew between the face where it now lies and the face it stays on: the body is the one made with the
 * face there in the first place, and one body is built for it, no fillet taken off and put back.
 */
class RoundAnewTest {
    private val top = FaceName("box.top")

    /** A plate [thick] with two holes countersunk [sink] deep at 45°, the rim of each countersink rounded. */
    private fun plate(thick: Double, sink: Double): Body =
        listOf(Vec3(NEAREST, NEAREST, -5.0), Vec3(40.0, 25.0, -5.0)).withIndex().fold(box(60.0, 40.0, thick)) { body, (index, at) ->
            val drilled = Booleans.subtract(body, cylinder(HOLE, 30.0, Frame.WORLD.copy(origin = at), "h$index")).orThrow()
            val sunk = Blends.chamfer(drilled, Blends.edgesBetween(drilled, top, FaceName("h$index.side0")), sink, "c$index").orThrow()
            val cone = sunk.faces.single { it.surface is Cone && it.name.value.startsWith("c$index") }
            Blends.fillet(sunk, Blends.edgesBetween(sunk, top, cone.name), LIP, "f$index").orThrow()
        }

    /** A block with a tooth gap cut down into its top, its flanks through [points]' fourth to sixth, its root rounded. */
    private fun toothed(points: List<Vec2>): Body {
        val block = Solids.extrude(Profile.polygon(points), Frame.WORLD, TALL, "p").orThrow()
        return Blends.fillet(block, listOf(upright(block, points[ROOT_AT])), ROOT, "root").orThrow()
    }

    private fun upright(body: Body, at: Vec2): Edge = body.edges.filter { it.curve is Line }.single { edge ->
        listOf(edge.startVertex.position, edge.endVertex.position).all { hypot(it.x - at.x, it.y - at.y) <= ON } &&
            edge.startVertex.position.z != edge.endVertex.position.z
    }

    /** Where the line through [a] and [b] meets the line through [c] and [d]. */
    private fun meeting(a: Vec2, b: Vec2, c: Vec2, d: Vec2): Vec2 {
        val (along, other) = (b - a) to (d - c)
        return a + along * (((c.x - a.x) * other.y - (c.y - a.y) * other.x) / (along.x * other.y - along.y * other.x))
    }

    /** [GAP] with the flank from its fourth point to its fifth moved [by] outward. */
    private fun withFlankOut(by: Double): List<Vec2> {
        val (from, to) = GAP[ROOT_AT - 1] to GAP[ROOT_AT]
        val out = (to - from).let { Vec2(it.y, -it.x) * (by / it.length) }
        val moved = mapOf(
            ROOT_AT - 1 to meeting(GAP[ROOT_AT - 2], from, from + out, to + out),
            ROOT_AT to meeting(to, GAP[ROOT_AT + 1], from + out, to + out),
        )
        return GAP.indices.map { moved[it] ?: GAP[it] }
    }

    /**
     * A track [high]: a wall whose outer side leans in by [lean] of a millimetre to each millimetre up, its outer top
     * rim rounded, swept round a stadium with sides [straight]. Its top is four flat pieces, ringed outside by two
     * cylinders and two tori that run smoothly into each other, over two flat sides and two cones. With no straight
     * it is a ring: two flat pieces ringed by two tori over two cones. Its path's ends turn at [half] its width, and its
     * inner side, upright, stands [inner] inside the path.
     */
    private fun track(high: Double, lean: Double, straight: Double = 20.0, half: Double = HALF, inner: Double = INNER): Body {
        val foot = Vec2(-OUTER, 0.0)
        val up = Vec2(lean, 1.0).let { it * (1 / it.length) }
        val centre = Vec2(foot.x + (LIP + (high - LIP) * up.x) / up.y, high - LIP)
        val section = listOf(
            Segment.LineTo(Vec2(inner, 0.0)),
            Segment.LineTo(Vec2(inner, high)),
            Segment.LineTo(Vec2(centre.x, high)),
            Segment.ArcTo(centre - Vec2(up.y, -up.x) * LIP, centre, counterclockwise = true),
            Segment.LineTo(foot),
        )
        val round = listOf(
            PathPiece.LineTo(Vec3(straight, 0.0, 0.0)),
            PathPiece.ArcTo(Vec3(straight, 2 * half, 0.0), Vec3(straight, half, 0.0), Vec3.Z),
            PathPiece.LineTo(Vec3(0.0, 2 * half, 0.0)),
            PathPiece.ArcTo(Vec3.ZERO, Vec3(0.0, half, 0.0), Vec3.Z),
        ).filter { straight > 0.0 || it is PathPiece.ArcTo }
        return Solids.sweep(
            Profile(ProfileLoop.Path(foot, section)),
            Frame(Vec3.ZERO, Vec3.Y, Vec3.Z),
            SweepPath(Vec3.ZERO, round),
            "t",
        ).orThrow()
    }

    /** The edge across [surface], a cone or a torus about an upright axis, from [from] to [to], which lie at one place round it. */
    private fun seam(surface: Surface, from: Vertex, to: Vertex): Edge = when (surface) {
        is Torus -> {
            val out = (from.position - surface.frame.origin).let { it - surface.frame.z * (it dot surface.frame.z) }.normalized()
            val circle = Circle(Frame(surface.frame.origin + out * surface.major, out, surface.frame.z), surface.minor)
            val (first, last) = listOf(from, to).sortedBy { circle.parameter(it.position) }
            val (start, end) = circle.parameter(first.position) to circle.parameter(last.position)
            if (end - start <= PI) Edge(circle, start, end, first, last) else Edge(circle, end, start + 2 * PI, last, first)
        }
        else -> Edge(Line(from.position, (to.position - from.position).normalized()), 0.0, from.position.distanceTo(to.position), from, to)
    }

    /**
     * [body] with its face [named], a piece of a cone or a torus between two arcs about its axis, in two faces that meet
     * along the line across it from the middle of one arc to the middle of the other, as a file holds a face its writer
     * parted at a seam.
     */
    private fun halved(body: Body, named: FaceName): Body {
        val face = body.faces.single { it.name == named }
        val rims = face.edges.filter { edge -> edge.curve.let { it is Circle && abs(it.frame.z.z) > 0.5 } }.groupBy { it.curve }.values
        val middles = rims.mapNotNull { it.singleOrNull() }.associateWith { Vertex(it.midpoint) }
        val halves = middles.mapValues { (edge, middle) ->
            val at = (edge.start + edge.end) / 2
            listOf(Edge(edge.curve, edge.start, at, edge.startVertex, middle), Edge(edge.curve, at, edge.end, middle, edge.endVertex))
        }
        // An arc already in halves, the face beside having been parted there, is parted where they meet.
        val (from, to) = rims.map { rim ->
            middles[rim.first()]
                ?: listOf(rim.first().startVertex, rim.first().endVertex).first {
                    it === rim.last().startVertex ||
                        it === rim.last().endVertex
                }
        }
        val seam = seam(face.surface, from, to)
        val inHalves = { use: Coedge ->
            halves[use.edge]?.let { both -> (if (use.forward) both else both.asReversed()).map { Coedge(it, use.forward) } } ?: listOf(use)
        }
        return Body(
            body.faces.flatMap { each ->
                val loops = each.loops.map { Loop(it.coedges.flatMap(inHalves)) }
                if (each !== face) {
                    listOf(Face(each.surface, each.forward, loops, each.name, each.origins))
                } else {
                    RegionTracer(each.surface, each.forward, Tolerance.DEFAULT).trace(loops.flatMap(Loop::coedges), listOf(seam))
                        .mapIndexed { index, region -> Face(each.surface, each.forward, region, FaceName("$named/$index")) }
                }
            },
        )
    }

    private fun <T> built(work: () -> T): Pair<T, Long> = MoveWork.built.let { before -> work() to MoveWork.built - before }

    /** The countersinks and their lips go with the top and keep their size, as a chamfer keeps its width (owner, 2026-11-18). */
    @Test
    fun aTopPulledOverRoundedCountersinksIsThePlateMadeThatThick() = listOf(0.5, 3.0, -0.5, -1.5, -6.0).forEach { by ->
        val (moved, bodies) = built { Shells.moveFace(plate(THICK, SINK), top, by).orThrow() }
        assertNear(checkedProperties(plate(THICK + by, SINK)).volume, checkedProperties(moved).volume, what = "moved $by:")
        assertEquals(1L, bodies, "bodies built for a move of $by")
    }

    /**
     * The top goes down past where its countersinks, which go with it, reach the bottom: their bores are gone and they
     * go on through the plate, until the top reaches the bottom. It goes up without end.
     */
    @Test
    fun theRangeOfATopOverRoundedCountersinksEndsWhereTheTopReachesTheBottom() {
        val range = Shells.moveRange(plate(THICK, SINK), top)
        assertTrue(abs(range.start + THICK) <= 2e-3, "down $THICK as far as the bottom: $range")
        assertEquals(Double.POSITIVE_INFINITY, range.endInclusive, "up without end: $range")
    }

    /**
     * The top pushed down past where its countersinks reach the bottom leaves them going on through the plate, their
     * bores gone: the plate made that thick out of the top of the plate as it was, countersinks and lips and all.
     */
    @Test
    fun aTopPushedPastWhereItsCountersinksReachTheBottomTakesThemThrough() = listOf(-8.5, -9.5).forEach { by ->
        val moved = Shells.moveFace(plate(THICK, SINK), top, by).orThrow()
        val lowered = plate(THICK, SINK).transformed(Transform.translation(Vec3(0.0, 0.0, by)))
        val made = Booleans.intersect(lowered, box(60.0, 40.0, THICK + by, name = "slab")).orThrow()
        assertNear(checkedProperties(made).volume, checkedProperties(moved).volume, what = "moved $by:")
        assertTrue(moved.faces.none { it.name.value.startsWith("h") }, "the bores are gone: ${moved.faces.map { it.name }}")
    }

    /**
     * The report's own face in small: a top ringed by rounds that run into each other, cylinders along the straights
     * and tori round the ends, over sides drafted a degree as a file's slots are, or leaning far. Each round is made
     * anew and ends on its neighbour where the two then meet.
     */
    @Test
    fun aTopRingedByRoundsOverLeaningSidesIsTheTrackMadeThatHigh() = listOf(DRAFT, 1.0 / 3.0).forEach { lean ->
        val track = track(TALL, lean)
        val top = track.faces.first { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }
        assertEquals(2, track.faces.count { it.surface is Torus }, "the ring's tori")
        listOf(0.5, 2.0, -0.5, -2.0).forEach { by ->
            val (moved, bodies) = built { Shells.moveFace(track, top.name, by).orThrow() }
            assertNear(
                checkedProperties(track(TALL + by, lean)).volume,
                checkedProperties(moved).volume,
                what = "leaning $lean, moved $by:",
            )
            assertEquals(track.faces.map { it.name }, moved.faces.map { it.name }, "every face named as it was")
            assertEquals(1L, bodies, "bodies built for a move of $by")
        }
    }

    /**
     * The report's face as its file holds it: a cone under a round lies in two faces, parted where the round is not, as
     * round a hole whose rim's two rounds each run on into both halves of its cone. A round is made anew between the top
     * and the cone whichever pieces of them it touches, round a track and round a ring.
     */
    @Test
    fun aRoundOverAConeInTwoFacesIsMadeAnewAsOverOne() = listOf(20.0, 0.0).forEach { straight ->
        val whole = track(TALL, DRAFT, straight)
        val track = whole.faces.filter { it.surface is Cone }.fold(whole) { body, cone -> halved(body, cone.name) }
        val top = track.faces.first { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }
        assertEquals(4, track.faces.count { it.surface is Cone }, "the cones' halves")
        assertNear(checkedProperties(whole).volume, checkedProperties(track).volume, what = "with its cones in halves:")
        listOf(0.5, 2.0, -0.5, -2.0).forEach { by ->
            val (moved, bodies) = built { Shells.moveFace(track, top.name, by).orThrow() }
            assertNear(
                checkedProperties(track(TALL + by, DRAFT, straight)).volume,
                checkedProperties(moved).volume,
                what = "straights of $straight, moved $by:",
            )
            assertEquals(track.faces.map { it.name }, moved.faces.map { it.name }, "every face named as it was")
            assertEquals(1L, bodies, "bodies built for a move of $by")
        }
    }

    /**
     * A top ringed by rounds over leaning sides, a pocket cut up under it from below: dragged down past the pocket's
     * roof, the top opens into it, so its faces meet differently, and each round is still made anew between the top
     * where it now lies and the side it stays on. The body is the track made that high with the same pocket.
     */
    @Test
    fun aTopRingedByRoundsDraggedDownIntoAPocketUnderItOpensIntoIt() = listOf(DRAFT, 1.0 / 3.0).forEach { lean ->
        val pocket = { high: Double -> box(4.0, 12.0, high, Vec3(8.0, -9.0, -1.0), "pocket") }
        val track = Booleans.subtract(track(TALL, lean), pocket(TALL)).orThrow()
        val top = track.faces.first { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }
        val moved = Shells.shiftFace(track, top.name, Vec3(0.0, 0.0, -2.0)).orThrow()
        val made = Booleans.subtract(track(TALL - 2.0, lean), pocket(TALL)).orThrow()
        assertNear(checkedProperties(made).volume, checkedProperties(moved).volume, what = "leaning $lean:")
        // The top's pieces either side of the pocket each answer to the top, as the fillets put back find them so.
        assertTrue(moved.faces.count { top.name in it.origins } >= 1, "leaning $lean: the top answers to its name")
    }

    /** The flat side of [track] that faces back along y, the outer one where [outer] and the hole's else. */
    private fun sideOf(track: Body, outer: Boolean): Face = track.faces.single { face ->
        val at = face.edges.first().midpoint
        face.surface is Plane && face.normalAt(at).y < -0.5 && (at.y < 0.0) == outer
    }

    /**
     * A slot's wall moved (the report's plate: its slots' walls, drafted a degree, each running into the round ends of
     * the slot) keeps the slot's ends round: each end is the round between the two walls where they then lie, a cone
     * between walls that lean, and the rounds along the ends' rims are made anew over them. Inside out on a track's
     * outer side, the cones and the rounds over them whole and in halves, the body is the track made that much wider
     * about the same hole.
     */
    @Test
    fun aLeaningWallMovedKeepsTheEndsBetweenItAndTheFarWallRound() = listOf(false, true).forEach { inHalves ->
        val whole = track(TALL, DRAFT)
        val ends = whole.faces.filter { inHalves && (it.surface is Cone || it.surface is Torus) }
        val track = ends.fold(whole) { body, end -> halved(body, end.name) }
        assertNear(checkedProperties(whole).volume, checkedProperties(track).volume, what = "with its ends in halves:")
        listOf(0.5, 2.0, -0.5, -2.0).forEach { by ->
            val wider = by * sqrt(1.0 + DRAFT * DRAFT) / 2
            val (moved, bodies) = built { Shells.moveFace(track, sideOf(track, outer = true).name, by).orThrow() }
            assertNear(
                checkedProperties(track(TALL, DRAFT, half = HALF + wider, inner = INNER + wider)).volume,
                checkedProperties(moved).volume,
                what = "cones in halves $inHalves, moved $by:",
            )
            assertEquals(track.faces.map { it.name }, moved.faces.map { it.name }, "every face named as it was")
            assertEquals(1L, bodies, "bodies built for a move of $by")
        }
    }

    /**
     * A slot's wall carried along a line, as a drag of it with its size held carries it, keeps the slot's ends round as
     * a move along its normal does, though it goes there in steps: each step makes the ends anew on the body the last
     * one left.
     */
    @Test
    fun aLeaningWallCarriedInStepsKeepsTheEndsRound() {
        val track = track(TALL, DRAFT)
        val wall = sideOf(track, outer = true)
        val way = wall.normalAt(wall.edges.first().midpoint)
        listOf(FAR_OUT, -FAR_OUT / 2).forEach { by ->
            val wider = by * sqrt(1.0 + DRAFT * DRAFT) / 2
            val (moved, bodies) = built { Shells.shiftFace(track, wall.name, way * by).orThrow() }
            assertNear(
                checkedProperties(track(TALL, DRAFT, half = HALF + wider, inner = INNER + wider)).volume,
                checkedProperties(moved).volume,
                what = "carried $by:",
            )
            assertEquals(track.faces.map { it.name }, moved.faces.map { it.name }, "every face named as it was")
            assertTrue(bodies > 1L, "carried $by in $bodies steps")
        }
    }

    /**
     * [track] round a path that tapers, from ends of radius [WIDE_END] to [NARROW_END] [TAPER_LENGTH] apart: its flat
     * sides converge, so a round end between a side and the far one slides along the far one many times as far as
     * the side goes.
     */
    private fun tapered(): Body {
        val foot = Vec2(-OUTER, 0.0)
        val up = Vec2(DRAFT, 1.0).let { it * (1 / it.length) }
        val centre = Vec2(foot.x + (LIP + (TALL - LIP) * up.x) / up.y, TALL - LIP)
        val section = listOf(
            Segment.LineTo(Vec2(INNER, 0.0)),
            Segment.LineTo(Vec2(INNER, TALL)),
            Segment.LineTo(Vec2(centre.x, TALL)),
            Segment.ArcTo(centre - Vec2(up.y, -up.x) * LIP, centre, counterclockwise = true),
            Segment.LineTo(foot),
        )
        val lean = (WIDE_END - NARROW_END) / TAPER_LENGTH
        val (low, high) = Vec3(lean, -sqrt(1 - lean * lean), 0.0) to Vec3(lean, sqrt(1 - lean * lean), 0.0)
        val (wide, narrow) = Vec3(0.0, WIDE_END, 0.0) to Vec3(TAPER_LENGTH, WIDE_END, 0.0)
        val start = wide + low * WIDE_END
        val round = listOf(
            PathPiece.LineTo(narrow + low * NARROW_END),
            PathPiece.ArcTo(narrow + high * NARROW_END, narrow, Vec3.Z),
            PathPiece.LineTo(wide + high * WIDE_END),
            PathPiece.ArcTo(start, wide, Vec3.Z),
        )
        return Solids.sweep(
            Profile(ProfileLoop.Path(foot, section)),
            Frame(start, low * -1.0, Vec3.Z),
            SweepPath(start, round),
            "t",
        ).orThrow()
    }

    /**
     * A tapered slot's wall moved (the report's box: a wall, a cone at the slot's end, and the rounds along the rims of
     * both, made anew together): the round ends slide along the far wall, the rounds along the rims part from those over
     * the ends where their middle lines now touch, and the floor's pieces part along a line between their new corners.
     * Moved back, the slot is as it was.
     */
    @Test
    fun aTaperedSlotsWallMovedSlidesItsRoundEndsAlongTheFarWall() = listOf(SLIGHT, 0.5, -SLIGHT, -0.5).forEach { by ->
        val track = tapered()
        val wall = sideOf(track, outer = true)
        val (moved, bodies) = built { Shells.moveFace(track, wall.name, by).orThrow() }
        checkedProperties(moved)
        assertEquals(track.faces.map { it.name }, moved.faces.map { it.name }, "every face named as it was")
        assertEquals(1L, bodies, "bodies built for a move of $by")
        val back = Shells.moveFace(moved, wall.name, -by).orThrow()
        assertNear(checkedProperties(track).volume, checkedProperties(back).volume, what = "moved $by and back:")
    }

    /** An upright slot's wall moved keeps its ends round too, each a cylinder between the walls: the track's hole, made that much narrower or wider. */
    @Test
    fun anUprightWallMovedKeepsTheEndsBetweenItAndTheFarWallRound() {
        val track = track(TALL, DRAFT)
        listOf(0.5, 2.0, -0.5, -2.0).forEach { by ->
            val (moved, bodies) = built { Shells.moveFace(track, sideOf(track, outer = false).name, by).orThrow() }
            assertNear(
                checkedProperties(track(TALL, DRAFT, inner = INNER + by / 2)).volume,
                checkedProperties(moved).volume,
                what = "moved $by:",
            )
            assertEquals(track.faces.map { it.name }, moved.faces.map { it.name }, "every face named as it was")
            assertEquals(1L, bodies, "bodies built for a move of $by")
        }
    }

    /**
     * A slot's wall goes on into the slot until the slot closes, its round ends left no width, and on past that, the
     * slot filled; and back from it past where the face the slot is cut in closes between the wall and the round along
     * that face's rim, the volume the wall sweeps then cutting through the rim, a sound solid.
     */
    @Test
    fun theRangeOfASlotsWallRunsPastWhereTheSlotClosesAndPastWhereTheFaceItIsCutInDoes() {
        val track = track(TALL, DRAFT)
        val side = sideOf(track, outer = false).name
        val range = Shells.moveRange(track, side)
        val slot = 2 * (HALF - INNER)
        val strip = INNER + OUTER - LIP * sqrt(1.0 + DRAFT * DRAFT) - (TALL - LIP) * DRAFT
        assertTrue(range.endInclusive > slot + PAST_SLOT, "in past $slot, where the slot closes: $range")
        val closed = checkedProperties(Shells.moveFace(track, side, slot).orThrow()).volume
        assertNear(closed, checkedProperties(Shells.moveFace(track, side, slot + PAST_SLOT).orThrow()).volume, what = "filled past it:")
        assertTrue(range.start < -strip - PAST_SLOT, "back past $strip, where the face above closes: $range")
        val through = Shells.moveFace(track, side, -(strip + PAST_SLOT)).orThrow()
        assertEquals(
            emptyList<String>(),
            BodyCheck.findings(through).map {
                it.message
            },
            "back past where the face above closes: the check",
        )
        assertTrue(through.properties.volume < checkedProperties(track).volume, "the rim cut through")
    }

    @Test
    fun aToothsFlankMovedWithItsRoundedRootIsTheToothMadeSo() {
        val tooth = toothed(GAP)
        val root = tooth.faces.single { it.name.value.startsWith("root") }
        // Of the two flanks the root runs into, the one from the block's top down to the root, which faces back along x.
        val flank = tooth.faces.single { face ->
            face !== root && face.edges.any { it in root.edges } &&
                face.normalAt(face.edges.first().midpoint).x < -0.5
        }
        listOf(1.0, -1.0).forEach { by ->
            val (moved, bodies) = built { Shells.moveFace(tooth, flank.name, by).orThrow() }
            assertNear(checkedProperties(toothed(withFlankOut(by))).volume, checkedProperties(moved).volume, what = "moved $by:")
            assertEquals(1L, bodies, "bodies built for a move of $by")
        }
    }

    /** A boss on a plate with a flat rib, the boss's foot rounded at [foot] and the rib's foot along it rounded after. */
    private fun bossWithRib(foot: Double): Body {
        val plate = box(40.0, 40.0, 4.0, Vec3(-20.0, -20.0, -4.0), "plate")
        val boss = cylinder(8.0, 10.0, Frame.WORLD, "boss")
        val rib = box(16.0, 4.0, 10.0, Vec3(0.0, -2.0, 0.0), "rib")
        val base = Booleans.union(Booleans.union(plate, boss).orThrow(), rib).orThrow()
        val ring = base.edges.filter { edge ->
            edge.curve is Circle && abs(edge.midpoint.z) < ON && edge.startVertex.position.distanceTo(Vec3.ZERO) < 9.0
        }
        val ringed = Blends.fillet(base, ring, foot, "ring").orThrow()
        val ribSide = ringed.faces.first { face ->
            face.surface is Plane && face.normalAt(face.edges.first().midpoint).y > 0.5 && face.edges.first().midpoint.y < 10.0
        }
        val ribFoot = ribSide.edges.filter { edge ->
            val other = ringed.facesOn(edge).first { it !== ribSide }
            other.name.value.startsWith("ring") ||
                other.name.value.startsWith("boss") ||
                (other.surface is Plane && other.normalAt(edge.midpoint).z > 0.5)
        }
        return Blends.fillet(ringed, ribFoot, RIB_FOOT, "ribFoot").orThrow()
    }

    /**
     * A torus fillet whose secondary pipe round (along a traced torus-plane spine) joins a cylinder fillet along the
     * plate smoothly resizes in place: the traced spine finds where it touches the cylinder's line and the resized solid
     * matches building at the new radius from scratch.
     */
    @Test
    fun aTorusUnderASecondaryPipeRoundJoiningACylinderResizesInPlace() {
        val body = bossWithRib(BOSS_FOOT)
        assertTrue(
            body.faces.any { face -> (face.surface as? Pipe)?.spine is IntersectionCurve },
            "secondary fillet sweeps along a traced intersection curve",
        )
        val ring = body.faces.filter { it.name.value.startsWith("ring") && it.surface is Torus }.mapTo(LinkedHashSet()) { it.name }
        assertTrue(ring.isNotEmpty(), "torus ring fillet")
        listOf(BOSS_FOOT + 0.5, BOSS_FOOT - 0.3).forEach { radius ->
            val (inPlace, fellBack) = RoundWork.inPlace to RoundWork.notInPlace
            val resized = Rounds.resize(body, ring, radius, alone = true).orThrow()
            assertEquals(1L, RoundWork.inPlace - inPlace, "resized in place at $radius")
            assertEquals(0L, RoundWork.notInPlace - fellBack, "never fell back at $radius")
            assertNear(checkedProperties(bossWithRib(radius)).volume, checkedProperties(resized).volume, what = "resized to $radius:")
        }
    }

    /**
     * A file's torus fillet whose first edge lies off the torus within file fit still places its centre on the torus's
     * own spine circle rather than projecting off the stray edge midpoint.
     */
    @Test
    fun aTorusWithALooseEdgePlacesItsCentreOnItsOwnSpine() {
        val plate = box(40.0, 40.0, 4.0, Vec3(-20.0, -20.0, -4.0), "plate")
        val boss = cylinder(8.0, 10.0, Frame.WORLD, "boss")
        val solid = Booleans.union(plate, boss).orThrow()
        val ringed = Blends.fillet(solid, Blends.edgesBetween(solid, FaceName("plate.top"), FaceName("boss.side0")), BOSS_FOOT, "ring")
            .orThrow()
        val torusFace = ringed.faces.single { it.surface is Torus }
        val round = Rounds.roundOf(ringed, torusFace.name, Tolerance.DEFAULT)!!
        val firstLoop = torusFace.loops.first()
        val original = firstLoop.coedges.first().edge
        val off = Vec3(LOOSEST_FIT / 2.0, 0.0, LOOSEST_FIT / 2.0)
        val looseCurve = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(original.startVertex.position, original.midpoint + off, original.endVertex.position),
        )
        val looseEdge = Edge(looseCurve, 0.0, 1.0, original.startVertex, original.endVertex)
        val perturbed = Face(
            torusFace.surface,
            torusFace.forward,
            listOf(Loop(listOf(Coedge(looseEdge, true)) + firstLoop.coedges.drop(1))) + torusFace.loops.drop(1),
            torusFace.name,
        )
        val sides = round.sides.first.map { ringed.faceCalled(it)!! } to round.sides.second.map { ringed.faceCalled(it)!! }
        val resized = RolledRound(perturbed, sides, Tolerance.DEFAULT, BOSS_FOOT + 0.5).made(
            object : RoundAnew.Placing {
                override fun surfaceOf(face: Face): Surface = face.surface
                override fun gone(face: Face, p: Vec3): Vec3 = Vec3.ZERO
            },
        )
        val torus = resized.surface as Torus
        assertNear(BOSS_FOOT + 0.5, torus.minor, 1e-9, "resized minor radius")
        assertNear((torusFace.surface as Torus).major + 0.5, torus.major, 1e-9, "resized major radius")
    }

    @Test
    fun rollingOnAReversedSupportKeepsTheCentreOnTheSameSide() {
        val plate = box(40.0, 40.0, 4.0, Vec3(-20.0, -20.0, -4.0), "plate")
        val boss = cylinder(8.0, 10.0, Frame.WORLD, "boss")
        val solid = Booleans.union(plate, boss).orThrow()
        val plateTop = FaceName("plate.top")
        val side = FaceName("boss.side0")
        val ringed = Blends.fillet(solid, Blends.edgesBetween(solid, plateTop, side), BOSS_FOOT, "ring").orThrow()
        val fillet = ringed.faces.single { it.surface is Torus }
        val floor = ringed.faceCalled(plateTop)!!
        val wall = ringed.faceCalled(side)!!
        val base = wall.surface as Cylinder
        val grown = base.copy(radius = base.radius + 0.5)
        listOf(false, true).forEach { reversed ->
            val file = base.written(fillet.edges.first().midpoint, -TALL, TALL, outward = !reversed)
            val support = Face(file, wall.forward != reversed, wall.loops, side)
            val rolled = RolledRound(fillet, listOf(floor) to listOf(support), Tolerance.DEFAULT)
            val result = rolled.made(
                object : RoundAnew.Placing {
                    override fun surfaceOf(face: Face): Surface = if (face === support) grown else face.surface
                    override fun turned(face: Face): Boolean = face === support && reversed
                    override fun gone(face: Face, p: Vec3): Vec3 = Vec3.ZERO
                },
            )
            val torus = result.surface as Torus
            assertNear(grown.radius + BOSS_FOOT, torus.major, ON, "centre outside the wall")
            assertNear(BOSS_FOOT, torus.minor, ON, "kept radius")
        }
    }

    private companion object {
        const val ON = 1e-9
        const val ROOT_AT = 4

        /** Half the width of the track's path, and how far inside the path its inner side stands. */
        const val FAR_OUT = 6.0
        const val HALF = 5.0
        const val INNER = 2.0

        /** How far outside its path the foot of the track's outer side stands. */
        const val OUTER = 6.0

        /** A draft of one degree, as the sides of a file's slots lean: its tangent. */
        const val DRAFT = 0.017455064928217585

        /** How far past where the slot closes its wall is moved. */
        const val PAST_SLOT = 0.1

        /** A move as small as a drag's first step. */
        const val SLIGHT = 0.005

        /** The tapered track's ends, their radii and how far apart they stand. */
        const val WIDE_END = 5.0
        const val NARROW_END = 4.0
        const val TAPER_LENGTH = 20.0

        /** How far the first hole's axis stands from the two sides nearest it. */
        const val NEAREST = 12.0

        /** Boss foot and rib foot fillet radii for in-place torus resize tests. */
        const val BOSS_FOOT = 1.0
        const val RIB_FOOT = 0.3

        /** A block 40 by 20 with a tooth gap from its top edge down to a root at (20, 8). */
        val GAP =
            listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 20.0), Vec2(26.0, 20.0), Vec2(20.0, 8.0), Vec2(14.0, 20.0), Vec2(0.0, 20.0))
    }
}
