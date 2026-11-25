package dittocad.kernel

import dittocad.kernel.construct.CarriedFace
import dittocad.kernel.construct.Going
import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Side
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.breaksCrossed
import dittocad.kernel.geometry.cutAt
import dittocad.kernel.geometry.piecesAt
import dittocad.kernel.geometry.piecesNear
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.geometry.seamed
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A face beside a moved face, carried along the edges the two share: it keeps the part of its surface it lies on, each
 * corner goes as far as the moved face's edge does there, once, and its far side stays. A file's toolhead writes such a
 * face along a line of its parameters inside its surface, in several edges, with other faces' edges along the same line.
 */
class CarriedFaceTest {
    @Test
    fun aCutKeepsThePartTheFaceLiesOnWhateverEdgesRunAlongTheCut() {
        // The face lies on the half of a patch below its middle line of v; four of its edges along that line lie a hair
        // above it, as a file's edges lie a little off a line of their surface's parameters. Their middles say nothing
        // of the side: the three below it do.
        val patch = flat(Vec2(WIDTH, 2 * DEPTH))
        val edge = (0..COUNT).map { Vec2(it.toDouble() / COUNT, HALF) }
        val below = listOf(Vec2(HALF, 0.0), Vec2(0.0, HALF / 2), Vec2(1.0, HALF / 2))
        val along = (1..ALONG).map { Vec2(it.toDouble() / (ALONG + 1), HALF + HAIR) }
        val (part, side) = assertNotNull(patch.cutAt(edge, below + along, ON_SIDE))
        assertEquals(Side.END_V, side, "the side the face keeps")
        assertEquals(HALF, part.spanV.endInclusive, HAIR, "the part ends at the cut")
        assertEquals(0.0, part.spanV.start, "the part runs on to the face's far side")
    }

    @Test
    fun anEdgeAlongASeamIsReadOnTheSideTheFaceLies() {
        // A tube closed in u, the face on the first half of it: an edge on the seam, found at either end of u, is read
        // at the start, where the face is.
        val tube = tube()
        val edge = listOf(Vec2(0.0, 0.0), Vec2(0.0, HALF), Vec2(1.0, HALF), Vec2(1.0, 1.0))
        val inside = listOf(Vec2(HALF / 2, 0.0), Vec2(HALF, HALF), Vec2(HALF / 2, 1.0))
        assertEquals(edge.map { Vec2(0.0, it.y) }, tube.seamed(edge, inside, ON_SIDE))
        assertEquals(Side.START_U, tube.cutAt(tube.seamed(edge, inside, ON_SIDE), inside, ON_SIDE)?.second)
    }

    @Test
    fun aCornerBetweenTwoEdgesCarriedInTurnGoesOnce() {
        // A flat face whose side y = 1 is two edges, both shared with a flat face beside it that moves up: the side goes
        // up as far as the moved face, its corner between the two edges too, and the far side stays.
        val corners = listOf(Vec3(0.0, DEPTH, 0.0), Vec3(1.0, DEPTH, 0.0), Vec3(2.0, DEPTH, 0.0), Vec3(2.0, 0.0, 0.0), Vec3(0.0, 0.0, 0.0))
        val vertices = corners.map(::Vertex)
        val edges = vertices.indices.map { i -> line(vertices[i], vertices[(i + 1) % vertices.size]) }
        val surface = flat(Vec2(WIDTH, DEPTH))
        val face = Face(surface, true, listOf(Loop(edges.map { Coedge(it, true) })), FaceName("carried"))
        val moved = Face(Plane(Frame(Vec3(0.0, DEPTH, 0.0), Vec3.X, Vec3.Y)), true, emptyList(), FaceName("moved"))
        val along = edges.take(2).map { it to moved }
        val carrying = assertNotNull(CarriedFace.of(face, along, Tolerance.DEFAULT, emptyMap()), "the face is carried")
        val offset = OffsetMove({ if (it === moved) MOVE else 0.0 }, Tolerance.DEFAULT)
        val carried = assertNotNull(carrying.carried(offset), "carried along both")
        corners.forEach { p ->
            val went = carried.point(surface.parameters(p)) - p
            val asked = if (p.y == DEPTH) Vec3(0.0, 0.0, MOVE) else Vec3.ZERO
            assertTrue(went.distanceTo(asked) <= MISS, "the corner at $p went $went, asked $asked")
        }
    }

    @Test
    fun aSideMissedAtAJoinOfItsPiecesIsMadeFinerEitherSide() {
        // A patch of two pieces along u that meet at a full knot at u = 0, as a file writes a round in pieces ending at
        // its faces' corners. A side's point missed there, at the knot or a rounding off it as a file's parameters lie,
        // is drawn by both pieces: both are made finer, not only the one before it, which may hold nothing asked.
        val knotsU = listOf(-1.0, -1.0, -1.0, -1.0, 0.0, 0.0, 0.0, WIDTH, WIDTH, WIDTH, WIDTH)
        val xs = listOf(-1.0, -2.0 / 3, -1.0 / 3, 0.0, WIDTH / 3, 2 * WIDTH / 3, WIDTH)
        val patch = BSplineSurface(3, 3, knotsU, CUBIC, xs.map { x -> (0..3).map { j -> Vec3(x, DEPTH * j / 3, 0.0) } })
        val both = listOf(-1.0 to 0.0, 0.0 to WIDTH)
        listOf(0.0, ROUNDING, -ROUNDING).forEach { t -> assertEquals(both, patch.piecesAt(Side.END_V, t), "a point at the join, $t") }
        assertEquals(listOf(0.0 to WIDTH), patch.piecesAt(Side.END_V, HALF), "a point inside a piece")
        assertEquals(listOf(-1.0 to 0.0, 0.0 to WIDTH), patch.piecesAt(Side.START_V, 0.0), "either side along u")
    }

    @Test
    fun aSideFollowsAMovedFaceAcrossAJoinWhereItsCurvatureChanges() {
        // A flat face whose side y = 1 lies along a moved B-spline face that is flat up to x = 1 and bends up past it,
        // its pieces meeting there at a full knot, smooth but with a change of curvature, as a file writes a round run
        // on from a flat. The moved face's offset turns sharply where its curvature changes, and the side with it.
        val corners = listOf(Vec3(0.0, DEPTH, 0.0), Vec3(WIDTH, DEPTH, 0.0), Vec3(WIDTH, 0.0, 0.0), Vec3(0.0, 0.0, 0.0))
        val vertices = corners.map(::Vertex)
        val edges = vertices.indices.map { i -> line(vertices[i], vertices[(i + 1) % vertices.size]) }
        val face = Face(flat(Vec2(WIDTH, DEPTH)), true, listOf(Loop(edges.map { Coedge(it, true) })), FaceName("carried"))
        val moved = Face(bent(), true, emptyList(), FaceName("moved"))
        assertEquals(
            1,
            (moved.surface as BSplineSurface).breaksCrossed(edges.first().curve, 0.0, WIDTH, COUNT).size,
            "the side crosses the join once",
        )
        val carrying =
            assertNotNull(CarriedFace.of(face, listOf(edges.first() to moved), Tolerance.DEFAULT, emptyMap()), "the face is carried")
        val offset = OffsetMove({ if (it === moved) MOVE else 0.0 }, Tolerance.DEFAULT)
        val carried = assertNotNull(carrying.carried(offset), "carried across the join")
        (0..COUNT).map { Vec3(WIDTH * it / COUNT, DEPTH, 0.0) }.forEach { p ->
            val went = carried.point(face.surface.parameters(p)) - p
            val asked = moved.normalAt(p) * MOVE
            assertTrue(went.distanceTo(asked) <= MISS, "the edge's point at $p went $went, asked $asked")
        }
    }

    @Test
    fun aSideAlongALooseEdgeFollowsAsNearlyAsItCan() {
        // The bent face's side again, the flat face's edge along it written loosely, its middle a little above the face
        // as a file's edge may lie: the side is fitted as near the moved face's offset as a tight edge's would be, and
        // as loosely as the edge lies only where it cannot be fitted so near (the Voron toolhead's faces by face 439).
        val corners = listOf(Vec3(0.0, DEPTH, 0.0), Vec3(WIDTH, DEPTH, 0.0), Vec3(WIDTH, 0.0, 0.0), Vec3(0.0, 0.0, 0.0))
        val vertices = corners.map(::Vertex)
        val lifted = BSplineCurve(3, CUBIC, (0..3).map { i -> Vec3(WIDTH * i / 3, DEPTH, if (i in 1..2) LIFTED else 0.0) })
        val side = Edge(lifted, 0.0, 1.0, vertices[0], vertices[1])
        val edges = listOf(side) + (1 until vertices.size).map { i -> line(vertices[i], vertices[(i + 1) % vertices.size]) }
        val face = Face(flat(Vec2(WIDTH, DEPTH)), true, listOf(Loop(edges.map { Coedge(it, true) })), FaceName("carried"))
        val moved = Face(bent(), true, emptyList(), FaceName("moved"))
        val loose = mapOf(side to LIFTED)
        val carrying = assertNotNull(CarriedFace.of(face, listOf(side to moved), Tolerance.DEFAULT, loose), "the face is carried")
        val offset = OffsetMove({ if (it === moved) MOVE else 0.0 }, Tolerance.DEFAULT)
        val carried = assertNotNull(carrying.carried(offset), "carried along the loose edge")
        (0..COUNT).map { Vec3(WIDTH * it / COUNT, DEPTH, 0.0) }.forEach { p ->
            val went = carried.point(face.surface.parameters(p)) - p
            val asked = moved.normalAt(p) * MOVE
            assertTrue(went.distanceTo(asked) <= MISS, "the side's point at $p went $went, asked $asked")
        }
    }

    @Test
    fun aSideAlongAFaceCarriedItselfKinksWhereThatFaceDid() {
        // A flat face carried along a side, its carried B-spline kinked across that side at x = 1, as a face carried along
        // a moved face whose offset kinks there is; the face beside it along y = 1 is carried in turn as the first went
        // there, and follows it through the kink (the Voron toolhead's face 424 by face 425, refused past 0.1 mm).
        val first = Face(flat(Vec2(WIDTH, DEPTH)), true, emptyList(), FaceName("carried first"))
        val kinked = BSplineSurface(
            1,
            1,
            listOf(0.0, 0.0, HALF, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(0.0 to 0.0, 1.0 to MOVE, WIDTH to MOVE / 2).map { (x, z) -> listOf(Vec3(x, 0.0, 0.0), Vec3(x, DEPTH, z)) },
        )
        val goes = { p: Vec3 -> kinked.point(first.surface.parameters(p)) - p }
        val corners = listOf(Vec3(0.0, DEPTH, 0.0), Vec3(WIDTH, DEPTH, 0.0), Vec3(WIDTH, 2 * DEPTH, 0.0), Vec3(0.0, 2 * DEPTH, 0.0))
        val vertices = corners.map(::Vertex)
        val edges = vertices.indices.map { i -> line(vertices[i], vertices[(i + 1) % vertices.size]) }
        val beside =
            BSplineSurface(3, 3, CUBIC, CUBIC, (0..3).map { i -> (0..3).map { j -> Vec3(WIDTH * i / 3, DEPTH * (1 + j / 3.0), 0.0) } })
        val face = Face(beside, true, listOf(Loop(edges.map { Coedge(it, true) })), FaceName("carried in turn"))
        val carrying =
            assertNotNull(CarriedFace.of(face, listOf(edges.first() to first), Tolerance.DEFAULT, emptyMap()), "the face is carried")
        val going = Going({ 0.0 }, mapOf(first.name to (kinked to goes)))
        val carried = assertNotNull(carrying.carried(going), "carried as the first went, through its kink")
        (0..COUNT).map { Vec3(WIDTH * it / COUNT, DEPTH, 0.0) }.forEach { p ->
            val went = carried.point(face.surface.parameters(p)) - p
            assertTrue(went.distanceTo(goes(p)) <= MISS, "the side's point at $p went $went, asked ${goes(p)}")
        }
    }

    @Test
    fun aSideRunOnPastTheFilesBorderFollowsTheMovedFaceThere() {
        // Two halves of one surface bent along v, the half u < 1/2 moved, the other carried along the seam between them;
        // the surface run on straight past its border at v = 0, as a move runs on the walls beside a moved face. A face
        // crossing there at a slant puts the moved corner past the border, on the seam run on: the carried half's run-on
        // follows the moved half's offset there too, though the seam's curve, drawn on past its end, bends off the
        // straight run-on (the Voron toolhead's face 440 by face 439, its bottom corner a quarter of a micron off at 0.15 mm).
        val profile = listOf(0.0 to 0.0, DEPTH / 3 to 0.0, 2 * DEPTH / 3 to BEND, DEPTH to 2 * BEND)
        // Each line along v leaves the border leaning its own way, so that the run-on is twisted, and its offset no
        // longer straight.
        val lean = { x: Double -> listOf(0.0, TWIST * x, 0.0, 0.0) }
        val row = { x: Double -> profile.zip(lean(x)) { (y, z), up -> Vec3(x, y, z + up) } }
        val surface = BSplineSurface(3, 3, CUBIC, CUBIC, (0..3).map { i -> row(WIDTH * i / 3) }).runOnPastBorders(REACH, Tolerance.DEFAULT)
        val at = { u: Double, v: Double -> Vertex(surface.point(Vec2(u, v))) }
        val corners = listOf(at(HALF, 0.0), at(HALF, 1.0), at(1.0, 1.0), at(1.0, 0.0))
        val across = { x: Double -> BSplineCurve(3, CUBIC, row(x)) }
        val seam = Edge(across(WIDTH / 2), 0.0, 1.0, corners[0], corners[1])
        val far = Edge(across(WIDTH), 0.0, 1.0, corners[3], corners[2])
        val edges = listOf(seam, line(corners[1], corners[2]), far, line(corners[3], corners[0]))
        val face = Face(surface, true, listOf(Loop(edges.map { Coedge(it, it !== far) })), FaceName("carried"))
        val moved = Face(surface, true, emptyList(), FaceName("moved"))
        val carrying = assertNotNull(CarriedFace.of(face, listOf(seam to moved), Tolerance.DEFAULT, emptyMap()), "the face is carried")
        val offset = OffsetMove({ if (it === moved) MOVE else 0.0 }, Tolerance.DEFAULT)
        val carried = assertNotNull(carrying.carried(offset), "carried along the seam")
        val speed = surface.derivatives(Vec2(HALF, 0.0)).second.length
        (1..COUNT).map { k -> Vec2(HALF, -MOVE * k / COUNT / speed) }.forEach { uv ->
            // How far the carried point lies off the moved half's offset, measured from its foot on the surface.
            val went = carried.point(uv)
            val foot = surface.point(surface.parameters(went))
            val off = went.distanceTo(foot + moved.normalAt(foot) * MOVE)
            assertTrue(off <= MISS, "the seam's run-on at ${surface.point(uv)} went to $went, $off off the moved half's offset")
        }
    }

    @Test
    fun aCurveAlongAJoinOfAFacesPiecesCrossesNone() {
        // A curve lying along the join of the bent face's pieces, x = 1, as a file's edge is written on it.
        val along = Line(Vec3(1.0, DEPTH - HALF, 0.0), Vec3.Y)
        assertEquals(emptyList(), bent().breaksCrossed(along, 0.0, 1.0, COUNT), "a curve along the join crosses it nowhere")
    }

    @Test
    fun aCornerARoundingPastAJoinIsMadeFinerOnTheSideItsPointsAreAsked() {
        // The corner at the side's end is written a rounding past the join of its pieces, in the piece run on past the
        // face, where nothing else is asked: missed there, the piece before it, where the points next to it lie, is
        // made finer too.
        val knotsU = listOf(-1.0, -1.0, -1.0, -1.0, 0.0, 0.0, 0.0, WIDTH, WIDTH, WIDTH, WIDTH)
        val xs = listOf(-1.0, -2.0 / 3, -1.0 / 3, 0.0, WIDTH / 3, 2 * WIDTH / 3, WIDTH)
        val patch = BSplineSurface(3, 3, knotsU, CUBIC, xs.map { x -> (0..3).map { j -> Vec3(x, DEPTH * j / 3, 0.0) } })
        val corner = PAST
        val asked = (0..COUNT).map { -1.0 + it.toDouble() / COUNT }.dropLast(1) + corner
        assertEquals(
            listOf(-1.0 to 0.0, 0.0 to WIDTH),
            patch.piecesNear(Side.END_V, asked, corner),
            "the corner's piece and its neighbour's",
        )
        assertEquals(
            listOf(-1.0 to 0.0),
            patch.piecesNear(Side.END_V, asked, asked[COUNT / 2]),
            "a point inside a piece, its neighbours in it",
        )
    }

    @Test
    fun twoEdgesEndingLooselyAboutACornerAskItOneMove() {
        // A flat face whose side y = 1 is two edges, beside a cylinder about x whose top runs along the side. A file
        // ends the two loosely about their corner at x = 1, a hair either side of it across the side: the cylinder's
        // normal leans either way there, and were each end asked its own move the side would be asked two at one place
        // (the Voron toolhead's face 417 by face 439).
        val corner = Vertex(Vec3(1.0, DEPTH, 0.0))
        val ends = listOf(Vertex(Vec3(0.0, DEPTH, 0.0)), Vertex(Vec3(WIDTH, DEPTH, 0.0)))
        val far = listOf(Vertex(Vec3(WIDTH, 0.0, 0.0)), Vertex(Vec3(0.0, 0.0, 0.0)))
        val before = loose(ends.first(), corner, ends.first().position, Vec3(1.0, DEPTH + LOOSE, 0.0))
        val after = loose(corner, ends.last(), Vec3(1.0, DEPTH - LOOSE, 0.0), ends.last().position)
        val rest = listOf(line(ends.last(), far.first()), line(far.first(), far.last()), line(far.last(), ends.first()))
        val loop = Loop((listOf(before, after) + rest).map { Coedge(it, true) })
        val face = Face(flat(Vec2(WIDTH, DEPTH)), true, listOf(loop), FaceName("carried"))
        val moved = Face(Cylinder(Frame(Vec3(0.0, DEPTH, -RADIUS), Vec3.Y, Vec3.Z), RADIUS), true, emptyList(), FaceName("moved"))
        val looseness = mapOf(before to LOOSE, after to LOOSE)
        val along = listOf(before to moved, after to moved)
        val carrying = assertNotNull(CarriedFace.of(face, along, Tolerance.DEFAULT, looseness), "the face is carried")
        val offset = OffsetMove({ if (it === moved) MOVE else 0.0 }, Tolerance.DEFAULT)
        val carried = assertNotNull(carrying.carried(offset), "carried along both edges, their corner once")
        val went = carried.point(face.surface.parameters(corner.position)) - corner.position
        val asked = moved.normalAt(corner.position) * MOVE
        assertTrue(went.distanceTo(asked) <= MISS, "the corner went $went, asked $asked")
    }

    @Test
    fun aSideFittedLooselyStillTakesItsCornersAlong() {
        // The face's side y = 1 along the cylinder again, its two edges ending far apart about their corner at x = 1,
        // as a file's edges end off their vertex: the cylinder's normal leans apart over that, and a move this far asks
        // more than the side can follow as near as a tight edge's points. Fitted as loosely as the edges lie, its
        // corners still go as asked, as near as a tight edge's, for the faces round them meet there (the Voron
        // toolhead's face 417 by face 439, its corner with face 418 a third of a micron off at 0.2 mm).
        val corner = Vertex(Vec3(1.0, DEPTH, 0.0))
        val ends = listOf(Vertex(Vec3(0.0, DEPTH, 0.0)), Vertex(Vec3(WIDTH, DEPTH, 0.0)))
        val far = listOf(Vertex(Vec3(WIDTH, 0.0, 0.0)), Vertex(Vec3(0.0, 0.0, 0.0)))
        val before = loose(ends.first(), corner, ends.first().position, Vec3(1.0, DEPTH + ASTRAY, 0.0))
        val after = loose(corner, ends.last(), Vec3(1.0, DEPTH - ASTRAY, 0.0), ends.last().position)
        val rest = listOf(line(ends.last(), far.first()), line(far.first(), far.last()), line(far.last(), ends.first()))
        val loop = Loop((listOf(before, after) + rest).map { Coedge(it, true) })
        val face = Face(flat(Vec2(WIDTH, DEPTH)), true, listOf(loop), FaceName("carried"))
        val moved = Face(Cylinder(Frame(Vec3(0.0, DEPTH, -RADIUS), Vec3.Y, Vec3.Z), RADIUS), true, emptyList(), FaceName("moved"))
        val along = listOf(before to moved, after to moved)
        val carrying =
            assertNotNull(CarriedFace.of(face, along, Tolerance.DEFAULT, mapOf(before to ASTRAY, after to ASTRAY)), "the face is carried")
        val offset = OffsetMove({ if (it === moved) BIG_MOVE else 0.0 }, Tolerance.DEFAULT)
        val carried = assertNotNull(carrying.carried(offset), "carried along both edges, loosely")
        (ends + corner).map { it.position }.forEach { p ->
            val went = carried.point(face.surface.parameters(p)) - p
            val asked = moved.normalAt(p) * BIG_MOVE
            assertTrue(went.distanceTo(asked) <= Tolerance.DEFAULT.linear, "the corner at $p went $went, asked $asked")
        }
    }

    @Test
    fun aCutNearAKnotLiesThroughTheEdgesEndsNotOnTheKnot() {
        // A patch with a knot of v at its middle; a face's side lies a little past it, within how near a line an edge
        // is read on it, its edges loose about the line and their ends on it, as the toolhead's faces 340 to 345 lie. The
        // cut goes through the ends, where the face's corners are, not along the knot nor the edges' average.
        val rows = (0..3).map { i -> listOf(0.0, 1.0 / 6, HALF, 5.0 / 6, 1.0).map { v -> Vec3(WIDTH * i / 3, 2 * DEPTH * v, 0.0) } }
        val patch = BSplineSurface(3, 3, CUBIC, listOf(0.0, 0.0, 0.0, 0.0, HALF, 1.0, 1.0, 1.0, 1.0), rows)
        val line = HALF + PAST_KNOT
        val edge = (0..COUNT).map { Vec2(it.toDouble() / COUNT, line + if (it in 1 until COUNT) HAIR else 0.0) }
        val below = listOf(Vec2(HALF, 0.0), Vec2(0.0, HALF / 2), Vec2(1.0, HALF / 2))
        val ends = listOf(edge.first(), edge.last())
        val (part, side) = assertNotNull(patch.cutAt(edge, below, ON_SIDE, ends))
        assertEquals(Side.END_V, side, "the side the face keeps")
        assertEquals(line, part.spanV.endInclusive, ROUNDING_OF_CUT, "the part ends at the side's ends")
    }

    /** A straight edge from corner [from] to corner [to], its line from [start] to [end], a hair off them as a file's loose edge is. */
    private fun loose(from: Vertex, to: Vertex, start: Vec3, end: Vec3): Edge {
        val chord = end - start
        return Edge(Line(start, chord.normalized()), 0.0, chord.length, from, to)
    }

    /** A bicubic patch lying flat at z = 0, over x from 0 to [size].x and y from 0 to [size].y, its parameters 0 to 1. */
    private fun flat(size: Vec2): BSplineSurface = BSplineSurface(
        3,
        3,
        CUBIC,
        CUBIC,
        (0..3).map { i -> (0..3).map { j -> Vec3(size.x * i / 3, size.y * j / 3, 0.0) } },
    )

    /** A square tube closed along u, its seam where u is 0 and 1: four flat sides, the net ending on its first row. */
    private fun tube(): BSplineSurface {
        val round = listOf(Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(-1.0, 0.0, 0.0), Vec3(0.0, -1.0, 0.0), Vec3(1.0, 0.0, 0.0))
        val knotsU = listOf(0.0, 0.0, 0.25, 0.5, 0.75, 1.0, 1.0)
        return BSplineSurface(1, 1, knotsU, listOf(0.0, 0.0, 1.0, 1.0), round.map { listOf(it, it + Vec3.Z) })
    }

    private fun line(from: Vertex, to: Vertex): Edge {
        val chord = to.position - from.position
        return Edge(Line(from.position, chord.normalized()), 0.0, chord.length, from, to)
    }

    /** A face flat over x from 0 to 1 that bends up past it, about y = 1, its two pieces meeting at x = 1 at a full knot. */
    private fun bent(): BSplineSurface {
        val xs = listOf(0.0, 1.0 / 3, 2.0 / 3, 1.0, 4.0 / 3, 5.0 / 3, WIDTH)
        val zs = listOf(0.0, 0.0, 0.0, 0.0, 0.0, BEND / 3, BEND)
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, WIDTH, WIDTH, WIDTH, WIDTH)
        val across = listOf(0.0, 0.0, 1.0, 1.0)
        return BSplineSurface(3, 1, knots, across, xs.zip(zs).map { (x, z) -> listOf(Vec3(x, DEPTH - HALF, z), Vec3(x, DEPTH + HALF, z)) })
    }

    private companion object {
        val CUBIC = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        const val WIDTH = 2.0
        const val DEPTH = 1.0
        const val HALF = 0.5
        const val COUNT = 8
        const val ALONG = 4

        /** How far off a knot a file's corner written at it lies in its parameters: a rounding. */
        const val ROUNDING = 4.3e-19

        /** How far past a knot, in its parameters, a file's corner lies a rounding off it: the toolhead's side by face 439. */
        const val PAST = 6.6e-11

        /** How far above its face a file's loose edge's middle lies: well past the fit's own resolution. */
        const val LIFTED = 3e-5

        /** How high the bent face rises over its bent piece. */
        const val BEND = 0.3

        /** How far off the cut the edges along it lie, in its parameters: well within how near a line an edge is read on it. */
        const val HAIR = 1e-5

        /** How near a line of a surface's parameters, as a share of their span, an edge along it lies (as a move reads it). */
        const val ON_SIDE = 1e-3
        const val MOVE = 0.05

        /** How far a surface is run on past its borders, as a move runs on the walls beside a moved face. */
        const val REACH = 1.0

        /** How far up a bent face's first leg along v leans for each unit along x. */
        const val TWIST = 0.3

        /** How far a carried corner may go from where it was asked to: the fit's own resolution. */
        const val MISS = 1e-6

        /** How far apart across a side a file's two loose edges end about their corner. */
        const val LOOSE = 1e-6
        const val RADIUS = 1.0

        /** How far across the side a file's two loose edges end either side of their corner. */
        const val ASTRAY = 1e-5

        /** A move far enough for the cylinder's normal leaning apart over [ASTRAY] to ask more than a tight fit takes. */
        const val BIG_MOVE = 0.2

        /** How far past a knot of v, in its parameters, a face's side lies: within [ON_SIDE] of it. */
        const val PAST_KNOT = 4e-4

        /** How near the cut lies to where it is asked: a rounding of its parameters. */
        const val ROUNDING_OF_CUT = 1e-12
    }
}
