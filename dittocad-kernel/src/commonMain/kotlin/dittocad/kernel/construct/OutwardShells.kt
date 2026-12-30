package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.furthestOff
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import dittocad.kernel.topology.transformed
import kotlin.math.hypot

/** Shells whose walls grow outward from a body, the body their hollow; the walls of [Shells] go inward. */
object OutwardShells {
    /**
     * The walls [thickness] thick grown outward round [body], which is cut from them as their hollow: every face moved
     * out by the thickness, the faces round each meeting anew, but the flat faces among [open], which stay where they
     * are so the hollow opens through them flush with the walls' ends, and the curved ones, which move in so the hollow
     * reaches out through them. The body's own faces are the hollow's; the walls' outside is named after [name] and the
     * faces it lies over.
     */
    fun shell(body: Body, thickness: Double, open: Set<FaceName>, name: String, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> {
        val valid = outcomeOf { checkInputs(body, thickness, open, tolerance) }
        if (valid is Outcome.Failed) return valid
        val tryDeMorganFirst = shouldTryDeMorganFirst(body, thickness, open)
        if (tryDeMorganFirst) {
            DeMorganShell.outward(body, thickness, open, name, tolerance)?.let { return Outcome.Done(it) }
        }
        val tried = directShell(body, thickness, open, name, tolerance)
        val fallback = if (tried is Outcome.Failed && tried.failure.kind != FailureKind.INVALID_INPUT) {
            closedOutsideOpened(body, thickness, open, name, tolerance)
                ?: if (!tryDeMorganFirst) DeMorganShell.outward(body, thickness, open, name, tolerance) else null
        } else {
            null
        }
        return fallback?.let { Outcome.Done(it) } ?: tried
    }

    private fun shouldTryDeMorganFirst(body: Body, thickness: Double, open: Set<FaceName>): Boolean = body.faces.any { f ->
        f.name !in open && (f.surface as? BSplineSurface)?.foldsOffset(if (f.forward) thickness else -thickness) == true
    }

    private fun checkInputs(body: Body, thickness: Double, open: Set<FaceName>, tolerance: Tolerance) {
        if (thickness <= tolerance.linear) {
            fail(FailureKind.INVALID_INPUT, "a shell's walls need a thickness", remedy = "give the walls a thickness")
        }
        val missing = open.filter { body.faceCalled(it) == null }
        if (missing.isNotEmpty()) {
            fail(FailureKind.INVALID_INPUT, "the faces ${missing.joinToString()} to open are not faces of the body")
        }
    }

    private fun directShell(body: Body, thickness: Double, open: Set<FaceName>, name: String, tolerance: Tolerance): Outcome<Body> = try {
        outcomeOf {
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
    } catch (dropped: DroppedException) {
        throw dropped
    } catch (_: RuntimeException) {
        Outcome.Failed(Failure(FailureKind.INVALID_RESULT, "the outward shell failed"))
    }

    private fun cutInner(outside: Body, body: Body, closed: Boolean, fit: Tolerance): Body {
        if (closed) {
            val clear = outside.faces.none { of -> body.facesMeeting(of.bounds, fit.linear).isNotEmpty() }
            if (clear || isStrictlyInside(body, outside, fit)) {
                directClosedShell(outside, body, fit)?.let { return it }
            }
        }
        return when (val cut = Booleans.subtract(outside, body, fit)) {
            is Outcome.Done -> cut.value
            is Outcome.Failed -> throw FailureException(cut.failure)
        }
    }

    private fun directClosedShell(outside: Body, body: Body, fit: Tolerance): Body? {
        val innerFaces = body.faces.map { f -> Face(f.surface, !f.forward, f.loops.map(Loop::reversed), f.name, f.origins) }
        val direct = carriedBody(outside, emptyMap(), innerFaces)
        return direct.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }

    private fun isStrictlyInside(inner: Body, outer: Body, fit: Tolerance): Boolean {
        val shellsInside = inner.shells.all { sh ->
            val sample = sh.first().interiorPoints().firstOrNull() ?: sh.first().edges.first().midpoint
            outer.locate(sample, fit) == Containment.INSIDE
        }
        if (!shellsInside) return false
        return inner.edges.all { e ->
            val p = e.midpoint
            outer.facesMeeting(e.bounds, fit.linear).none { of ->
                of.surface.point(of.surface.parameters(p)).distanceTo(p) <= fit.linear
            }
        }
    }

    private fun closedOutsideOpened(body: Body, thickness: Double, open: Set<FaceName>, name: String, tolerance: Tolerance): Body? {
        if (open.isEmpty()) return null
        val fit = tolerance.over(body)
        val move = OffsetMove({ thickness }, tolerance, true)
        val rename = { face: FaceName -> FaceName("$name.${face.value}") }
        val outside = try {
            outcomeOf {
                OutwardVanishing(thickness, fit).hollow(body, emptySet()) { from ->
                    Resurfacing(from, move, tolerance, rename).result()
                }
            }.orNull()
        } catch (dropped: DroppedException) {
            throw dropped
        } catch (_: RuntimeException) {
            null
        } ?: return null
        return DeMorganShell.openClosedOutside(body to outside, thickness, open, name, tolerance)
    }

    private fun openStraight(start: Body, straight: List<Face>, thickness: Double, name: String, fit: Tolerance): Body =
        straight.fold(start) { cut, face -> openOneStraight(cut, face, thickness, name, fit) }

    private fun openOneStraight(cut: Body, face: Face, thickness: Double, name: String, fit: Tolerance): Body {
        val plane = face.surface as Plane
        val normal = face.normalAt(plane.frame.origin)
        val padFactor = 4.0
        val quarter = 0.25
        val outPad = fit.linear * padFactor
        val pads = listOf(outPad, thickness * quarter, 0.0).distinct()
        val failures = mutableListOf<Failure>()
        return pads.firstNotNullOfOrNull { pad ->
            val shifted = if (pad > 0.0) {
                Body(listOf(face)).transformed(Transform.translation(-normal * pad)).faces.single()
            } else {
                face
            }
            val prism = Prisms.of(shifted, thickness + pad + outPad, "$name.${face.name.value}.opening", fit)
            val tried = when (prism) {
                is Outcome.Done -> Booleans.subtract(cut, prism.value, fit)
                is Outcome.Failed -> prism
            }
            when (tried) {
                is Outcome.Done -> tried.value
                is Outcome.Failed -> {
                    failures += tried.failure
                    null
                }
            }
        } ?: throw FailureException(
            failures.lastOrNull() ?: Failure(FailureKind.INVALID_RESULT, "could not open outward shell face"),
        )
    }
}

private class OutwardVanishing(private val thickness: Double, private val fit: Tolerance) {
    fun hollow(body: Body, open: Set<FaceName>, build: (Body) -> Body): Body {
        val first = outcomeOf { build(body) }
        val refused = (first as? Outcome.Failed)?.failure ?: return (first as Outcome.Done).value
        return without(body, emptyList(), refused, open, 0, build) ?: throw FailureException(refused)
    }

    private tailrec fun without(
        body: Body,
        gone: List<Face>,
        refused: Failure,
        open: Set<FaceName>,
        depth: Int = 0,
        build: (Body) -> Body,
    ): Body? {
        val maxDepth = 3
        val maxBatch = 6
        if (depth >= maxDepth) return null
        val vanishing = vanishingFrom(body, refused, open)
        val taken = vanishing.takeIf { it.isNotEmpty() && it.size <= maxBatch }
            ?.let { Heals.deleteFaces(body, it.map(Face::name).toSet(), fit).orNull() }
            ?.takeIf { !it.isEmpty && BodyCheck.findings(it, fit).isEmpty() }
            ?: return null
        val all = gone + vanishing
        return when (val tried = outcomeOf { build(taken) }) {
            is Outcome.Done -> tried.value.takeIf { out -> all.filter { it.surface is Plane }.all { boundsOut(it, out) } }
            is Outcome.Failed -> without(taken, all, tried.failure, open, depth + 1, build)
        }
    }

    private fun vanishingFrom(body: Body, refused: Failure, open: Set<FaceName>): List<Face> {
        val markers = listOf(
            "the offsets of the faces round a corner do not meet",
            "an offset that closes faces up",
            "a move of one face that closes a curved face up",
            "a move that closes up a face",
            "a move that closes a face up",
            "two fillets that are one face close up",
            "an edge's offset misses its corners",
            "where two faces' offsets meet near an edge was not found",
        )
        if (markers.none { refused.message.contains(it) }) return emptyList()
        val cornerFaces = atCorners(body, refused)
        val candidates = (cornerFaces + body.facesCalledAny(refused.faces.toSet())).distinct().filter { it.name !in open }
        val local = candidates.filter { isCollapsedConcave(it) || (it in cornerFaces && isSmallFlat(it)) }
        return local.ifEmpty { body.faces.filter { it.name !in open && isCollapsedConcave(it) } }
    }

    private fun atCorners(body: Body, refused: Failure): List<Face> {
        val facesAt = facesAtVertices(body)
        return refused.at.flatMap { at ->
            facesAt.filterKeys { it.position.distanceTo(at) <= fit.linear }.values.flatten()
        }.distinct()
    }

    private fun isCollapsedConcave(face: Face): Boolean = when (val surface = face.surface) {
        is Cylinder -> !face.forward && surface.radius <= thickness + fit.linear
        is Sphere -> !face.forward && surface.radius <= thickness + fit.linear
        is Torus -> !face.forward && surface.minor <= thickness + fit.linear
        is Cone -> !face.forward && isCollapsedConcaveCone(face, surface)
        is BSplineSurface -> surface.foldsOffset(if (face.forward) thickness else -thickness)
        else -> false
    }

    private fun isCollapsedConcaveCone(face: Face, cone: Cone): Boolean {
        val axis = cone.frame.z
        val origin = cone.frame.origin
        val zs = face.edges.flatMap { listOf((it.startVertex.position - origin) dot axis, (it.midpoint - origin) dot axis) }
        val rMin = zs.minOfOrNull { cone.radius + cone.slope * it } ?: return false
        return rMin <= thickness * hypot(1.0, cone.slope) + fit.linear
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
