package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val LENGTH = 20.0
private const val WIDTH = 10.0
private const val HEIGHT = 8.0
private const val RADIUS = 5.0
private val CUBIC = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
private val ARC = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
private const val SLIVER_LENGTH = 4.0

private fun face(name: String, surface: Surface, vararg coedges: Coedge) =
    Face(surface, true, listOf(Loop(coedges.toList())), FaceName(name))

private fun line(from: Vertex, to: Vertex) =
    (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }

private fun on(edge: Edge) = Coedge(edge, true)

private fun back(edge: Edge) = Coedge(edge, false)

/** What lies along the edge where the front of a block meets its top: its pieces as each face runs them, and [faces] set into it. */
private class Brow(val ofFront: List<Coedge>, val ofTop: List<Coedge>, val faces: List<Face> = emptyList())

/** One edge from [from] to [to]. */
private fun plainBrow(from: Vertex, to: Vertex) = line(from, to).let { Brow(listOf(back(it)), listOf(on(it))) }

/** The lines from [from] to [to] with a piece [long] between them, a third of the way along. */
private fun inThree(from: Vertex, to: Vertex, long: Double): List<Edge> {
    val along = (to.position - from.position).normalized()
    val near = Vertex(from.position + (to.position - from.position) / 3.0)
    val far = Vertex(near.position + along * long)
    return listOf(line(from, near), line(near, far), line(far, to))
}

/** An edge in three pieces, the middle one [long]: a corner a file leaves in an edge, shorter than its own accuracy. */
private fun browWithAShortEdge(long: Double) = { from: Vertex, to: Vertex ->
    inThree(from, to, long).let { pieces -> Brow(pieces.reversed().map(::back), pieces.map(::on)) }
}

/**
 * An edge with a face set into the top beside it, [SLIVER_LENGTH] long and [wide] at its middle, between a piece of the
 * edge and an arc from one end of the piece to the other: a face a file leaves, thinner than its own accuracy.
 */
private fun browWithASliver(wide: Double) = { from: Vertex, to: Vertex ->
    val pieces = inThree(from, to, SLIVER_LENGTH)
    val (near, far) = pieces[1].startVertex to pieces[1].endVertex
    val radius = (SLIVER_LENGTH * SLIVER_LENGTH / 4 + wide * wide) / (2 * wide)
    val centre = (near.position + far.position) / 2.0 + Vec3.Y * (wide - radius)
    val swept = asin(SLIVER_LENGTH / 2 / radius)
    val arc = Edge(Circle(Frame(centre, Vec3.X, Vec3.Y), radius), PI / 2 - swept, PI / 2 + swept, far, near)
    val sliver = face("sliver", Plane(Frame(from.position, Vec3.X, Vec3.Y)), on(pieces[1]), on(arc))
    Brow(pieces.reversed().map(::back), listOf(on(pieces[0]), back(arc), on(pieces[2])), listOf(sliver))
}

/** A block 20 by 10 by 8 with its back top edge rounded by a B-spline face named fillet, 5 in radius, that lies on its edges. */
internal fun filletedBlock(): Body = roundedBlock(0.0)

/**
 * A block with one edge along x rounded, as a file brings a fillet: a rational B-spline face, cubic along the edge and
 * a quarter circle across it, between two B-spline curves where it runs into the flat faces and two circular arcs at
 * its ends. The fillet's surface lies [gap] outside those four edges, as a file's faces lie off its edges, and stops
 * [short] of the arcs at its ends, as a file's surfaces stop short of the edges drawn on them. The edge where its front
 * meets its top is as [brow] makes it.
 */
private fun roundedBlock(gap: Double, brow: (Vertex, Vertex) -> Brow = ::plainBrow, short: Double = 0.0): Body {
    val at = { x: Double, y: Double, z: Double -> Vertex(Vec3(x, y, z)) }
    val low = listOf(at(0.0, 0.0, 0.0), at(LENGTH, 0.0, 0.0), at(LENGTH, WIDTH, 0.0), at(0.0, WIDTH, 0.0))
    val front = listOf(at(0.0, 0.0, HEIGHT), at(LENGTH, 0.0, HEIGHT))
    val top = listOf(at(0.0, WIDTH - RADIUS, HEIGHT), at(LENGTH, WIDTH - RADIUS, HEIGHT))
    val side = listOf(at(0.0, WIDTH, HEIGHT - RADIUS), at(LENGTH, WIDTH, HEIGHT - RADIUS))
    val fitted = { from: Vertex, to: Vertex ->
        BSplineCurve(3, CUBIC, (0..3).map { from.position + (to.position - from.position) * (it / 3.0) })
            .let { Edge(it, it.from, it.to, from, to) }
    }
    val arc = { x: Double, from: Vertex, to: Vertex ->
        Edge(Circle(Frame(Vec3(x, WIDTH - RADIUS, HEIGHT - RADIUS), Vec3.Z, Vec3.Y), RADIUS), 0.0, PI / 2, from, to)
    }
    val (south, east, north, west) = listOf(line(low[0], low[1]), line(low[1], low[2]), line(low[3], low[2]), line(low[0], low[3]))
    val posts = listOf(line(low[0], front[0]), line(low[1], front[1]), line(low[2], side[1]), line(low[3], side[0]))
    val along = brow(front[0], front[1])
    val (leftTop, rightTop) = line(front[0], top[0]) to line(front[1], top[1])
    val (alongTop, alongSide) = fitted(top[0], top[1]) to fitted(side[0], side[1])
    val (leftArc, rightArc) = arc(0.0, top[0], side[0]) to arc(LENGTH, top[1], side[1])
    val net = (0..3).map { i ->
        val x = short + (LENGTH - 2 * short) * i / 3.0
        listOf(Vec3(x, WIDTH - RADIUS, HEIGHT + gap), Vec3(x, WIDTH + gap, HEIGHT + gap), Vec3(x, WIDTH + gap, HEIGHT - RADIUS))
    }
    val fillet = BSplineSurface(3, 2, CUBIC, ARC, net, net.map { listOf(1.0, sqrt(0.5), 1.0) })
    val frontLoop = listOf(on(south), on(posts[1])) + along.ofFront + back(posts[0])
    val topLoop = along.ofTop + listOf(on(rightTop), back(alongTop), back(leftTop))
    return Body(
        listOf(
            face("fillet", fillet, on(alongTop), on(rightArc), back(alongSide), back(leftArc)),
            face("bottom", Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.X)), on(west), on(north), back(east), back(south)),
            face("front", Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), *frontLoop.toTypedArray()),
            face(
                "right",
                Plane(Frame(low[1].position, Vec3.Y, Vec3.Z)),
                on(east),
                on(posts[2]),
                back(rightArc),
                back(rightTop),
                back(posts[1]),
            ),
            face("back", Plane(Frame(low[3].position, Vec3.Z, Vec3.X)), back(north), on(posts[3]), on(alongSide), back(posts[2])),
            face("left", Plane(Frame(Vec3.ZERO, Vec3.Z, Vec3.Y)), back(west), on(posts[0]), on(leftTop), on(leftArc), back(posts[3])),
            face("top", Plane(Frame(front[0].position, Vec3.X, Vec3.Y)), *topLoop.toTypedArray()),
        ) + along.faces,
    )
}

/**
 * Solids as a file brings them, their edges on their faces only as nearly as the system that wrote them put them. They
 * are cut at their own accuracy: at the model's, the curve a face is cut along stops short of the edge it should end
 * on, the face is not parted, and the answer came out whole or empty with nothing said.
 */
class LooseSolidBooleanTest {
    /** A box over all of [body] up to [SHARE] of its way along [axis], a millimetre clear of it elsewhere. */
    private fun halfOver(body: Body, axis: Vec3, share: Double = SHARE): Body {
        val size = body.bounds.max - body.bounds.min
        val reach = size + Vec3(CLEAR, CLEAR, CLEAR) * 2.0 - axis * ((size dot axis) * (1 - share) + CLEAR)
        return box(reach.x, reach.y, reach.z, body.bounds.min - Vec3(CLEAR, CLEAR, CLEAR), "half")
    }

    /** The volume of [body], sound at the resolution it was [worked] at. */
    private fun sound(body: Body, worked: Tolerance, what: String): Double {
        assertEquals(emptyList(), BodyCheck.findings(body, worked), "the check of $what")
        return MassProperties.of(body).volume
    }

    private fun assertCutInTwo(body: Body, axis: Vec3, inside: Int, outside: Int, what: String) {
        val tool = halfOver(body, axis)
        val worked = Tolerance.DEFAULT.over(body, tool)
        val (shared, rest) = Booleans.intersect(body, tool).orThrow() to Booleans.subtract(body, tool).orThrow()
        assertEquals(inside to outside, shared.faces.size to rest.faces.size, "the faces of $what, inside and outside")
        assertNear(
            body.properties.volume,
            sound(shared, worked, "$what inside") + sound(rest, worked, "$what outside"),
            1e-7,
            "the parts of $what",
        )
    }

    @Test
    fun aSolidIsAsLooseAsItsEdgesLieOffItsFaces() {
        assertTrue(roundedBlock(0.0).fit < Tolerance.DEFAULT.linear, "a fillet on its edges")
        assertNear(FILE_GAP, roundedBlock(FILE_GAP).fit, 1e-12, "a fillet off its edges")
        assertEquals(Tolerance.DEFAULT, Tolerance.DEFAULT.over(roundedBlock(0.0)), "an exact solid is worked on as asked")
        assertTrue(Tolerance.DEFAULT.over(roundedBlock(FILE_GAP)).linear >= FILE_GAP, "a loose solid at its own accuracy")
        assertEquals(Tolerance.DEFAULT, Tolerance.DEFAULT.over(roundedBlock(2 * LOOSEST_FIT)), "a solid too loose to be right")
    }

    /**
     * A file's fitted curve passes through the points it was fitted to, where its pieces meet, and lies furthest from
     * the face between them. Gauged at its quarters alone, one of four pieces read as lying on its face: the solid was
     * worked on as exact, and no cut across the face stopped at that edge.
     */
    @Test
    fun aFittedEdgeIsGaugedBetweenThePointsItWasFittedThrough() {
        val corners = listOf(
            Vec3.ZERO,
            Vec3(FITTED_PIECES.toDouble(), 0.0, 0.0),
            Vec3(FITTED_PIECES.toDouble(), 1.0, 0.0),
            Vec3(0.0, 1.0, 0.0),
        )
            .map(::Vertex)
        // Each piece is a cubic on its own: its ends on the face, the two points between them lifted off it.
        val points = (0..3 * FITTED_PIECES).map { i -> Vec3(i / 3.0, 0.0, if (i % 3 == 0) 0.0 else FILE_GAP) }
        val knots =
            List(4) { 0.0 } + (1 until FITTED_PIECES).flatMap { piece -> List(3) { piece.toDouble() } } +
                List(4) { FITTED_PIECES.toDouble() }
        val fitted = BSplineCurve(3, knots, points).let { Edge(it, it.from, it.to, corners[0], corners[1]) }
        val sides = listOf(line(corners[1], corners[2]), line(corners[2], corners[3]), line(corners[3], corners[0]))
        val flat = face("flat", Plane(Frame.WORLD), on(fitted), *sides.map(::on).toTypedArray())
        assertEquals(sides.associateWith { 0.0 }, flat.strays - fitted, "the straight edges lie on the face")
        assertNear(FILE_GAP * 3 / 4, flat.strays.getValue(fitted), 1e-12, "how far the fitted edge strays between its points")
    }

    /**
     * A fitted curve of higher degree wanders off its face and back between the points it was fitted to, and can cross it
     * at a piece's middle: a screw head's edge of degree 10 was gauged 0.14 µm off its sphere there and lay 2.1 µm off
     * between, and a cut through the head left a corner further off its new edge than the solid was worked to. Here each
     * piece rises and falls back through the face at its middle, and lies off it by up to `g √3 / 6` either side.
     */
    @Test
    fun aFittedEdgeThatCrossesItsFaceAtEachMiddleIsGaugedOff() {
        val corners = listOf(
            Vec3.ZERO,
            Vec3(FITTED_PIECES.toDouble(), 0.0, 0.0),
            Vec3(FITTED_PIECES.toDouble(), 1.0, 0.0),
            Vec3(0.0, 1.0, 0.0),
        )
            .map(::Vertex)
        val lift = mapOf(1 to FILE_GAP, 2 to -FILE_GAP)
        val points = (0..3 * FITTED_PIECES).map { i -> Vec3(i / 3.0, 0.0, lift[i % 3] ?: 0.0) }
        val knots =
            List(4) { 0.0 } + (1 until FITTED_PIECES).flatMap { piece -> List(3) { piece.toDouble() } } +
                List(4) { FITTED_PIECES.toDouble() }
        val fitted = BSplineCurve(3, knots, points).let { Edge(it, it.from, it.to, corners[0], corners[1]) }
        val sides = listOf(line(corners[1], corners[2]), line(corners[2], corners[3]), line(corners[3], corners[0]))
        val flat = face("flat", Plane(Frame.WORLD), on(fitted), *sides.map(::on).toTypedArray())
        val stray = flat.strays.getValue(fitted)
        assertTrue(stray >= FILE_GAP / 4 && stray <= FILE_GAP * sqrt(3.0) / 6 + 1e-12, "the fitted edge is gauged $stray off its face")
    }

    @Test
    fun aLooseSolidCutAcrossItsFilletIsTwoSoundSolids() = roundedBlock(FILE_GAP).let { assertCutInTwo(it, Vec3.X, 7, 7, "a cut across") }

    @Test
    fun aLooseSolidCutAlongItsFilletIsTwoSoundSolids() = roundedBlock(FILE_GAP).let {
        assertCutInTwo(it, Vec3.Y, 7, 6, "a cut along, from the side")
        assertCutInTwo(it, Vec3.Z, 7, 6, "a cut along, from above")
    }

    /**
     * A cut that meets the fillet at a shallow angle passes the crossings on its loose arcs further off than the arcs
     * lie off the fillet: here three times as far, more than the solid is worked at. The corner the cut makes there
     * stood on the arc, the whole of that from the end of the cut's edge, and each part came out with a vertex off its
     * curve (a public motor encoder cut along z, 0.14 microns off). It stands amid the ends of the edges that meet at
     * it, half as far from each, and both parts are sound at the accuracy the solid was cut at.
     */
    @Test
    fun aShallowCutOfALooseSolidSetsItsCornersAmidTheEdgesThatMeetThere() {
        val body = roundedBlock(FILE_GAP)
        val tool = halfOver(body, Vec3.Z, SHALLOW_SHARE)
        val worked = Tolerance.DEFAULT.over(body, tool)
        val (shared, rest) = Booleans.intersect(body, tool).orThrow() to Booleans.subtract(body, tool).orThrow()
        assertNear(
            body.properties.volume,
            sound(shared, worked, "a shallow cut, inside") + sound(rest, worked, "a shallow cut, outside"),
            1e-7,
            "the parts of a shallow cut",
        )
        listOf(shared, rest).forEach { assertTrue(it.fit <= worked.linear, "a part's edges end ${it.fit} from its corners") }
    }

    @Test
    fun theLoosestAFileMayBeIsCutToo() = roundedBlock(LOOSEST_FIT / 2).let { assertCutInTwo(it, Vec3.X, 7, 7, "a cut across the loosest") }

    /**
     * An edge a file draws past the border of its face's surface lies on the surface carried on: the solid is not loose
     * for it, and the curve a cut makes across the face is followed past the border to the edge. The face's box was its
     * surface's alone, the edge's corners outside it were not taken for places the curve stops at, and no cut along the
     * fillet came out.
     */
    @Test
    fun aSolidWhoseSurfaceStopsShortOfItsEdgesIsCutAlongIt() = listOf(FILE_GAP, BARELY_SHORT).forEach { short ->
        val body = roundedBlock(0.0, short = short)
        assertTrue(body.fit < Tolerance.DEFAULT.linear, "a fillet that stops $short short of its arcs lies on them")
        assertCutInTwo(body, Vec3.Y, 7, 6, "a fillet $short short, cut along from the side")
        assertCutInTwo(body, Vec3.Z, 7, 6, "a fillet $short short, cut along from above")
    }

    /**
     * A solid cut at the accuracy of its file keeps what it has of its own that is finer: an edge shorter than that
     * accuracy was taken for a point and a face thinner than it for an edge, and no cut of the solid came out, whichever
     * way it was cut.
     */
    @Test
    fun aLooseSolidKeepsAnEdgeShorterThanItsAccuracy() = roundedBlock(LOOSE_GAP, browWithAShortEdge(FINE)).let {
        assertTrue(FINE < Tolerance.DEFAULT.over(it).linear, "the edge is shorter than the solid is worked at")
        assertCutInTwo(it, Vec3.X, 7, 7, "a short edge, cut across beside it")
        assertCutInTwo(it, Vec3.Y, 7, 6, "a short edge, cut along")
    }

    @Test
    fun aLooseSolidKeepsAFaceThinnerThanItsAccuracy() = roundedBlock(LOOSE_GAP, browWithASliver(FINE)).let {
        assertTrue(FINE < Tolerance.DEFAULT.over(it).linear, "the face is thinner than the solid is worked at")
        assertCutInTwo(it, Vec3.X, 7, 7, "a thin face, cut across beside it")
        // Cut along beside it, the sliver is left uncut and stays a face of its own beside the top on one plane, under
        // its own name, as a Boolean leaves every face it does not cut (report 410).
        assertCutInTwo(it, Vec3.Y, 8, 6, "a thin face, cut along")
        val shared = Booleans.intersect(it, halfOver(it, Vec3.Y)).orThrow()
        assertTrue(shared.faces.any { face -> face.name.value.endsWith("sliver") }, "the sliver: ${shared.faces.map { f -> f.name }}")
    }

    /**
     * Beyond the loosest a file may be, a solid is cut at the tolerance asked, and its fillet's edges are held as loosely
     * as they lie off it: where the flat faces' cuts reach the fillet's edges,
     * the fillet's cut carries them on, though it passes their ends that far off. Each part is made, and the two hold
     * what the block holds (report 405: a NIST part's round lies 27 microns off its wall). Before, the fillet was left
     * uncut and the cut refused.
     */
    @Test
    fun aSolidTooLooseToBeRightIsCutHoldingItsFilletAsLooselyAsItLies() {
        val body = roundedBlock(2 * LOOSEST_FIT)
        val tool = halfOver(body, Vec3.X)
        val (shared, rest) = listOf(Booleans.intersect(body, tool), Booleans.subtract(body, tool))
            .map { assertIs<Outcome.Done<Body>>(it, "the cut: $it").value.properties.volume }
        assertNear(body.properties.volume, shared + rest, body.properties.volume * 1e-9, "the parts of the block")
        assertTrue(shared > 0.0 && rest > 0.0, "both parts hold something: $shared, $rest")
    }

    private companion object {
        /** How far a file's faces lie off its edges, of the order files are written with. */
        const val FILE_GAP = 5e-5
        const val FITTED_PIECES = 4

        /** A length a little over the tolerance asked: a surface this short of its edges is nearer them than no cut reaches. */
        const val BARELY_SHORT = 1e-6

        /** A gap of the largest order a file's faces lie off its edges, and a length finer than a solid with it is worked at. */
        const val LOOSE_GAP = 5e-4
        const val FINE = 4e-4
        const val SHARE = 0.637

        /** How far up the block a cut meets its fillet at a sixth of a right angle. */
        const val SHALLOW_SHARE = 0.97
        const val CLEAR = 1.0
    }
}
