package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.boolean.withSplitEdgesJoined
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.chained

/** The roles of the faces a sweep makes; a face is named `<prefix>.<role>`. */
object SweepRoles {
    /** The profile where an open path starts, and where it ends. */
    const val START = "start"
    const val END = "end"

    /**
     * The side swept by piece [piece] of loop [loop] along leg [leg] of the path. A circle is two pieces, whose sides
     * along a leg are one face round it answering to both names.
     */
    fun side(loop: Int, piece: Int, leg: Int) = along(ExtrusionRoles.side(loop, piece), leg)

    internal fun along(side: String, leg: Int) = "$side.leg$leg"
}

/**
 * A profile drawn in [frame]'s xy plane carried along [course], square to it throughout. Each piece of the profile
 * sweeps one face along each leg, in closed form: planes and cylinders along a line, surfaces of revolution round an
 * arc. At a corner between two lines the faces either side end on its mitre. An open path is closed by the profile at
 * either end; a closed one has no ends.
 */
internal class PathSweep(
    private val frame: Frame,
    private val course: Course,
    private val prefix: String,
    private val tolerance: Tolerance,
) {
    private val legs = course.legs

    /** The profile's frame where each leg starts, and where an open path ends. */
    private val sections: List<Frame> =
        (legs.map(Leg::before) + listOfNotNull(legs.last().motion(1.0).takeUnless { course.closed })).map(frame::transformed)

    private val vertices = LinkedHashMap<Pair<Vec2, Int>, Vertex>()
    private val sectionEdges = LinkedHashMap<Pair<ProfilePiece, Int>, Edge>()
    private val rails = LinkedHashMap<Pair<Vec2, Int>, Edge>()

    fun build(profile: Profile): Body {
        val loops = profile.loops.mapIndexed { index, loop -> piecesOf(loop, index) }
        if (course.closed) requireReturned(loops.flatten())
        val circles = profile.loops.map { it is ProfileLoop.Round }
        val sides = legs.indices.flatMap { leg ->
            loops.zip(circles).flatMap { (pieces, circle) ->
                pieces.mapNotNull { side(it, leg) }.let { faces ->
                    if (circle && faces.size > 1 &&
                        oneRound(faces)
                    ) {
                        listOf(joined(faces))
                    } else {
                        faces
                    }
                }
            }
        }
        val caps = if (course.closed) {
            emptyList()
        } else {
            listOf(cap(loops, 0, !course.ahead, SweepRoles.START), cap(loops, legs.size, course.ahead, SweepRoles.END))
        }
        // A circle's arcs where it bounds one face round a leg are the circle.
        return Body(sides + caps).let { if (circles.any { it }) it.withSplitEdgesJoined(tolerance) else it }
    }

    /**
     * Whether [faces] lie on one round surface the whole circle sweeps: a cylinder, or a ring clear of its axis, not one
     * its tube reaches, which closes to a point there. A circle carried aslant sweeps a patch for each half.
     */
    private fun oneRound(faces: List<Face>): Boolean = faces.all { face ->
        when (val surface = face.surface) {
            is Cylinder -> true
            is Torus -> surface.major > surface.minor + tolerance.linear
            else -> false
        }
    }

    /**
     * The faces the arcs of a circle sweep along one leg, as one: the face round the leg the circle at each end of it
     * bounds, as a revolve's ring is. It answers to each arc's name.
     */
    private fun joined(faces: List<Face>): Face {
        val uses = faces.flatMap { face -> face.loops.flatMap(Loop::coedges) }
        val count = uses.groupingBy { it.edge }.eachCount()
        val first = faces.first()
        return Face(
            first.surface,
            first.forward,
            chained(
                uses.filter {
                    count.getValue(it.edge) == 1
                },
            ),
            first.name,
            faces.flatMapTo(LinkedHashSet()) { it.origins },
        )
    }

    private fun piecesOf(loop: ProfileLoop, index: Int): List<ProfilePiece> {
        val degenerate = when (loop) {
            is ProfileLoop.Round -> loop.radius <= tolerance.linear
            is ProfileLoop.Path -> loop.hasDegeneratePiece(tolerance.linear)
        }
        if (degenerate) {
            fail(FailureKind.INVALID_INPUT, "loop $index of the profile has a piece of zero length or an arc off its circle")
        }
        // Loops are normalised, so the material lies left of travel round each.
        return loop.asPath().pieces.flatMapIndexed { at, (from, segment) ->
            val arc = segment as? Segment.ArcTo
            val curve = (segment as? Segment.CurveTo)?.curve
            val name = ExtrusionRoles.side(index, at)
            val whole = ProfilePiece(from, segment.end, arc?.centre, arc?.counterclockwise ?: true, name, true, curve)
            // Split where any leg needs it, so every leg carries the same pieces.
            whole.split(legs.indices.flatMap { legs[it].splits(whole, sections[it], tolerance) })
        }
    }

    /** The leg that ends at station [at]; none where an open path starts. */
    private fun arriving(at: Int): Int? = if (course.closed) (at + legs.size - 1) % legs.size else (at - 1).takeIf { it >= 0 }

    /**
     * The station [points] of the profile first lay at where they lie at station [at]: a bend whose axis they lie on
     * leaves them where they were, so what they make there is what they made before it.
     */
    private fun home(points: List<Vec2>, at: Int, left: Int = legs.size): Int {
        val leg = arriving(at)?.takeIf { left > 0 } ?: return at
        return if (points.all { legs[leg].holds(sections[leg].place(it), tolerance) }) home(points, leg, left - 1) else at
    }

    /** A closed path brings every corner of the profile back to where it left, within what its legs may each be out by. */
    private fun requireReturned(pieces: List<ProfilePiece>) {
        val back = frame.transformed(course.whole)
        if (pieces.any { back.place(it.from).distanceTo(frame.place(it.from)) > tolerance.linear * legs.size }) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "sweeping along a closed path that brings its profile back turned is not built yet",
                listOf(frame.origin),
            )
        }
    }

    private fun station(index: Int) = index % sections.size

    /** A corner of the profile at a station: where it is drawn there, or run out along the leg onto the station's mitre. */
    private fun vertex(p: Vec2, at: Int): Vertex = home(listOf(p), station(at)).let { home ->
        vertices.getOrPut(p to home) {
            val section = sections[home]
            Vertex(section.place(p).let { square -> course.mitres[home]?.onto(square, section.z) ?: square })
        }
    }

    /** A piece of the profile where a leg starts or ends, shared by the faces either side of it: a line a bend holds is one edge. */
    private fun sectionEdge(piece: ProfilePiece, at: Int): Edge {
        val home = if (piece.centre == null && piece.curve == null) home(listOf(piece.from, piece.to), station(at)) else station(at)
        return sectionEdges.getOrPut(piece to home) {
            val (start, end) = vertex(piece.from, home) to vertex(piece.to, home)
            course.mitres[home]?.let { piece.edgeAcross(sections[home], it, start, end) } ?: piece.edgeIn(sections[home], start, end)
        }
    }

    /** What a corner of the profile runs along a leg, shared by the faces either side of it; nothing where the leg holds it. */
    private fun rail(p: Vec2, leg: Int): Edge? = if (legs[leg].holds(sections[leg].place(p), tolerance)) {
        null
    } else {
        rails.getOrPut(p to leg) { legs[leg].rail(vertex(p, leg), vertex(p, leg + 1), tolerance) }
    }

    /**
     * The face [piece] sweeps along leg [index], its outward normal pointing away from the profile's material; none
     * where it sweeps nothing.
     */
    private fun side(piece: ProfilePiece, index: Int): Face? {
        val surface = legs[index].surfaceOf(piece, sections[index], tolerance) ?: return null
        val halfway = frame.transformed(legs[index].motion(HALF))
        val middle = piece.midpoint
        val outward = piece.outwardAt(middle).let { halfway.x * it.x + halfway.y * it.y }
        val forward = (surface.normal(surface.parameters(halfway.place(middle))) dot outward) > 0.0
        val edges = listOfNotNull(sectionEdge(piece, index), rail(piece.to, index), sectionEdge(piece, index + 1), rail(piece.from, index))
        val name = FaceName("$prefix.${SweepRoles.along(piece.name, index)}")
        return Face(surface, forward, listOf(closedLoop(edges, surface, forward)), name)
    }

    /** The profile where the path starts or ends, on the section's plane, whose normal points out of the solid when [forward]. */
    private fun cap(loops: List<List<ProfilePiece>>, at: Int, forward: Boolean, role: String): Face {
        val plane = Plane(sections[at])
        val faceLoops = loops.mapIndexed { index, pieces ->
            closedLoop(pieces.map { sectionEdge(it, at) }, plane, if (index == 0) forward else !forward)
        }
        return Face(plane, forward, faceLoops, FaceName("$prefix.$role"))
    }

    private companion object {
        const val HALF = 0.5
    }
}
