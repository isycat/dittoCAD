package dittocad.kernel.construct

import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.EdgeChains
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesHoldingWhere
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import dittocad.kernel.topology.renamedFrom
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A chamfer of a body, however it was made, a file's as well as one of ours: the faces [faces] on one flat or conical
 * surface, between the faces [first] and the faces [second], which it meets in outside corners along rails that each
 * keep one distance, [distances], from the line or circle where those two sides would meet were it not cut. A chamfer
 * a file wrote as several faces, or that notches have cut into pieces, is all of them. Moved [closesAt] out along its
 * normal, it has closed to that sharp edge.
 */
class Chamfer internal constructor(
    val faces: Set<FaceName>,
    val first: Set<FaceName>,
    val second: Set<FaceName>,
    val distances: Pair<Double, Double>,
    val closesAt: Double,
    internal val shape: ChamferShape,
    internal val turn: FaceName? = null,
) {
    internal fun swapped() = Chamfer(faces, second, first, distances.second to distances.first, closesAt, shape.swapped(), turn)

    internal fun inChain(face: FaceName) = Chamfer(faces, first, second, distances, closesAt, shape, face)
}

/**
 * The faces of a body read as chamfers or stretches of a chamfer ([ChamferMoves.chamferOf]): a face asked about
 * again is not read again. Read by any thread: two asking at once may both read one.
 */
internal class ChamfersRead {
    @Volatile
    private var each: Map<Face, Chamfer?> = emptyMap()

    // A wedge check can rule out a single chamfer before anyone needs the rest of its strip.
    @Volatile
    private var stretches: Map<Face, Chamfer> = emptyMap()

    fun pending(face: Face): Chamfer? = stretches[face]

    fun keepStretch(face: Face, stretch: Chamfer) {
        if (face !in stretches) stretches = stretches + (face to stretch)
    }

    /** Whether [face] was read. */
    fun holds(face: Face): Boolean = face in each

    /** [face] as a chamfer or a stretch of one, or null where it is neither. */
    fun at(face: Face): Chamfer? = each[face]

    /** Keeps what [face] read as. */
    fun remember(face: Face, chamfer: Chamfer?) {
        each = each + (face to chamfer)
    }

    /** Keeps what each of [read] read as. */
    fun remember(read: Map<Face, Chamfer?>) {
        each = each + read
    }
}

/** [renamed], the body [source] is with its faces renamed: what is read of a face of one is read of the other's. */
private class Renaming(private val source: Body, private val renamed: Body) {
    private fun index(face: Face): Int = source.faces.indexOfFirst { it === face }

    private fun face(was: Face): Face = renamed.faces[index(was)]

    private fun name(was: FaceName): FaceName = face(checkNotNull(source.faceCalled(was))).name

    private fun named(was: Set<FaceName>): Set<FaceName> = was.mapTo(LinkedHashSet(), ::name)

    fun chamferOf(face: Face, find: (Body, FaceName) -> Chamfer?): Chamfer? {
        val at = renamed.faces.indexOfFirst { it === face }
        val read = find(source, source.faces[at].name) ?: return null
        val shape = read.shape
        return Chamfer(
            named(read.faces),
            named(read.first),
            named(read.second),
            read.distances,
            read.closesAt,
            shape.on(shape.pieces.map(::face), shape.firsts.map(::face) to shape.seconds.map(::face)),
            read.turn?.let(::name),
        )
    }
}

/** The faces read as chamfers, one at a time: work, counted and never timed. */
internal object ChamferReads {
    @Volatile
    var faces = 0L
        private set

    fun count() {
        faces++
    }
}

/** A straight line of a section drawing, through [point] along the unit [direction]. */
internal class Line2(val point: Vec2, val direction: Vec2) {
    fun meets(other: Line2): Vec2? {
        val across = direction cross other.direction
        return if (abs(across) <= PARALLEL) null else point + direction * (((other.point - point) cross other.direction) / across)
    }

    fun holds(p: Vec2, within: Double): Boolean = abs((p - point) cross direction) <= within

    private companion object {
        const val PARALLEL = 1e-9
    }
}

/**
 * How a chamfer's section becomes its solid: swept along the straight edge it was cut from, or turned about the axis
 * of the round one. The section is drawn in a plane across the edge: [at] is where a point of space lies in it, and
 * [lineOf] the straight line a side's surface cuts it in, where it cuts one the same all along the edge.
 */
internal sealed interface Sweep {
    fun at(p: Vec3): Vec2

    fun lineOf(surface: Surface, tolerance: Tolerance): Line2?

    /** Where along the edge [p] lies: how far, or at what angle, as [solid]'s span is measured. */
    fun station(p: Vec3): Double

    /** From where to where along the edge [piece] runs, where it ends square to the way it runs; null where it does not. */
    fun endsOf(piece: Face, tolerance: Tolerance): ClosedFloatingPointRange<Double>?

    /** The unit [direction] of space, as it lies in the drawing at [p]. */
    fun drawn(direction: Vec3, p: Vec3): Vec2

    /** The solid [outline] sweeps over [span], named [name]: for a turn, the angles from its frame's x. */
    fun solid(outline: List<Vec2>, span: ClosedFloatingPointRange<Double>, name: String, tolerance: Tolerance): Body

    /** Along the edge: [frame]'s z runs along it and its x and y span the drawing. */
    class Along(val frame: Frame) : Sweep {
        override fun at(p: Vec3): Vec2 = frame.toLocal(p).let { Vec2(it.x, it.y) }

        override fun station(p: Vec3): Double = (p - frame.origin) dot frame.z

        override fun endsOf(piece: Face, tolerance: Tolerance): ClosedFloatingPointRange<Double>? {
            val at = piece.edges.flatMap { listOf(station(it.startVertex.position), station(it.endVertex.position)) }
            return (at.min()..at.max()).takeIf { ends -> at.all { minOf(it - ends.start, ends.endInclusive - it) <= tolerance.linear } }
        }

        fun place(p: Vec2): Vec3 = frame.origin + frame.x * p.x + frame.y * p.y

        override fun drawn(direction: Vec3, p: Vec3): Vec2 = Vec2(direction dot frame.x, direction dot frame.y)

        override fun lineOf(surface: Surface, tolerance: Tolerance): Line2? {
            val plane = surface as? Plane ?: return null
            if (abs(plane.frame.z dot frame.z) > ALIGNED) return null
            val normal = drawn(plane.frame.z, plane.frame.origin)
            return Line2(at(plane.frame.origin), Vec2(-normal.y, normal.x) * (1.0 / normal.length))
        }

        override fun solid(outline: List<Vec2>, span: ClosedFloatingPointRange<Double>, name: String, tolerance: Tolerance): Body {
            val base = Frame(frame.origin + frame.z * span.start, frame.x, frame.y)
            return Solids.extrude(Profile.polygon(outline), base, span.endInclusive - span.start, name, tolerance).orFail()
        }
    }

    /** About the axis: [frame]'s z is the axis, and the drawing holds the distance from it and the height along it. */
    class Around(val frame: Frame) : Sweep {
        override fun at(p: Vec3): Vec2 = frame.toLocal(p).let { Vec2(hypot(it.x, it.y), it.z) }

        override fun station(p: Vec3): Double = frame.toLocal(p).let { atan2(it.y, it.x) }

        override fun endsOf(piece: Face, tolerance: Tolerance): ClosedFloatingPointRange<Double>? {
            val arcs = piece.edges.filter { it.curve is Circle }
            if (arcs.isEmpty() || arcs.any { it.isClosed }) return null
            val ends = arcs.map { arc ->
                val (from, to) = station(arc.startVertex.position) to station(arc.endVertex.position)
                val within = { a: Double, b: Double -> (b - a).mod(TWO_PI) }
                if (within(from, station(arc.midpoint)) <= within(from, to)) {
                    from..(from + within(from, to))
                } else {
                    to..(to + within(to, from))
                }
            }
            val apart = { a: Double, b: Double -> abs(sin((a - b) / 2)) * 2 * arcs.maxOf { (it.curve as Circle).radius } }
            val first = ends.first()
            return first.takeIf {
                ends.all {
                    apart(it.start, first.start) <= tolerance.linear &&
                        apart(it.endInclusive, first.endInclusive) <= tolerance.linear
                }
            }
        }

        override fun drawn(direction: Vec3, p: Vec3): Vec2 {
            val off = (p - frame.origin).let { it - frame.z * (it dot frame.z) }
            return Vec2(direction dot off.normalized(), direction dot frame.z)
        }

        private fun coaxial(other: Frame, tolerance: Tolerance): Boolean =
            (other.z cross frame.z).length <= ALIGNED && ((other.origin - frame.origin) cross frame.z).length <= tolerance.linear

        override fun lineOf(surface: Surface, tolerance: Tolerance): Line2? {
            val height = { origin: Vec3 -> (origin - frame.origin) dot frame.z }
            return when (surface) {
                is Plane -> Line2(Vec2(0.0, height(surface.frame.origin)), Vec2(1.0, 0.0)).takeIf {
                    (surface.frame.z cross frame.z).length <=
                        ALIGNED
                }
                is Cylinder -> Line2(Vec2(surface.radius, 0.0), Vec2(0.0, 1.0)).takeIf { coaxial(surface.frame, tolerance) }
                is Cone -> {
                    // Its radius grows by its slope for each millimetre along its own axis, which may run either way along ours.
                    val rise = surface.slope * (if ((surface.frame.z dot frame.z) > 0.0) 1.0 else -1.0)
                    Line2(Vec2(surface.radius, height(surface.frame.origin)), Vec2(rise, 1.0) * (1.0 / sqrt(1.0 + rise * rise)))
                        .takeIf { coaxial(surface.frame, tolerance) }
                }
                else -> null
            }
        }

        override fun solid(outline: List<Vec2>, span: ClosedFloatingPointRange<Double>, name: String, tolerance: Tolerance): Body =
            Solids.revolve(
                Profile.polygon(outline),
                Frame(frame.origin, frame.x * cos(span.start) + frame.y * sin(span.start), frame.z),
                UPRIGHT,
                span.endInclusive - span.start,
                name,
                tolerance,
            ).orFail()
    }

    private companion object {
        /** How far from parallel or square, as a sine or cosine, a side may lie to the edge and still be swept with it. */
        const val ALIGNED = 1e-9
    }
}

/**
 * What lies past the far end of a chamfer's side, where a chamfer pushed in that far goes on: a face that falls away, which
 * the chamfer cuts into, or one that stands on the side, a boss or a shoulder with [foot] in the drawing on [surface]. That
 * one runs on down to the chamfer, which ends at it.
 */
internal class PastSide(val foot: Line2?, val surface: Surface?)

/** A chamfer's section as drawn: [corner] where its two sides would meet, from there [toRails], and [normal], outward. */
internal class ChamferSection(val corner: Vec2, val toRails: Pair<Vec2, Vec2>, val normal: Vec2)

/**
 * A chamfer as its move sees it: its [pieces], the faces of its two sides, its [section], drawn by [sweep], and what lies
 * [past] each side, null where that is not one thing all along.
 */
internal class ChamferShape(
    val pieces: List<Face>,
    sides: Pair<List<Face>, List<Face>>,
    val sweep: Sweep,
    private val section: ChamferSection,
    val past: Lazy<Pair<PastSide?, PastSide?>>,
) {
    val firsts: List<Face> = sides.first
    val seconds: List<Face> = sides.second
    val corner: Vec2 get() = section.corner
    val normal: Vec2 get() = section.normal
    val toFirst: Vec2 get() = section.toRails.first
    val toSecond: Vec2 get() = section.toRails.second

    val closesAt: Double get() = -(toFirst dot normal)

    /** The chamfer's two ends in the drawing once it is [scale] times its size: 1 as it is, nothing closed, more when pushed in. */
    fun rails(scale: Double): Pair<Vec2, Vec2> = corner + toFirst * scale to corner + toSecond * scale

    /** How large the section is, across. */
    val size: Double get() = maxOf(toFirst.length, toSecond.length)

    /** The same section on other [pieces] and [sides]. */
    fun on(pieces: List<Face>, sides: Pair<List<Face>, List<Face>>) = ChamferShape(pieces, sides, sweep, section, past)

    fun swapped() = ChamferShape(
        pieces,
        seconds to firsts,
        sweep,
        ChamferSection(corner, toSecond to toFirst, normal),
        lazy { past.value.second to past.value.first },
    )
}

/**
 * Chamfers found on any body and moved as chamfers. A chamfer's face moved along its normal is the chamfer cut that
 * much smaller or larger, at the angle it has: both its distances change together. It is made by adding or cutting
 * away a wedge, so it goes on through whatever its faces come to meet differently: pulled out past the bottom of a
 * pocket cut into it, pushed in below a pocket under its rim, a keyway through it all the while.
 *
 * Pushed in, the wedge beyond the larger chamfer is cut away, pockets and all. Pulled out, the wedge between the old
 * chamfer and the new is added, less what crosses it: the pockets, holes, slots and notches that open into the chamfer
 * go on through the wedge, each by its own faces carried on ([addedLessCrossings]). Pulled out [Chamfer.closesAt] it
 * closes to the sharp edge it was cut from, and that far is its limit.
 */
object ChamferMoves {
    /** A face is a stretch of a turning chamfer only where the complete strip has the same section. */
    fun chamferOf(body: Body, face: FaceName, tolerance: Tolerance = Tolerance.DEFAULT, work: WedgeWork? = null): Chamfer? =
        pickedChamfer(body, face, tolerance, work, turns = true)

    // The wedge solver moves only a single section. ChamferChains moves a complete strip.
    internal fun isolatedOf(body: Body, face: FaceName, tolerance: Tolerance): Chamfer? =
        pickedChamfer(body, face, tolerance, null, turns = false)

    private fun pickedChamfer(body: Body, face: FaceName, tolerance: Tolerance, work: WedgeWork?, turns: Boolean): Chamfer? {
        val picked = body.faceCalled(face) ?: return null
        val source = if (work == null) body.renamedFrom else null
        if (source != null) {
            return Renaming(source, body).chamferOf(picked) { original, name -> pickedChamfer(original, name, tolerance, null, turns) }
        }
        val cache = if (work == null) body.chamfersRead.of(tolerance) { ChamfersRead() } else null
        return if (cache != null && cache.holds(picked)) {
            cache.at(picked)?.takeIf { turns || it.turn == null }
        } else {
            val pending = cache?.pending(picked)
            val (alone, stretch) = pending?.let { null to it } ?: chamferAndStretchOf(body, face, tolerance, work)
            when {
                alone != null || stretch == null -> alone.also { cache?.remember(picked, it) }
                turns -> turningChamfer(body, picked, stretch, tolerance, work).let { read ->
                    cache?.remember(read)
                    read[picked]
                }
                else -> {
                    cache?.keepStretch(picked, stretch)
                    null
                }
            }
        }
    }

    private fun turningChamfer(body: Body, picked: Face, stretch: Chamfer, tolerance: Tolerance, work: WedgeWork?): Map<Face, Chamfer?> {
        val known = linkedMapOf<FaceName, Chamfer?>(picked.name to stretch)
        val strip = ChamferChains.stretchesOf(body, picked.name, tolerance, known, work)
        return strip?.let { turningFaces(body, it) } ?: mapOf(picked to null)
    }

    /** [face] of [body] as a chamfer though it runs smoothly into a neighbour: one stretch of a chamfer that turns round corners ([ChamferChains]). */
    internal fun stretchOf(body: Body, face: FaceName, tolerance: Tolerance, work: WedgeWork? = null): Chamfer? =
        read(body, face, tolerance, work)?.first

    /** [face] of [body] read once as both: a chamfer alone ([isolatedOf]), and a stretch of one ([stretchOf]). */
    internal fun chamferAndStretchOf(body: Body, face: FaceName, tolerance: Tolerance, work: WedgeWork? = null): Pair<Chamfer?, Chamfer?> =
        read(body, face, tolerance, work)?.let { (chamfer, around) -> chamfer.takeUnless { smooth(around) } to chamfer } ?: (null to null)

    // Asked last, of a face that is a chamfer but for this: a neighbour on a fitted surface costs a search to ask.
    private fun smooth(around: List<Beside>): Boolean = around.any { it.meeting == Meeting.SMOOTH }

    /** [face] of [body] as a chamfer, smooth neighbours or not, with the faces beside it; null where it is none. */
    private fun read(body: Body, face: FaceName, tolerance: Tolerance, work: WedgeWork?): Pair<Chamfer, List<Beside>>? {
        val picked = body.faceCalled(face) ?: return null
        if (picked.surface !is Plane && picked.surface !is Cone) return null
        ChamferReads.count()
        val fine = tolerance.over(body)
        val neighbours = facesOfEdges(body)
        // Signed distance to a cone changes by at most the distance travelled from the box centre.
        val candidates = (picked.surface as? Plane)?.frame?.takeIf { body.bounded }?.let { frame ->
            val normal = frame.z.normalized()
            val offset = normal dot frame.origin
            body.facesHoldingWhere { box ->
                val span = box.max - box.min
                val reach = (abs(normal.x) * span.x + abs(normal.y) * span.y + abs(normal.z) * span.z) / 2.0
                abs((box.center dot normal) - offset) <= reach + fine.linear
            }
        } ?: (picked.surface as? Cone)?.takeIf { body.bounded }?.let { cone ->
            body.facesHoldingWhere { box ->
                abs(cone.signedDistance(box.center)) <= box.size.length / 2 + fine.linear
            }
        } ?: body.faces
        val pieces = candidates.filter { it === picked || sameSurface(picked, it, fine) }.let { found ->
            if (picked in found) found else listOf(picked) + found
        }
        work?.let { it.faces += candidates.size }
        val held = pieces.toCollection(LinkedHashSet())
        val around = pieces.flatMap { piece ->
            acrossOf(piece, neighbours).filter { it.second !in held }.map { (coedge, other) -> Beside(piece, coedge, other) }
        }
        // A chamfer bevels an edge of the solid: sides that would meet further from its rails than the solid is across
        // meet in no edge of it, as two walls drafted a degree apart with the round end of a boss between them.
        val reading = Reading(picked, pieces, around, neighbours)
        val shape =
            sweepsOf(picked, around).mapNotNull { shapeOf(reading, it, fine) }.maxByOrNull { it.second }?.first
                ?.takeIf { it.size <= body.bounds.size.length }
                ?: return null
        val names = { faces: List<Face> -> faces.mapTo(LinkedHashSet()) { it.name } }
        val chamfer = Chamfer(
            names(shape.pieces),
            names(shape.firsts),
            names(shape.seconds),
            shape.toFirst.length to shape.toSecond.length,
            shape.closesAt,
            shape,
        )
        return chamfer to around
    }

    /** A face [other] beside a piece of a chamfer, across [coedge], and how the two meet there, found when it is first asked. */
    private class Beside(val piece: Face, val coedge: Coedge, val other: Face) {
        val edge: Edge get() = coedge.edge
        val meeting: Meeting by lazy { meetingOf(piece, coedge, other) }
    }

    /** Whether [face] lies on [picked]'s surface, facing the same way. */
    private fun sameSurface(picked: Face, face: Face, tolerance: Tolerance): Boolean {
        if (face.surface::class != picked.surface::class) return false
        // Read point by point, so a face off the surface, as most are, is told by its first point.
        val points = face.edges.asSequence().flatMap { sequenceOf(it.startVertex.position, it.midpoint) }
        val first = points.first()
        return points.all { abs(picked.surface.signedDistance(it)) <= tolerance.linear } &&
            (picked.normalAt(first) dot face.normalAt(first)) > SAME_WAY
    }

    /** The ways [picked] may have been swept: about its cone's axis, or along each straight edge it has in an outside corner. */
    private fun sweepsOf(picked: Face, around: List<Beside>): List<Sweep> = when (val surface = picked.surface) {
        is Cone -> listOf(Sweep.Around(surface.frame))
        else -> around.filter {
            it.piece === picked && it.edge.curve is Line && it.other.surface is Plane && it.meeting == Meeting.OUTSIDE
        }.mapNotNull { (it.edge.curve as? Line)?.direction?.normalized() }
            .fold(emptyList<Vec3>()) { ways, way -> if (ways.any { (it cross way).length <= SAME_LINE }) ways else ways + way }
            .map { way ->
                val x = way.anyPerpendicular()
                Sweep.Along(Frame(picked.edges.first().startVertex.position, x, way cross x))
            }
    }

    private fun sameLine(a: Line2, b: Line2, tolerance: Tolerance): Boolean =
        a.holds(b.point, tolerance.linear) && abs(a.direction cross b.direction) <= SAME_LINE

    /** Whether [edge] runs as [sweep] sweeps a point: along the edge's way, or round the axis. */
    private fun sweptBy(sweep: Sweep, edge: Edge, tolerance: Tolerance): Boolean = when (sweep) {
        is Sweep.Along -> (edge.curve as? Line)?.let { (it.direction.normalized() cross sweep.frame.z).length <= SAME_LINE } ?: false
        is Sweep.Around -> (edge.curve as? Circle)?.let { circle ->
            (circle.frame.z cross sweep.frame.z).length <= SAME_LINE &&
                ((circle.frame.origin - sweep.frame.origin) cross sweep.frame.z).length <= tolerance.linear
        } ?: false
    }

    /**
     * The chamfer [picked] is of, swept as [sweep] sweeps, with how long its rails are; null where it is none that
     * way. Its section is a straight piece of its own line between two sides' lines: the rails are the swept edges at
     * the two ends of all its pieces, and the faces across them, each end's on one surface, are its sides.
     */
    private fun shapeOf(reading: Reading, sweep: Sweep, tolerance: Tolerance): Pair<ChamferShape, Double>? {
        val own = sweep.lineOf(reading.picked.surface, tolerance) ?: return null
        val (picked, pieces, around) = reading
        val along = { p: Vec3 -> (sweep.at(p) - own.point) dot own.direction }
        val reach = pieces.flatMap { piece -> piece.edges.flatMap { listOf(it.startVertex.position, it.midpoint) } }.map(along)
        val rails = around.filter {
            sweptBy(sweep, it.edge, tolerance) && sweep.lineOf(it.other.surface, tolerance) != null && it.meeting == Meeting.OUTSIDE
        }
        // At each end the side is the surface most of the rail there lies on: a pocket whose own face ends on the rail is no side.
        val ends = listOf(reach.min(), reach.max()).map { end ->
            val there = rails.filter { abs(along(it.edge.midpoint) - end) <= tolerance.linear * NEAR }
            val sides = there.fold(emptyList<List<Beside>>()) { sides, rail ->
                val line = checkNotNull(sweep.lineOf(rail.other.surface, tolerance))
                val at = sides.indexOfFirst { side ->
                    sameLine(checkNotNull(sweep.lineOf(side.first().other.surface, tolerance)), line, tolerance)
                }
                if (at < 0) sides + listOf(listOf(rail)) else sides.mapIndexed { index, side -> if (index == at) side + rail else side }
            }
            sides.maxByOrNull { side -> side.sumOf { it.edge.startVertex.position.distanceTo(it.edge.midpoint) } } ?: return null
        }
        val lines = ends.map { side -> checkNotNull(sweep.lineOf(side.first().other.surface, tolerance)) }
        val corner = lines[0].meets(lines[1])
        val (onFirst, onSecond) = own.meets(lines[0]) to own.meets(lines[1])
        if (corner == null || onFirst == null || onSecond == null) return null
        val at = ends[0].first().edge.midpoint
        val normal = sweep.drawn(picked.normalAt(at), at)
        val sides = ends[0].map { it.other }.distinct() to ends[1].map { it.other }.distinct()
        val toRails = onFirst - corner to onSecond - corner
        val past = lazy {
            pastOf(sides.first, corner to toRails.first, sweep, reading, tolerance) to
                pastOf(sides.second, corner to toRails.second, sweep, reading, tolerance)
        }
        val shape = ChamferShape(pieces, sides, sweep, ChamferSection(corner, toRails, normal), past)
        val sized = shape.closesAt > tolerance.linear * NEAR && minOf(shape.toFirst.length, shape.toSecond.length) > tolerance.linear * NEAR
        val turns = sweep !is Sweep.Around || corner.x > tolerance.linear
        val narrower = narrower(listOf(ends[0] to onFirst, ends[1] to onSecond), sweep, reading, tolerance)
        val railed = (ends[0] + ends[1]).sumOf { it.edge.startVertex.position.distanceTo(it.edge.midpoint) }
        return (shape to railed).takeIf { sized && turns && narrower }
    }

    /**
     * What lies past the end of the side [faces], furthest from the corner of the drawing along the way to its rail, both
     * given in [section]: the faces across every edge there, all falling away or all standing on it on one surface.
     */
    private fun pastOf(faces: List<Face>, section: Pair<Vec2, Vec2>, sweep: Sweep, reading: Reading, tolerance: Tolerance): PastSide? {
        val (corner, to) = section
        val way = to * (1.0 / to.length)
        val out = { p: Vec3 -> (sweep.at(p) - corner) dot way }
        val furthest = faces.maxOf { face -> face.edges.maxOf { edge -> edge.samples(EDGE_SAMPLES).maxOf(out) } }
        val across = faces.flatMap { face -> acrossOf(face, reading.neighbours).map { (coedge, next) -> Beside(face, coedge, next) } }
        val there = across.filter { beside -> beside.edge.samples(EDGE_SAMPLES).all { furthest - out(it) <= tolerance.linear * NEAR } }
        val meetings = there.map { it.meeting }.distinct()
        return when (meetings.singleOrNull()) {
            Meeting.OUTSIDE -> PastSide(null, null)
            Meeting.INSIDE -> {
                val feet = there.map { sweep.lineOf(it.other.surface, tolerance) ?: return null }
                PastSide(feet.first(), there.first().other.surface).takeIf { feet.all { sameLine(feet.first(), it, tolerance) } }
            }
            else -> null
        }
    }

    /** A face read as a chamfer: [picked], its [pieces] on one surface, the faces [around] them, and every edge's faces. */
    private data class Reading(val picked: Face, val pieces: List<Face>, val around: List<Beside>, val neighbours: Map<Edge, List<Face>>)

    /**
     * Whether the chamfer is narrower than both its sides, each given with where its rail lies in the drawing. A chamfer
     * is a narrow cut between two sides that run on past it. A face as wide as a side or wider is no chamfer of where
     * they would meet: each flat of a hexagon would otherwise be one of its neighbours' corner (report 410). A side that
     * runs on smoothly past its far edge, as a wall into a round, is as wide as it runs, and no wider.
     */
    private fun narrower(sides: List<Pair<List<Beside>, Vec2>>, sweep: Sweep, reading: Reading, tolerance: Tolerance): Boolean {
        val across = (sides[1].second - sides[0].second).length
        return sides.all { (side, rail) ->
            widthOf(side, sweep, rail, tolerance) > across + tolerance.linear ||
                runOnFrom(side, reading, tolerance).any { p -> sweep.at(p).distanceTo(rail) > across + tolerance.linear }
        }
    }

    /**
     * The corners of the faces, no pieces of the chamfer, that the faces of [side] run on smoothly into, and those into
     * others: across an edge of the side clear of its rails, its far edge, straight or not, as a wall's top running into a
     * round. Its ends, which meet the rails, don't count. A file's fitted blend meets the wall only near smoothly: it
     * carries on as an edge chain does ([EdgeChains.SMOOTH_LIMIT]).
     */
    private fun runOnFrom(side: List<Beside>, reading: Reading, tolerance: Tolerance): Sequence<Vec3> = sequence {
        val railEnds = side.flatMap { listOf(it.edge.startVertex.position, it.edge.endVertex.position) }
        val clear = { edge: Edge ->
            listOf(edge.startVertex.position, edge.endVertex.position).none { end ->
                railEnds.any { it.distanceTo(end) <= tolerance.linear }
            }
        }
        val reached = side.mapTo(LinkedHashSet()) { it.other }
        val left = ArrayDeque(reached)
        while (left.isNotEmpty()) {
            val face = left.removeFirst()
            val beyond = acrossOf(face, reading.neighbours).filter { (coedge, next) -> next !in reading.pieces && clear(coedge.edge) }
            for ((coedge, next) in beyond) {
                if (next in reached || !carriesOn(face, coedge.edge, next)) continue
                reached += next
                left += next
                next.edges.forEach {
                    yield(it.startVertex.position)
                    yield(it.midpoint)
                }
            }
        }
    }

    /** Whether [face] and [next] turn less across [edge], at its middle, than an edge chain carries on smoothly through. */
    private fun carriesOn(face: Face, edge: Edge, next: Face): Boolean {
        val at = edge.curve.point((edge.start + edge.end) / 2)
        return (face.normalAt(at) dot next.normalAt(at)) >= cos(EdgeChains.SMOOTH_LIMIT)
    }

    /**
     * How far the faces of [side] reach in the drawing from [rail], where the chamfer meets them: to the farthest of their
     * edges, or for a turned chamfer to the axis, where a face spans it as a disc does whose only edge is its rim.
     */
    private fun widthOf(side: List<Beside>, sweep: Sweep, rail: Vec2, tolerance: Tolerance): Double =
        side.map { it.other }.distinct().flatMap { face ->
            val axis = (sweep as? Sweep.Around)?.frame?.let { frame -> (face.surface as? Plane)?.let { axisThrough(it, frame) } }
            face.edges.flatMap { listOf(it.startVertex.position, it.midpoint) } +
                listOfNotNull(axis?.takeIf { face.locate(it, tolerance) != Containment.OUTSIDE })
        }.maxOf { sweep.at(it).distanceTo(rail) }

    /** Where the axis of [frame] passes through [plane]; null where it runs along it. */
    private fun axisThrough(plane: Plane, frame: Frame): Vec3? {
        val rate = frame.z dot plane.frame.z
        if (abs(rate) <= SAME_LINE) return null
        return frame.origin + frame.z * (((plane.frame.origin - frame.origin) dot plane.frame.z) / rate)
    }

    /**
     * [body] with [chamfer] moved [distance] along its outward normal: out, towards the sharp edge it was cut from,
     * for more than nothing, and in for less. Faces that are left keep their names, the chamfer's among them.
     */
    fun moved(
        body: Body,
        chamfer: Chamfer,
        distance: Double,
        tolerance: Tolerance = Tolerance.DEFAULT,
        work: WedgeWork? = null,
    ): Outcome<Body> = outcomeOf {
        val fine = tolerance.over(body)
        val shape = chamfer.shape
        when {
            abs(distance) <= fine.linear -> body
            chamfer.turn != null -> Shells.moveFace(body, chamfer.turn, distance, tolerance).orFail()
            // Past where it closes, the chamfer is gone and the edge sharp, as where it closes (KB-30).
            distance > shape.closesAt + fine.linear -> moved(body, chamfer, shape.closesAt, tolerance, work).orFail()
            else -> {
                rimChamfer(body, shape, fine)?.let { (rim, piece) ->
                    fail(
                        FailureKind.UNSUPPORTED_GEOMETRY,
                        "${rim.name} is itself a chamfer, of the edge where a pocket opens into the chamfer ${piece.name}: " +
                            "it would have to follow that edge as the chamfer moves, which is not built yet",
                        at = listOf(rim.bounds.center),
                        faces = listOf(rim.name, piece.name),
                    )
                }
                val tracked = work ?: WedgeWork.unrecorded()
                tracked.apart = wallPieces(body, fine)
                Move(body, shape, distance, tolerance, fine, tracked).let { if (distance > 0.0) it.pulled() else it.pushed() }
            }
        }
    }

    /**
     * The stretch [face] moved [distance] without the stretches it runs on into: the wedge ends square where the stretch
     * does, and leaves a wall there. Null where the face is no stretch, its ends are not square to the way it runs, or the
     * wedge does not cut.
     */
    internal fun movedAlone(body: Body, face: FaceName, distance: Double, tolerance: Tolerance): Body? {
        if (ChamferChains.stretchesOf(body, face, tolerance) == null) return null
        val fine = tolerance.over(body)
        val shape = stretchOf(body, face, tolerance)?.shape
        val piece = body.faceCalled(face)
        val ends = piece?.let { shape?.sweep?.endsOf(it, fine) }
        if (shape == null || piece == null || ends == null) return null
        val beside = body.facesBeside(piece)
        val (first, second) = listOf(shape.firsts, shape.seconds).map { side -> side.filter { it in beside }.ifEmpty { side } }
        val by = minOf(distance, shape.closesAt)
        return outcomeOf {
            Move(body, shape.on(listOf(piece), first to second), by, tolerance, fine, WedgeWork.unrecorded(), ends)
                .let { if (by > 0.0) it.pulled() else it.pushed() }
        }.orNull()
    }

    /**
     * A face beside the chamfer [shape] that is itself a chamfer with a piece of this one for a side, with that
     * piece: the chamfered rim of a pocket that opens into it. Such a face is cut from the edge between the pocket and
     * this chamfer, and belongs where that edge is; carried on or cut as it lies, it would be left where the edge was.
     */
    private fun rimChamfer(body: Body, shape: ChamferShape, tolerance: Tolerance): Pair<Face, Face>? {
        val neighbours = facesOfEdges(body)
        val sides = shape.firsts + shape.seconds
        return shape.pieces.firstNotNullOfOrNull { piece ->
            acrossOf(piece, neighbours).map { it.second }.distinct().filter { it !in shape.pieces && it !in sides }.firstOrNull { beside ->
                isolatedOf(body, beside.name, tolerance)?.let { piece.name in it.first || piece.name in it.second } ?: false
            }?.let { it to piece }
        }
    }

    /**
     * How far [chamfer]'s section lets it move, no move made: out to where it closes, and in to where it leaves nothing
     * of one of its sides, or past that where it goes on beyond ([PastSide]), as far as the axis it turns about. What
     * crosses it may stop it sooner ([ends]).
     */
    fun limits(chamfer: Chamfer): ClosedFloatingPointRange<Double> {
        val shape = chamfer.shape
        val (pastFirst, pastSecond) = shape.past.value
        val sides = listOf(Triple(shape.firsts, shape.toFirst, pastFirst), Triple(shape.seconds, shape.toSecond, pastSecond))
        val least = sides.minOf { (faces, to, past) -> reachOf(shape, faces, to, goesOn = past != null) / to.length }
        return (shape.closesAt * (1.0 - least))..shape.closesAt
    }

    /** Whether [chamfer] ends before it has moved [distance], by its section alone: closed, or nothing left of a side. */
    fun endsBefore(chamfer: Chamfer, distance: Double, tolerance: Tolerance): Boolean =
        distance > chamfer.closesAt + tolerance.linear || distance <= limits(chamfer).start

    /**
     * How far [chamfer] of [body] moves in and out, each end as [moved] makes it, or null where the end its section
     * gives ([limits]) is not made: out to where it closes, and in to a micrometre short of where it leaves nothing of
     * one of its sides.
     */
    fun ends(body: Body, chamfer: Chamfer, tolerance: Tolerance = Tolerance.DEFAULT): Pair<Double?, Double?> {
        val moves = { distance: Double -> moved(body, chamfer, distance, tolerance) is Outcome.Done }
        val low = limits(chamfer).start + maxOf(RESOLUTION, tolerance.over(body).linear * NEAR)
        return low.takeIf { it < 0.0 && it.isFinite() && moves(it) } to chamfer.closesAt.takeIf(moves)
    }

    /**
     * How far the side [faces] reaches from the corner along [to], the way to its rail. A side with nothing beyond
     * its rail lies across the axis it turns about, and reaches to the axis, as does one the chamfer [goesOn] past.
     */
    private fun reachOf(shape: ChamferShape, faces: List<Face>, to: Vec2, goesOn: Boolean): Double {
        val way = to * (1.0 / to.length)
        val reached = faces.flatMap { face -> face.edges.flatMap { it.samples(EDGE_SAMPLES) } }
        val furthest = reached.maxOf { (shape.sweep.at(it) - shape.corner) dot way }
        val sweep = shape.sweep as? Sweep.Around
        val toAxis = if (sweep != null && way.x < 0.0) shape.corner.x / -way.x else Double.POSITIVE_INFINITY
        // Where the side holds the point of the axis it runs to, it goes on across the axis, whatever is cut into it.
        val onAxis = sweep?.takeIf { toAxis.isFinite() }?.let { it.frame.origin + it.frame.z * (shape.corner + way * toAxis).y }
        val across = onAxis != null && faces.any { it.locate(onAxis, Tolerance.DEFAULT) != Containment.OUTSIDE }
        return if (furthest > to.length * (1.0 + BEYOND) && !across && !goesOn) furthest else toAxis
    }

    /** What the chamfer [pieces] of [body] gains pulled out till it closes, as worked out at [tolerance]. */
    private class Gain(val body: Body, val pieces: Set<FaceName>, val tolerance: Tolerance, val gain: List<Body>)

    /**
     * The gain of the chamfer pulled last: a drag pulls one chamfer of one body many times. One is kept, with its
     * body, until another chamfer is pulled; two threads that pull at once each work theirs out, and either is kept.
     */
    @Volatile
    private var kept: Gain? = null

    /** One move of a chamfer, [shape], of [body], by [distance]. */
    private class Move(
        val body: Body,
        val shape: ChamferShape,
        val distance: Double,
        val tolerance: Tolerance,
        val fine: Tolerance,
        val work: WedgeWork,
        val ends: ClosedFloatingPointRange<Double>? = null,
    ) {
        private val picked = shape.pieces.first()
        private val names = shape.pieces.mapTo(LinkedHashSet()) { it.name }
        private val beside = (shape.firsts + shape.seconds).mapTo(LinkedHashSet()) { it.name }
        private val scale = (1.0 - distance / shape.closesAt).let { if (it * shape.size <= fine.linear) 0.0 else it }
        private val movedSurface = picked.surface.offset(distance * (if (picked.forward) 1.0 else -1.0))
        private val tag = { role: String -> FaceName("${picked.name}$MARK$role") }

        /**
         * The wedge between the chamfer as it is and as it will be, added, less what crosses it: all the chamfer
         * gains pulled out till it closes ([gain]), cut off at the chamfer as it will be.
         */
        fun pulled(): Body {
            val (newFirst, newSecond) = shape.rails(scale)
            if (gain().isEmpty()) {
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "pulled out, the chamfer ${picked.name} would gain nothing: what crosses it takes all it would add",
                    at = listOf(picked.bounds.center),
                    faces = names.toList(),
                )
            }
            val added = if (scale == 0.0) {
                gain()
            } else {
                val past = wedge(listOf(newFirst, beyond(newFirst, newSecond), newSecond))
                gain().flatMap { lump -> lumpsOn(work.boolean(BooleanKind.SUBTRACTION, lump, past, tolerance), shape.pieces, fine) }
            }
            return finished(added.fold(body) { grown, lump -> work.boolean(BooleanKind.UNION, grown, lump, tolerance) })
        }

        /**
         * All the chamfer gains pulled out till it closes: the wedge between it and the sharp edge, less what crosses
         * it, in lumps. It does not depend on how far the chamfer is pulled, and takes most of a pull's work, the
         * pockets that cross the chamfer each carried on through the wedge: it is worked out for the first step of a
         * drag and kept for the rest ([kept]). The wedge starts a little way under the chamfer, within the body, and
         * not on it: the body's own edges round the chamfer, which in a file lie only as near their faces as the file
         * put them, then cross faces of the wedge and need match no edge of it.
         */
        private fun gain(): List<Body> {
            kept?.takeIf { it.body === body && it.pieces == names && it.tolerance == tolerance }?.let { return it.gain }
            val under = maxOf(fine.linear * UNDER, shape.size * UNDER_SHARE)
            val (first, second) = shape.rails(1.0 + under / shape.closesAt)
            val gain = keptLessCrossings(body, wedge(listOf(first, shape.corner, second)), names, beside, tolerance, work)
            kept = Gain(body, names, tolerance, gain)
            return gain
        }

        /**
         * The wedge beyond the chamfer as it will be, cut away: in one Boolean, which also says what it took, lump by
         * lump. A lump that holds no piece of the chamfer lay under another stretch of the edge it was cut from.
         */
        fun pushed(): Body {
            standing()?.let { (piece, boss) ->
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "${boss.name} stands on the chamfer ${piece.name}: pushing a chamfer in under what stands on it is not built yet",
                    at = listOf(boss.bounds.center),
                    faces = listOf(piece.name, boss.name),
                )
            }
            val (newFirst, newSecond) = shape.rails(scale)
            val toAxis = shape.sweep is Sweep.Around && minOf(newFirst.x, newSecond.x) <= fine.linear
            if (toAxis) nothingLeft(if (newFirst.x <= newSecond.x) shape.firsts else shape.seconds)
            val wedge = wedge(endedAtFeet(listOf(newFirst, beyond(newFirst, newSecond), newSecond)))
            val (made, taken) = work.cutSeeingTaken(body, wedge, tolerance)
            taken.firstOrNull { lump -> lump.faces.none { face -> face.origins.any { it in names } } }?.let { stray ->
                val faces = stray.faces.flatMap { it.origins }.filter { name -> body.facesCalled(name).isNotEmpty() }.distinct()
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "the edge the chamfer was cut from goes on without it beside ${faces.joinToString()}: " +
                        "pushing in a chamfer that covers only part of its edge is not built yet",
                    at = listOf(stray.bounds.center),
                    faces = faces + names,
                )
            }
            val cut = finished(made)
            val (pastFirst, pastSecond) = shape.past.value
            listOf(shape.firsts to pastFirst, shape.seconds to pastSecond).firstOrNull { (side, past) ->
                past == null && cut.faces.none { face -> side.any { it.name in face.origins } }
            }?.let { nothingLeft(it.first) }
            return cut
        }

        /** [outline] cut off at the face that stands past the end of either side ([PastSide]). */
        private fun endedAtFeet(outline: List<Vec2>): List<Vec2> =
            shape.past.value.toList().mapNotNull { it?.foot }.fold(outline) { left, foot ->
                val off = { p: Vec2 -> (p - foot.point) cross foot.direction }
                val inside = off(shape.corner)
                val within = { p: Vec2 -> off(p) * inside > 0.0 || abs(off(p)) <= fine.linear }
                left.indices.flatMap { i ->
                    val a = left[i]
                    val b = left[(i + 1) % left.size]
                    val share = off(a) / (off(a) - off(b))
                    listOfNotNull(a.takeIf { within(a) }, (a + (b - a) * share).takeIf { within(a) != within(b) })
                }
            }

        private fun nothingLeft(side: List<Face>): Nothing = fail(
            FailureKind.INVALID_INPUT,
            "pushed in this far the chamfer leaves nothing of ${side.first().name}",
            at = listOf(side.first().bounds.center),
            faces = names.toList() + side.map { it.name },
            remedy = "push it in less far",
        )

        /** A face that stands on a piece of the chamfer, meeting it in an inside corner, with the piece. */
        private fun standing(): Pair<Face, Face>? {
            val neighbours = facesOfEdges(body)
            return shape.pieces.firstNotNullOfOrNull { piece ->
                acrossOf(piece, neighbours)
                    .firstOrNull { (coedge, other) -> other.name !in names && meetingOf(piece, coedge, other) == Meeting.INSIDE }
                    ?.let { piece to it.second }
            }
        }

        /**
         * A point of the drawing beyond the corner, outside both sides, to close the cut wedge through: its faces
         * then pass out through the sides and none lies on one. Towards the axis it stops half way there.
         */
        private fun beyond(first: Vec2, second: Vec2): Vec2 {
            val between = shape.toFirst * (1.0 / shape.toFirst.length) + shape.toSecond * (1.0 / shape.toSecond.length)
            val out = between * (-1.0 / between.length)
            val reach = maxOf(first.distanceTo(shape.corner), second.distanceTo(shape.corner)) * HALF
            val inward = if (shape.sweep is Sweep.Around && out.x < 0.0) shape.corner.x * HALF / -out.x else reach
            return shape.corner + out * minOf(reach, inward)
        }

        /** The solid [outline] sweeps, its faces on the chamfer's moved surface and on its sides' named for those roles and given the sides' surfaces. */
        private fun wedge(outline: List<Vec2>): Body {
            val swept = shape.sweep.solid(outline, span(outline), tag(OPEN).value, fine)
            val feet = shape.past.value.toList().mapNotNull { past -> past?.surface?.let { it to PAST } }
            val roles = listOf(movedSurface to NEW, shape.firsts.first().surface to FIRST, shape.seconds.first().surface to SECOND) + feet
            val cap = { face: Face -> CAPS.firstOrNull { ends != null && face.name.value.endsWith(it) } }
            val open = swept.faces.map { Face(it.surface, it.forward, it.loops, cap(it)?.let(tag) ?: tag(OPEN)) }
            return roles.fold(Body(open)) { made, (surface, role) ->
                Body(
                    made.faces.map { face ->
                        val open = face.name == tag(OPEN)
                        val lying = if (open) Body(listOf(face)).onSurface(surface, tag(role), fine).faces.single() else face
                        // The chamfer's new face lies on no surface of the body: it keeps the surface it was swept on.
                        if (role == NEW && lying !== face) Face(face.surface, face.forward, face.loops, tag(role)) else lying
                    },
                )
            }
        }

        /** How far along its edge a straight chamfer's wedge runs: its pieces' length, and past each end as far as the faces there lean. */
        private fun span(outline: List<Vec2>): ClosedFloatingPointRange<Double> {
            ends?.let { return it }
            val sweep = shape.sweep as? Sweep.Along ?: return 0.0..TWO_PI
            val stations = shape.pieces.flatMap { piece ->
                piece.edges.flatMap { listOf(it.startVertex, it.endVertex) }
            }.map { sweep.station(it.position) }
            val across = outline.maxOf { a -> outline.maxOf { b -> a.distanceTo(b) } }
            val pad = maxOf(fine.linear * PAD, across * PAD_SHARE)
            val neighbours = facesOfEdges(body)
            val reach = { end: Double, way: Double ->
                val there = shape.pieces.flatMap { piece -> acrossOf(piece, neighbours) }.filter { (coedge, other) ->
                    other !in shape.pieces && other.name !in beside &&
                        listOf(coedge.startVertex, coedge.endVertex).any { abs(sweep.station(it.position) - end) <= fine.linear * NEAR }
                }.map { it.second }.distinct()
                val leans = there.map { face ->
                    val plane = face.surface as? Plane
                    val along = plane?.let { it.frame.z dot sweep.frame.z } ?: 0.0
                    if (plane == null || abs(along) <= LEANING) {
                        across * 2
                    } else {
                        outline.maxOf { p ->
                            (((plane.frame.origin - sweep.place(p)) dot plane.frame.z) / along - end) * way
                        }.coerceAtLeast(0.0)
                    }
                }
                (leans.maxOrNull() ?: (across * 2)) + pad
            }
            return (stations.min() - reach(stations.min(), -1.0))..(stations.max() + reach(stations.max(), 1.0))
        }

        /**
         * [made] with its faces named: the body's own keep their names, each where one face is left of it, a side of
         * the wedge that has become one face with a face of the body takes that face's name, and the chamfer's new
         * faces take the names of the pieces they lie over. A face of the wedge that should lie within the body or in
         * the open, and shows, says that something stands where the wedge was to pass.
         */
        private fun finished(made: Body): Body {
            val own = body.faces.mapTo(LinkedHashSet()) { it.name }
            val answering = made.faces.flatMap { face -> face.origins.filter { it in own } }.groupingBy { it }.eachCount()
            val renamed = made.faces.map { face ->
                val from = face.origins.filter { it in own }
                val whole = from.singleOrNull()?.takeIf { answering[it] == 1 }
                val split = from.any { face.name.value.startsWith(it.value) }
                when {
                    face.name in own || from.isEmpty() -> face
                    // All that is left of a face of the body, cut and joined again on the way, is that face.
                    whole != null -> Face(face.surface, face.forward, face.loops, whole, face.origins)
                    split -> face
                    else -> Face(face.surface, face.forward, face.loops, from.min(), face.origins)
                }
            }
            renamed.firstOrNull { face -> face.origins.none { it in own } && tag(OPEN) in face.origins }?.let { shows ->
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "something stands where the chamfer ${picked.name} is to be cut again: a move through what stands beside a chamfer is not built yet",
                    at = listOf(shows.bounds.center),
                    faces = names.toList(),
                )
            }
            val fresh = renamed.filter { face -> face.origins.none { it in own } && tag(NEW) in face.origins }
            val named = named(fresh)
            return Body(renamed.map { named[it] ?: it })
        }

        /**
         * The chamfer's new faces under the names of the pieces they lie over: one face over a piece takes its name,
         * and more than one are numbered after the first, in order of where they lie. A piece with no face of its own
         * left is answered for by the first face.
         */
        private fun named(fresh: List<Face>): Map<Face, Face> {
            val over = fresh.associateWith { face ->
                val feet = face.interiorPoints().take(FEET).map { picked.surface.point(picked.surface.parameters(it)) }
                val hits = shape.pieces.associateWith { piece ->
                    feet.count { piece.locate(it, fine) != Containment.OUTSIDE }
                }.filterValues {
                    it >
                        0
                }
                hits.entries.sortedWith(compareBy({ -it.value }, { it.key.name })).firstOrNull()?.key
                    ?: shape.pieces.minBy { it.bounds.center.distanceTo(face.bounds.center) }
            }
            val placed = compareBy<Face>({ it.bounds.minX }, { it.bounds.minY }, { it.bounds.minZ })
            val renamed = fresh.groupBy { over.getValue(it) }.flatMap { (piece, faces) ->
                faces.sortedWith(placed).mapIndexed { index, face ->
                    val name = if (index == 0) piece.name else FaceName("${piece.name}#$index")
                    face to Face(face.surface, face.forward, face.loops, name, setOf(name))
                }
            }
            val gone = names - over.values.mapTo(LinkedHashSet()) { it.name }
            val first = renamed.minByOrNull { it.second.name } ?: return emptyMap()
            return renamed.associate { (face, named) ->
                face to
                    if (face === first.first) Face(named.surface, named.forward, named.loops, named.name, named.origins + gone) else named
            }
        }
    }

    /** How near, as a cosine, two normals are where their faces face the same way. */
    private const val SAME_WAY = 0.5

    /** How near, as a sine, two directions are where they are one. */
    private const val SAME_LINE = 1e-9

    /** How many tolerances from an end of the chamfer's section its rails lie, and the least a chamfer measures. */
    private const val NEAR = 8.0

    /** How much further than its rail a side reaches where it has anything beyond it, as a share. */
    private const val BEYOND = 1e-9

    /** How finely a chamfer's limit is found, in millimetres: a micrometre. */
    private const val RESOLUTION = 1e-3

    /** Into how many steps each edge of a side is cut to find how far the side reaches. */
    private const val EDGE_SAMPLES = 8

    /** How far past its end a straight wedge runs into the open, in tolerances and as a share of its section. */
    private const val PAD = 1e4
    private const val PAD_SHARE = 0.05

    /** How nearly along the edge, as a cosine, a face at a chamfer's end may lie before its lean is not reckoned. */
    private const val LEANING = 1e-6

    /** At how many points a new face is asked which piece it lies over. */
    private const val FEET = 8

    private const val HALF = 0.5

    /** How far under the chamfer an added wedge starts, in tolerances and as a share of the chamfer's size. */
    private const val UNDER = 64.0
    private const val UNDER_SHARE = 0.02

    /** What a wedge's faces are named after, beside the chamfer's face, and their roles. */
    private const val MARK = "~chamfer."
    private const val OPEN = "open"
    private const val NEW = "new"
    private const val FIRST = "first"
    private const val SECOND = "second"
    private const val PAST = "past"

    /** What the ends of a swept solid are named, a straight one's and a turned one's. */
    private val CAPS = listOf("bottom", "top", "start", "end")
}
