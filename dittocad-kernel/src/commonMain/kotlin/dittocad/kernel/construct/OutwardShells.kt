package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.furthestOff
import dittocad.kernel.topology.over
import dittocad.kernel.topology.transformed

/** Shells whose walls grow outward from a body, the body their hollow; the walls of [Shells] go inward. */
object OutwardShells {
    /**
     * The walls [thickness] thick grown outward round [body], which is cut from them as their hollow: every face moved
     * out by the thickness, the faces round each meeting anew, but the flat faces among [open], which stay where they
     * are so the hollow opens through them flush with the walls' ends, and the curved ones, which move in so the hollow
     * reaches out through them. The body's own faces are the hollow's; the walls' outside is named after [name] and the
     * faces it lies over.
     */
    fun shell(body: Body, thickness: Double, open: Set<FaceName>, name: String, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf {
            if (thickness <= tolerance.linear) {
                fail(FailureKind.INVALID_INPUT, "a shell's walls need a thickness", remedy = "give the walls a thickness")
            }
            val missing = open - body.faces.map { it.name }.toSet()
            if (missing.isNotEmpty()) {
                fail(FailureKind.INVALID_INPUT, "the faces ${missing.joinToString()} to open are not faces of the body")
            }
            val fit = tolerance.over(body)
            val walls = LeaningWalls(body, thickness, fit)
            val flatFaces = body.facesCalledAny(open).filter { it.surface is Plane }
            val straight = flatFaces.filter(walls::smooth)
            val carried = straight.map { it.name }.toSet()
            val stays = flatFaces.map { it.name }.toSet() - carried
            val move = OffsetMove(
                { face ->
                    when (face.name) {
                        in stays -> 0.0
                        in carried -> thickness
                        in open -> -thickness
                        else -> thickness
                    }
                },
                tolerance,
                true,
            )
            val rename = { face: FaceName -> FaceName("$name.${face.value}") }
            val outside = OutwardVanishing(thickness, fit).hollow(body, open) { from ->
                Resurfacing(from, move, tolerance, rename).result()
            }
            val base = cutInner(outside, body, open.isEmpty(), fit)
            val opened = openStraight(base, straight, thickness, name, fit)
            if (open.isNotEmpty() && !BodyCheck.soundSince(opened, listOf(body), fit)) {
                fail(FailureKind.INVALID_RESULT, "the outward shell could not be made sound")
            }
            opened
        }

    private fun cutInner(outside: Body, body: Body, closed: Boolean, fit: Tolerance): Body {
        if (closed) {
            val clear = outside.faces.none { of -> body.facesMeeting(of.bounds, fit.linear).isNotEmpty() }
            if (clear) {
                val innerFaces = body.faces.map { f -> Face(f.surface, !f.forward, f.loops.map(Loop::reversed), f.name, f.origins) }
                val direct = carriedBody(outside, emptyMap(), innerFaces)
                if (BodyCheck.soundSince(direct, listOf(body), fit)) return direct
            }
        }
        return Booleans.subtract(outside, body, fit).orFail()
    }

    private fun openStraight(start: Body, straight: List<Face>, thickness: Double, name: String, fit: Tolerance): Body {
        val padFactor = 4.0
        val pad = fit.linear * padFactor
        return straight.fold(start) { cut, face ->
            val plane = face.surface as Plane
            val normal = face.normalAt(plane.frame.origin)
            val shifted = Body(listOf(face)).transformed(Transform.translation(-normal * pad)).faces.single()
            val prism = Prisms.of(shifted, thickness + pad * 2.0, "$name.${face.name.value}.opening", fit).orFail()
            Booleans.subtract(cut, prism, fit).orFail()
        }
    }
}

private class OutwardVanishing(private val thickness: Double, private val fit: Tolerance) {
    fun hollow(body: Body, open: Set<FaceName>, build: (Body) -> Body): Body {
        val first = outcomeOf { build(body) }
        val refused = (first as? Outcome.Failed)?.failure ?: return (first as Outcome.Done).value
        return without(body, emptyList(), refused, open, build) ?: throw FailureException(refused)
    }

    private tailrec fun without(body: Body, gone: List<Face>, refused: Failure, open: Set<FaceName>, build: (Body) -> Body): Body? {
        val vanishing = vanishingFrom(body, refused, open)
        val taken = vanishing.takeIf { it.isNotEmpty() }
            ?.let { Heals.deleteFaces(body, it.map(Face::name).toSet(), fit).orNull() }
            ?.takeIf { !it.isEmpty && BodyCheck.findings(it, fit).isEmpty() }
            ?: return null
        val all = gone + vanishing
        return when (val tried = outcomeOf { build(taken) }) {
            is Outcome.Done -> tried.value.takeIf { out -> all.filter { it.surface is Plane }.all { boundsOut(it, out) } }
            is Outcome.Failed -> without(taken, all, tried.failure, open, build)
        }
    }

    private fun vanishingFrom(body: Body, refused: Failure, open: Set<FaceName>): List<Face> {
        val markers = listOf(
            "the offsets of the faces round a corner do not meet",
            "an offset that closes faces up",
            "a move of one face that closes a curved face up",
            "a move that closes up a face",
        )
        if (markers.none { refused.message.contains(it) }) return emptyList()
        val cornerFaces = atCorners(body, refused)
        val candidates = (cornerFaces + body.facesCalledAny(refused.faces.toSet())).distinct().filter { it.name !in open }
        return candidates.filter { isCollapsedConcave(it) || (it in cornerFaces && isSmallFlat(it)) }
    }

    private fun atCorners(body: Body, refused: Failure): List<Face> {
        val facesAt = facesAtVertices(body)
        return refused.at.flatMap { at ->
            facesAt.filterKeys { it.position.distanceTo(at) <= fit.linear }.values.flatten()
        }.distinct()
    }

    private fun isCollapsedConcave(face: Face): Boolean {
        val radius = when (val surface = face.surface) {
            is Cylinder -> surface.radius
            is Sphere -> surface.radius
            is Torus -> surface.minor
            else -> return false
        }
        return !face.forward && radius <= thickness + fit.linear
    }

    private fun isSmallFlat(face: Face): Boolean = face.surface is Plane && face.bounds.size.length <= 2.0 * thickness

    private fun boundsOut(face: Face, outside: Body): Boolean {
        val plane = face.surface as Plane
        val outward = face.normalAt(plane.frame.origin)
        val moved = plane.frame.origin + outward * thickness
        val out = { p: Vec3 -> (p - moved) dot outward }
        val reach = outside.edges.maxOfOrNull { edge ->
            val ts = List(OffsetMove.EDGE_SAMPLES + 1) { edge.start + (edge.end - edge.start) * it / OffsetMove.EDGE_SAMPLES }
            furthestOff(ts) { out(edge.curve.point(it)) }
        } ?: return false
        return reach <= fit.linear
    }
}
