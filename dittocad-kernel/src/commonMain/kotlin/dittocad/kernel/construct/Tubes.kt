package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * A round bar of [radius] bent along a path of lines and arcs in one plane, as a wire is: the plane through [origin]
 * spanned by [x] and [y], its normal [x] cross [y], and the path in it from [start], each piece's ends and centres in
 * the plane's own x and y. A circle of [radius] square to the path at its start, carried along it, makes the bar.
 */
class TubePath(val origin: Vec3, val x: Vec3, val y: Vec3, val radius: Double, val start: Vec2, val segments: List<Segment>) {
    val normal: Vec3 get() = x cross y

    /** Where [p], in the plane's x and y, lies in the model. */
    fun place(p: Vec2): Vec3 = origin + x * p.x + y * p.y

    /** The way the path runs from its start, in the model. */
    val startWay: Vec3
        get() = when (val first = segments.first()) {
            is Segment.ArcTo -> (start - first.centre).let { out ->
                if (first.counterclockwise) Vec2(-out.y, out.x) else Vec2(out.y, -out.x)
            }
            else -> first.end - start
        }.let { (x * it.x + y * it.y).normalized() }
}

/** Finds where a solid is a round bar bent along lines and arcs in one plane, and the path it runs along. */
object Tubes {
    /**
     * [body]'s path, where its faces are two flat ends and between them cylinders and rings (tori) of one cross-section
     * radius, each cylinder's axis a straight run of the path and each ring's middle circle a bend of it, the runs and
     * bends meeting end to end in one plane; refused otherwise. [tolerance] is widened to how loosely the body's edges
     * lie. Whether the bar so found is the body is for whoever makes it again to check.
     */
    fun of(body: Body, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<TubePath> = outcomeOf {
        val linear = maxOf(tolerance.linear, body.fit * TurnedSections.LOOSENESS)
        val (ends, round) = body.faces.partition { it.surface is Plane }
        val bent = round.isNotEmpty() && round.all { it.surface is Cylinder || it.surface is Torus }
        if (ends.size != 2 || !bent) {
            notABar("its faces are not two flat ends with cylinders and rings between them")
        }
        val radius = round.first().surface.let { (it as? Cylinder)?.radius ?: (it as Torus).minor }
        if (round.any { abs(((it.surface as? Cylinder)?.radius ?: (it.surface as Torus).minor) - radius) > linear }) {
            notABar("its cylinders and rings are not all of one thickness")
        }
        val pieces = uniquePieces(round.map { pieceOf(it, linear) }, linear)
        val normal = normalOf(pieces, linear, sizeOf(body))
        val chain = chained(pieces, linear)
        pathOf(chain, normal, radius, linear)
    }

    private fun notABar(why: String): Nothing = fail(FailureKind.INVALID_INPUT, "not a bar bent along lines and arcs: $why")

    /** A run of the path, from [from] to [to]: straight, or about [centre] right-handed about [axis] where it bends. */
    private class Piece(val from: Vec3, val to: Vec3, val centre: Vec3? = null, val axis: Vec3? = null) {
        fun sameAs(other: Piece, linear: Double): Boolean = (from.distanceTo(other.from) <= linear && to.distanceTo(other.to) <= linear) ||
            (from.distanceTo(other.to) <= linear && to.distanceTo(other.from) <= linear)

        fun reversed(): Piece = Piece(to, from, centre, axis?.let { it * -1.0 })
    }

    /** The run of the path [face] wraps: as far along its cylinder's axis, or round its ring's middle circle, as it reaches. */
    private fun pieceOf(face: Face, linear: Double): Piece {
        val samples = face.edges.flatMap { edge ->
            (0..SAMPLES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / SAMPLES) }
        }
        if (samples.isEmpty()) notABar("a face of it has no edges")
        return when (val surface = face.surface) {
            is Cylinder -> {
                val frame = surface.frame
                val along = samples.map { (it - frame.origin) dot frame.z }
                Piece(frame.origin + frame.z * along.min(), frame.origin + frame.z * along.max())
            }
            is Torus -> {
                val frame = surface.frame
                val angles = samples.map { atan2((it - frame.origin) dot frame.y, (it - frame.origin) dot frame.x) }.sorted()
                // The face covers all the turn but the widest gap between the angles its edges reach.
                val gaps = angles.indices.map { i ->
                    val next = if (i + 1 < angles.size) angles[i + 1] else angles.first() + TWO_PI
                    next - angles[i]
                }
                val widest = gaps.indices.maxBy { gaps[it] }
                if (gaps[widest] <= linear / surface.major) notABar("a ring of it goes all the way round")
                val first = angles[(widest + 1) % angles.size]
                val last = angles[widest]
                val at = { a: Double -> frame.origin + (frame.x * cos(a) + frame.y * sin(a)) * surface.major }
                Piece(at(first), at(last), frame.origin, frame.z)
            }
            else -> notABar("a face of it is neither a cylinder nor a ring")
        }
    }

    /** The plane the pieces lie in, by its normal: every ring's axis, square to every straight run. */
    private fun normalOf(pieces: List<Piece>, linear: Double, size: Double): Vec3 {
        val angular = linear / size
        val straight = pieces.filter { it.axis == null }.map { (it.to - it.from).normalized() }
        val normal = pieces.firstNotNullOfOrNull { it.axis }
            ?: straight.firstNotNullOfOrNull { a -> straight.map { a cross it }.firstOrNull { it.length > angular }?.normalized() }
            ?: notABar("it runs straight")
        val origin = pieces.first().from
        val flat = pieces.all { piece ->
            listOf(piece.from, piece.to).all { abs((it - origin) dot normal) <= linear } &&
                (
                    piece.axis?.let { abs(abs(it dot normal) - 1.0) <= angular }
                        ?: (abs((piece.to - piece.from).normalized() dot normal) <= angular)
                    )
        }
        if (!flat) notABar("its runs and bends do not lie in one plane")
        return normal
    }

    private fun uniquePieces(raw: List<Piece>, linear: Double): List<Piece> {
        val kept = ArrayList<Piece>(raw.size)
        val grid = PointGrid(linear)
        for (piece in raw) {
            val duplicate = grid.near(piece.from).any { kept[it].sameAs(piece, linear) }
            if (!duplicate) {
                val index = kept.size
                kept += piece
                grid.add(piece.from, index)
                grid.add(piece.to, index)
            }
        }
        return kept
    }

    /** The pieces one after another, end to end, from a loose end; refused where they do not run as one path. */
    private fun chained(pieces: List<Piece>, linear: Double): List<Piece> {
        val ends = pieces.flatMap { listOf(it.from, it.to) }
        val endGrid = PointGrid(linear).also { grid -> ends.forEachIndexed { i, p -> grid.add(p, i) } }
        val loose = ends.filter { end -> endGrid.near(end).count { ends[it].distanceTo(end) <= linear } == 1 }
        if (loose.size != 2) notABar("its runs and bends do not meet end to end from one end to the other")
        val pieceGrid = PointGrid(linear).also { grid ->
            pieces.forEachIndexed { i, p ->
                grid.add(p.from, i)
                grid.add(p.to, i)
            }
        }
        val used = BooleanArray(pieces.size)
        val walked = ArrayList<Piece>(pieces.size)
        var at = loose.first()
        repeat(pieces.size) {
            val nextIndex = pieceGrid.near(at)
                .filter { !used[it] && (pieces[it].from.distanceTo(at) <= linear || pieces[it].to.distanceTo(at) <= linear) }
                .minOrNull()
                ?: notABar("its runs and bends do not meet end to end from one end to the other")
            used[nextIndex] = true
            val next = pieces[nextIndex]
            walked += if (next.from.distanceTo(at) <= linear) next else next.reversed()
            at = walked.last().to
        }
        return walked
    }

    // 3D grid of cell width 2 * linear so any point within linear lies in the same or an adjacent cell.
    private class PointGrid(private val linear: Double) {
        private val cell = if (linear > 0.0) 2.0 * linear else 0.0
        private val exact = LinkedHashMap<Vec3, MutableList<Int>>()
        private val buckets = LinkedHashMap<Triple<Long, Long, Long>, MutableList<Int>>()

        fun add(point: Vec3, index: Int) {
            if (cell == 0.0) {
                exact.getOrPut(point) { ArrayList(2) } += index
            } else {
                buckets.getOrPut(cellOf(point)) { ArrayList(2) } += index
            }
        }

        fun near(point: Vec3): List<Int> {
            if (cell == 0.0) return exact[point].orEmpty()
            val (cx, cy, cz) = cellOf(point)
            val hits = ArrayList<Int>()
            for ((dx, dy, dz) in AROUND) {
                buckets[Triple(cx + dx, cy + dy, cz + dz)]?.let(hits::addAll)
            }
            return hits
        }

        private fun cellOf(p: Vec3): Triple<Long, Long, Long> =
            Triple(floor(p.x / cell).toLong(), floor(p.y / cell).toLong(), floor(p.z / cell).toLong())
    }

    private val AROUND = (-1..1).flatMap { dx -> (-1..1).flatMap { dy -> (-1..1).map { dz -> Triple(dx, dy, dz) } } }

    /** [chain] in the plane square to [normal]: from the model's origin as it lies on the plane, along its plainest axis. */
    private fun pathOf(chain: List<Piece>, normal: Vec3, radius: Double, linear: Double): TubePath {
        val origin = normal * (chain.first().from dot normal)
        val x = squareTo(normal, listOf(Vec3.X, Vec3.Y, Vec3.Z))
        val y = normal cross x
        val flat = { p: Vec3 -> (p - origin).let { Vec2(it dot x, it dot y) } }
        val segments = chain.map { piece ->
            val end = flat(piece.to)
            when (val centre = piece.centre) {
                null -> Segment.LineTo(end)
                else -> Segment.ArcTo(end, flat(centre), checkNotNull(piece.axis) dot normal > 0.0)
            }
        }
        if (chain.zipWithNext().any { (a, b) -> a.to.distanceTo(b.from) > linear }) notABar("its runs and bends leave gaps")
        return TubePath(origin, x, y, radius, flat(chain.first().from), segments)
    }

    /** How many steps each edge of a face is read at to find how far the face reaches. */
    private const val SAMPLES = 8
}
