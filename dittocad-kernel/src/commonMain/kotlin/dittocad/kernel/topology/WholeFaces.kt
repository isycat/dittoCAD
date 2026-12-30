package dittocad.kernel.topology

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.partedAlongV
import dittocad.kernel.geometry.sideAlongU
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Whether this face is the whole of its surface: one with no loops, on a surface closed every way round, as a ball's
 * sphere or a ring's torus is. Its seams are its surface's parameters' alone: it has no edge, and is one face.
 */
val Face.isWhole: Boolean get() = loops.isEmpty() && closesWhole(surface)

/** Whether a face of all of [surface], bounded by nothing, is a face: the surface closes every way round. */
fun closesWhole(surface: Surface): Boolean = when (surface) {
    is Sphere -> true
    is Torus -> surface.major > surface.minor
    is BSplineSurface -> closedBothWays(surface)
    else -> false
}

/**
 * The tiles of a whole face ([isWhole]): pieces of it, each bounded within one span of its own surface's parameters and
 * holding no point its parameters do not reach, which together cover it, joined along whole circles of it the face
 * itself never has. What is worked out of a face's boundary (its mesh, its measures, where another solid cuts it) is
 * worked out of these. A face with loops is its own one tile.
 *
 * A sphere's tiles are a band round its equator and a cap over each pole, each cap on the sphere framed with its poles
 * off it. A torus's are its top and its bottom, parted along the circles round its axis where it is widest and
 * narrowest, each on the torus with its tube's seam off it. A B-spline surface closed both ways round is held as two
 * bands, parted along v. Each tile answers to the face's names.
 */
internal fun tilesOf(face: Face): List<Face> {
    if (!face.isWhole) return if (face.tiled) tubeTilesOf(face) else listOf(face)
    val forward = face.forward
    val ring = { curve: BSplineCurve -> Vertex(curve.point(curve.from)).let { Edge(curve, curve.from, curve.to, it, it) } }
    val circle = { round: Circle -> Vertex(round.point(0.0)).let { at -> Edge(round, 0.0, TWO_PI, at, at) } }
    val loop = { edge: Edge, along: Boolean -> Loop(listOf(Coedge(edge, along))) }
    val tile = { surface: Surface, loops: List<Loop> -> Face(surface, forward, loops, face.name, face.origins).also { it.isTile = true } }
    return when (val surface = face.surface) {
        is Sphere -> {
            val frame = surface.frame
            val (south, north) = listOf(-1.0, 1.0).map { side ->
                circle(Circle(frame.copy(origin = frame.origin + frame.z * (side * surface.radius * sin(CAP))), surface.radius * cos(CAP)))
            }
            // Seen from outside, a circle run the way u rises has the pole it runs round on its left. Each cap's sphere has
            // the cap's middle half a turn from its seam, on its equator, and so its poles a right angle off the cap.
            val capped = { middle: Vec3 -> Sphere(Frame.fromZ(frame.origin, middle.anyPerpendicular(), -middle), surface.radius) }
            listOf(
                tile(surface, listOf(loop(north, !forward), loop(south, forward))),
                tile(capped(frame.z), listOf(loop(north, forward))),
                tile(capped(-frame.z), listOf(loop(south, !forward))),
            )
        }
        is Torus -> {
            val (outer, inner) = listOf(surface.minor, -surface.minor).map { circle(Circle(surface.frame, surface.major + it)) }
            // Seen from outside, the outer circle run the way u rises has the top on its left, and the inner one the bottom.
            // The top runs round the tube from its widest to its narrowest, the bottom on from there: each has the seam of
            // its torus a quarter turn past its middle, off it.
            listOf(
                tile(surface.copy(seam = -PI / 2), listOf(loop(outer, forward), loop(inner, !forward))),
                tile(surface.copy(seam = PI / 2), listOf(loop(inner, forward), loop(outer, !forward))),
            )
        }
        is BSplineSurface -> {
            val span = surface.spanV
            val middle = (span.start + span.endInclusive) / 2
            val at =
                surface.knotsV.distinct().filter { it > span.start && it < span.endInclusive }.minByOrNull { abs(it - middle) } ?: middle
            val (first, second) = surface.partedAlongV(at)
            val (seam, between) = ring(first.sideAlongU(atStart = true)) to ring(first.sideAlongU(atStart = false))
            // Round each band with it on the left seen from outside: along u where v is least, back where it is most.
            val band = { low: Edge, high: Edge -> listOf(loop(low, forward), loop(high, !forward)) }
            listOf(tile(first, band(seam, between)), tile(second, band(between, seam)))
        }
        else -> error("a face with no loops on a surface that does not close every way round")
    }
}

/** Whether every row and every column of [surface]'s net ends where it starts: it closes both ways round. */
private fun closedBothWays(surface: BSplineSurface): Boolean {
    val closes = { points: List<Vec3> -> points.first().distanceTo(points.last()) <= Tolerance.DEFAULT.linear }
    return surface.net.all(closes) && surface.net.first().indices.all { j -> closes(surface.net.map { it[j] }) }
}

/** The latitude a whole sphere's caps end at: half a right angle. */
private const val CAP = PI / 4

/** Work done chaining coedges into closed loops: counted, never timed. */
internal object WholeFacesWork {
    @Volatile
    var chainSteps = 0L
        internal set
}

/**
 * The pieces a Boolean cuts [body]'s faces in ([cutTilesOf]), a face round a torus's tube parted along its edges as
 * well as across it, and each other face that shares one of those edges given the same pieces of it.
 */
internal fun cutTilesIn(body: Body): Body {
    if (body.faces.none { it.tiled || it.surface is Sphere }) return body
    val tubes = body.faces.filter { !it.isWhole && it.tiled }
    if (tubes.isEmpty()) {
        return body.faces.flatMap(::cutTilesOf).let { pieces ->
            if (pieces.size == body.faces.size) body else Body(pieces)
        }
    }
    val tubeSet = tubes.toCollection(LinkedHashSet())
    // Every edge of a face round a tube parted where any such face's plane crosses it, once, for each face that has it.
    val cuts = LinkedHashMap<Edge, List<Double>>()
    tubes.forEach { face ->
        val offset = partingOf(face)
        face.edges.forEach { edge -> cuts[edge] = (cuts[edge].orEmpty() + crossingsOf(edge, offset)).sorted() }
    }
    val parted = cuts.mapValues { (edge, at) ->
        partedAt(
            edge,
            at.fold(emptyList()) { kept, t ->
                if (kept.isNotEmpty() &&
                    t - kept.last() <= SAME_CUT * (edge.end - edge.start)
                ) {
                    kept
                } else {
                    kept + t
                }
            },
        )
    }
    val pieces = { edge: Edge -> parted[edge] ?: listOf(edge) }
    return Body(
        body.faces.flatMap { face ->
            if (face in tubeSet) {
                tubeTilesOf(face, pieces)
            } else {
                cutTilesOf(face).map { tile -> partedTile(tile, parted, pieces) }
            }
        },
    )
}

private fun partedTile(tile: Face, parted: Map<Edge, List<Edge>>, pieces: (Edge) -> List<Edge>): Face =
    if (tile.edges.none(parted::containsKey)) {
        tile
    } else {
        tile.withLoops(
            tile.loops.map { loop ->
                Loop(
                    loop.coedges.flatMap { use ->
                        pieces(use.edge).let {
                            if (use.forward) it.map { Coedge(it, true) } else it.asReversed().map { Coedge(it, false) }
                        }
                    },
                )
            },
        )
    }

/** Two cuts of one edge nearer than this share of it apart are one. */
private const val SAME_CUT = 1e-9

/**
 * The pieces a Boolean cuts [face] in: a whole face's tiles ([tilesOf]); a face of a sphere that holds a pole of it, as
 * a dome does, less a cap round each pole it holds, and the caps, each framed with its poles off it; any other face
 * itself; a face round a torus's tube, its tiles. A curve another solid leaves across a sphere through one of its poles passes through the one point of it that
 * has no parameters, so no piece a Boolean cuts holds one. Each piece answers to the face's names, and the Boolean's
 * result joins again what of them it does not part ([poledClear]).
 */
internal fun cutTilesOf(face: Face): List<Face> {
    if (face.tiled) return face.tiles
    val sphere = face.surface as? Sphere ?: return listOf(face)
    val frame = sphere.frame
    val levels = face.edges.flatMap { edge -> samples(edge).map { sphere.parameters(it).y } }
    val caps = listOf(1.0, -1.0).mapNotNull { side ->
        val pole = side * PI / 2
        val held = (0 until POLE_SIDES).any { k ->
            face.locate(sphere.point(Vec2(TWO_PI * k / POLE_SIDES, pole - side * BESIDE_POLE)), Tolerance.DEFAULT) == Containment.INSIDE
        }
        val level = (pole + levels.maxOf { it * side } * side) / 2
        if (!held || abs(pole - level) < LEAST_CAP) return@mapNotNull null
        val round = Circle(frame.copy(origin = frame.origin + frame.z * (sphere.radius * sin(level))), sphere.radius * cos(level))
        val rim = Vertex(round.point(0.0)).let { at -> Edge(round, 0.0, TWO_PI, at, at) }
        // Seen from outside, a circle run the way u rises has the north pole on its left.
        Triple(
            frame.z * side,
            Loop(listOf(Coedge(rim, face.forward == (side > 0.0)))),
            Loop(listOf(Coedge(rim, face.forward != (side > 0.0)))),
        )
    }
    if (caps.isEmpty()) return listOf(face)
    val capped = { middle: Vec3 -> Sphere(Frame.fromZ(frame.origin, middle.anyPerpendicular(), -middle), sphere.radius) }
    return listOf(Face(sphere, face.forward, face.loops + caps.map { it.third }, face.name, face.origins)) +
        caps.map { (middle, cap, _) -> Face(capped(middle), face.forward, listOf(cap), face.name, face.origins) }
}

/**
 * [sphere] framed so its poles stand clear of every point of the [loops] that bound a face on it. Where [kept], as it
 * is where they stand a hundredth of a radian off every edge or more. Else with its pole axis one that a loop winds
 * round, whose poles stand farthest from them, or failing any a hundredth of a radian clear, the one of those and the
 * sphere's own axes that does. A face may hold a pole of its sphere, as a dome does; an edge through one would pass the
 * one point of it that has no parameters. The axis a loop winds round, the sum of the turns between its points seen
 * from the centre, has a pole within the loop, so the loop runs round it as a ring: a face bounded on a sphere by holes
 * alone holds both its poles otherwise, and no ring bounds it.
 */
fun poledClear(sphere: Sphere, loops: List<Loop>, kept: Boolean = true): Sphere {
    val centre = sphere.frame.origin
    val runs = loops.map { loop -> loop.coedges.flatMap { use -> samples(use).dropLast(1) }.map { (it - centre).normalized() } }
    val directions = runs.flatten()
    if (directions.isEmpty()) return sphere
    val clearance = { axis: Vec3 -> directions.minOf { 1.0 - abs(it dot axis) } }
    if (kept && clearance(sphere.frame.z) >= CLEAR) return sphere
    val wound = runs.map { run -> (run + run.first()).zipWithNext { a, b -> a cross b }.fold(Vec3.ZERO, Vec3::plus) }
        .filter { it.length > SMALL }
        .map(Vec3::normalized)
    // An axis a loop winds round, its poles either side of it; failing the loops' own, one through a point beside one.
    val roundOne = { axis: Vec3 -> runs.any { run -> abs(turnsRound(run, axis)) > 0.5 } }
    val beside = {
        runs.flatMap { run ->
            (run + run.first()).zipWithNext { a, b -> (a cross (b - a)).takeIf { it.length > SMALL }?.normalized()?.let { a to it } }
                .filterNotNull()
                .flatMap { (at, side) -> BESIDE_LOOP.flatMap { off -> listOf(at + side * off, at - side * off) } }
                .map(Vec3::normalized)
        }
    }
    val axis = wound.filter(roundOne).maxByOrNull(clearance)?.takeIf { clearance(it) >= CLEAR }
        ?: beside().filter(roundOne).maxByOrNull(clearance)?.takeIf { clearance(it) >= CLEAR }
        ?: (wound + listOf(sphere.frame.z, sphere.frame.x, sphere.frame.y)).maxBy(clearance)
    // Its seam where the sphere's own z points, where that stands off the new axis.
    val seam = if (abs(axis dot sphere.frame.z) < SEAM_OFF) sphere.frame.z else sphere.frame.x
    return Sphere(Frame.fromZ(centre, axis, seam), sphere.radius)
}

/**
 * [sphere] as it is where one of several [loops] on it runs round its poles; else framed anew ([poledClear]), so one
 * does: a face bounded by holes alone holds both poles otherwise, and nothing says which side of its loops it lies on.
 */
internal fun poledRound(sphere: Sphere, loops: List<Loop>): Sphere {
    if (loops.size < 2) return sphere
    val centre = sphere.frame.origin
    val winds = loops.any { loop ->
        val run = loop.coedges.flatMap { use -> samples(use).dropLast(1) }.map { (it - centre).normalized() }
        abs(turnsRound(run, sphere.frame.z)) > 0.5
    }
    return if (winds) sphere else poledClear(sphere, loops, kept = false)
}

/** How many times [run], directions from a sphere's centre closing on the first, turns round [axis], counterclockwise. */
private fun turnsRound(run: List<Vec3>, axis: Vec3): Double = (run + run.first()).zipWithNext { a, b ->
    val (from, to) = listOf(a, b).map { it - axis * (it dot axis) }
    atan2(axis dot (from cross to), from dot to)
}.sum() / TWO_PI

/** [uses], each run on from where another ends, in the closed loops they make. */
internal fun chained(uses: List<Coedge>): List<Loop> {
    val from = LinkedHashMap<Vertex, ArrayDeque<Coedge>>()
    for (use in uses) from.getOrPut(use.startVertex) { ArrayDeque() }.addLast(use)
    val left = uses.toCollection(LinkedHashSet())
    val loops = ArrayList<Loop>()
    while (left.isNotEmpty()) {
        val first = left.first()
        left -= first
        val run = ArrayList<Coedge>().apply { add(first) }
        var corner = first.endVertex
        while (corner !== first.startVertex) {
            val next = nextLeaving(from, left, corner) ?: break
            left -= next
            run += next
            corner = next.endVertex
        }
        loops += Loop(run)
    }
    return loops
}

private fun nextLeaving(from: Map<Vertex, ArrayDeque<Coedge>>, left: Set<Coedge>, corner: Vertex): Coedge? {
    val queue = from[corner] ?: return null
    while (queue.isNotEmpty() && queue.first() !in left) {
        WholeFacesWork.chainSteps++
        queue.removeFirst()
    }
    if (queue.isEmpty()) return null
    WholeFacesWork.chainSteps++
    return queue.removeFirst()
}

/** Points along [use], the way it runs, its ends among them. */
private fun samples(use: Coedge): List<Vec3> = samples(use.edge).let { if (use.forward) it else it.asReversed() }

/** Points along [edge], its ends among them. */
private fun samples(edge: Edge): List<Vec3> = (0..EDGE_SAMPLES).map {
    edge.curve.point(edge.start + (edge.end - edge.start) * it / EDGE_SAMPLES)
}

private const val EDGE_SAMPLES = 16

/** How many places round a pole a face is looked at beside it, how far off it in radians, and the least cap cut off round it. */
private const val POLE_SIDES = 4
private const val BESIDE_POLE = 1e-4
private const val LEAST_CAP = 1e-2

/** How clear of a sphere's poles its face's edges stand where its frame is kept: `1 - cos` of a hundredth of a radian. */
private const val CLEAR = 5e-5

/** How far from square to a new pole axis, as a cosine, the sphere's own z may stand to set its seam. */
private const val SEAM_OFF = 0.5

/** How far beside a loop, in radians nearly, a pole is looked for where none the loops wind round stands clear. */
private val BESIDE_LOOP = listOf(0.05, 0.2, 0.5)

/** Directions this short are none. */
private const val SMALL = 1e-9
