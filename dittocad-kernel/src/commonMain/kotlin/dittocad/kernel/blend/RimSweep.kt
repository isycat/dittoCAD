package dittocad.kernel.blend

import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.construct.PathPiece
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.math.abs

/**
 * Blends round a whole rim cut away by one cutter: where the chosen edges are whole loops of faces of [body], each a
 * smooth run of lines and arcs, as a flat face's rim round rounded uprights, the blend's section is carried once round
 * the loop, straight along its lines and turned about each arc's axis ([Solids.sweep]). The cutter has no ends, so no
 * cut stops at a corner: where an arc is as tight as the blend is wide its section reaches the arc's axis, a fillet's
 * ball touches the flat face at one point there, and cutters that ended on the planes through that point, one for each
 * edge, failed at some sizes and not at others.
 */
internal class RimSweep(private val body: Body, wedges: List<Wedge>, private val name: String, private val tolerance: Tolerance) {
    private val chosen: Map<Edge, Wedge> = wedges.associateBy { it.edge }

    /**
     * The chosen edges as whole loops, each as its face runs round it; null unless every chosen edge lies on one such
     * loop that a section can be carried round.
     */
    fun loops(): List<List<Coedge>>? {
        val taken = LinkedHashSet<Edge>(chosen.size)
        val candidateFaces = LinkedHashSet<Face>()
        for (edge in chosen.keys) candidateFaces.addAll(body.facesOn(edge))
        val whole = candidateFaces.sortedWith(body.inBodyOrder)
            .flatMap { it.loops }
            .map(Loop::coedges)
            .filter { uses -> uses.all { it.edge in chosen } }
        val loops = whole.filter { uses -> uses.none { it.edge in taken } && taken.addAll(uses.map { it.edge }) }
        return loops.takeIf { taken.size == chosen.size && it.all(::carries) }
    }

    /**
     * Whether one section runs round the loop [uses]: its pieces are lines and arcs, a line among them, each running
     * on smoothly into the next; each blend stands out of the body and has the first's shape; and no arc is tighter than
     * the blend is wide, where the section would reach across its axis.
     */
    private fun carries(uses: List<Coedge>): Boolean {
        val wedges = uses.map { chosen.getValue(it.edge) }
        val first = wedges.first()
        val alike = wedges.all { wedge -> !wedge.concave && abs(wedge.size - first.size) <= tolerance.linear && sameShape(wedge, first) }
        val curves = uses.all { use ->
            when (val curve = use.edge.curve) {
                is Line -> true
                is Circle -> !use.edge.isClosed && curve.radius >= first.size - tolerance.linear
                else -> false
            }
        }
        val smooth = uses.indices.all { index ->
            (heading(uses[index], atEnd = true) - heading(uses[(index + 1) % uses.size], atEnd = false)).length <= JOINED
        }
        return alike && curves && smooth && uses.any { it.edge.curve is Line }
    }

    /** Whether [wedge]'s section is [other]'s: its contacts as far from its edge, and at the same angle. */
    private fun sameShape(wedge: Wedge, other: Wedge): Boolean {
        val arms = { w: Wedge -> listOf(w.onFirst - w.start, w.onSecond - w.start) }
        val (a, b) = arms(wedge) to arms(other)
        return abs((a[0] dot a[1]) - (b[0] dot b[1])) <= tolerance.linear &&
            abs(a[0].length * a[1].length - b[0].length * b[1].length) <= tolerance.linear
    }

    /** The way [use] runs where it ends, or where it starts. */
    private fun heading(use: Coedge, atEnd: Boolean): Vec3 {
        val at = if (atEnd == use.forward) use.edge.end else use.edge.start
        return use.edge.curve.derivative(at).normalized() * if (use.forward) 1.0 else -1.0
    }

    /** The cutter for the loop [uses]: the section of its blends carried once round it, each blend's face under its name. */
    fun cutter(uses: List<Coedge>): Body {
        val from = uses.indexOfFirst { it.edge.curve is Line }
        val round = uses.drop(from) + uses.take(from)
        val wedge = chosen.getValue(round.first().edge)
        val frame = Frame.fromZ(round.first().startVertex.position, heading(round.first(), atEnd = false), wedge.onFirst - wedge.start)
        val path = SweepPath(
            round.first().startVertex.position,
            round.map { use ->
                when (val curve = use.edge.curve) {
                    is Circle -> PathPiece.ArcTo(use.endVertex.position, curve.frame.origin, curve.frame.z * if (use.forward) 1.0 else -1.0)
                    else -> PathPiece.LineTo(use.endVertex.position)
                }
            },
        )
        val swept = when (val made = Solids.sweep(section(wedge, frame), frame, path, "$name.$RIM", tolerance)) {
            is Outcome.Done -> made.value
            is Outcome.Failed -> throw FailureException(made.failure)
        }
        val renamed = renameLegs(swept, round)
        // Where a blend's two strips were joined, the edge either end of them is left in two pieces: each is made one.
        return Body(Simplifier(tolerance).run(renamed))
    }

    /**
     * [cutter]'s faces with every leg's blend faces renamed in a single pass, joining two-strip legs where a ball's
     * cap and band sit side by side.
     */
    private fun renameLegs(cutter: Body, round: List<Coedge>): List<Face> {
        val middles = round.map { use ->
            val w = chosen.getValue(use.edge)
            w.centre?.let { it + (w.start - it).normalized() * w.size } ?: ((w.onFirst + w.onSecond) / 2.0)
        }
        val byLeg = LinkedHashMap<Int, ArrayList<Face>>()
        val out = ArrayList<Face>(cutter.faces.size)
        for (face in cutter.faces) {
            val leg = legNumber(face.name.value)
            if (leg != null && leg in round.indices && abs(face.surface.signedDistance(middles[leg])) <= tolerance.linear) {
                byLeg.getOrPut(leg) { ArrayList(2) }.add(face)
            } else {
                out.add(face)
            }
        }
        for (leg in round.indices) {
            val made = byLeg[leg] ?: continue
            val wedge = chosen.getValue(round[leg].edge)
            val blend = FaceName(listOf(wedge.first.name.value, wedge.second.name.value).sorted().joinToString("|", "$name[", "]"))
            val joinedFaces = if (made.size == 2) listOf(joined(made, wedge)) else made
            for (face in joinedFaces) out.add(Face(face.surface, face.forward, face.loops, blend))
        }
        return out
    }

    private fun legNumber(faceName: String): Int? {
        val idx = faceName.lastIndexOf(".leg")
        if (idx < 0) return null
        return faceName.substring(idx + LEG_PREFIX_LEN).toIntOrNull()
    }

    /**
     * The two [faces] of one blend that share one edge as one face, their loops joined where that edge was. A ball's
     * two, a cap and a band each read about its own axis, are read as one about an axis that leaves its poles and its
     * seam off the face.
     */
    private fun joined(faces: List<Face>, wedge: Wedge): Face {
        val (one, other) = faces
        val shared = one.edges.single { it in other.edges }
        val round = { face: Face ->
            val loop = face.loops.single().coedges
            val at = loop.indexOfFirst { it.edge === shared }
            loop.drop(at + 1) + loop.take(at)
        }
        val surface = if (one.surface is Sphere) ballAbout(checkNotNull(wedge.centre), wedge.edge, wedge.size) else one.surface
        return Face(surface, one.forward, listOf(Loop(round(one) + round(other))), one.name)
    }

    /**
     * The section of [wedge] drawn in [frame]'s xy plane: from one contact out beyond the edge, back to the other, and
     * closed by the blend's own line or arc.
     */
    private fun section(wedge: Wedge, frame: Frame): Profile {
        val flat = { p: Vec3 -> (p - wedge.start).let { Vec2(it dot frame.x, it dot frame.y) } }
        val (one, other, outside) = Triple(flat(wedge.onFirst), flat(wedge.onSecond), flat(wedge.outside))
        val turn = { a: Vec2, b: Vec2 -> a.x * b.y - a.y * b.x }
        val (first, last) = if (turn(outside - one, other - one) > 0.0) one to other else other to one
        val closing = wedge.centre?.let(flat)?.let { centre -> Segment.ArcTo(first, centre, turn(last - centre, first - centre) > 0.0) }
            ?: Segment.LineTo(first)
        return Profile(ProfileLoop.Path(first, listOf(Segment.LineTo(outside), Segment.LineTo(last), closing)))
    }

    private companion object {
        /** What a rim's cutter is named after, beside the blend. */
        const val RIM = "rim"

        /** How nearly two pieces of a loop run the same way where they meet, to run on smoothly. */
        const val JOINED = 1e-6
    }
}

private val LEG_PREFIX_LEN = ".leg".length
