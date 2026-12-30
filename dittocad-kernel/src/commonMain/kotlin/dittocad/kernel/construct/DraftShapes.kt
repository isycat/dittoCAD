package dittocad.kernel.construct

import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.signedDistance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.anyFaceMeeting
import dittocad.kernel.topology.facesCalledAll
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.sin

/**
 * Whether a body made as the draft of [body]'s [faces] is a shape a draft may give, asked of every draft before it is
 * handed on, so a wrong shape is refused and never comes out. Three things are wrong. The body is in more closed skins
 * than it was: a hollow closed in, or a piece cut loose otherwise than by the drafted face itself. Or a drafted face
 * that met every face beside it at a real edge ends at a wall on no surface the draft has to give, where it should run
 * on to those faces. Or part of a drafted face still stands as it was. The surfaces a draft
 * gives are the body's own, the drafted faces' at the angle, and a round of a size the body has, laid again beside a
 * drafted face, and the cylinder or cone a face beside a drafted one follows where the file writes it as a B-spline. A
 * drafted face that ran smoothly into one beside it may end at a new step there, so is not asked, and
 * a flat wall along the pull is such a step wherever it stands.
 */
internal class DraftShapes(
    private val body: Body,
    private val faces: Set<FaceName>,
    private val angle: Double,
    private val neutral: Frame,
    private val tolerance: Tolerance,
) {
    // As near as the body's own edges lie to their faces counts as on a surface, and as smooth.
    private val fit = tolerance.over(body)
    private val within = fit.linear
    private val own: Set<Surface> by lazy { body.faces.mapTo(LinkedHashSet()) { it.surface } }
    private val analyticOwn: List<Surface> by lazy { own.filter { it !is BSplineSurface && it !is OffsetSurface } }
    private val draftedNames: Set<FaceName> by lazy { faces + body.roundsCarried(faces, neutral.z, tolerance) }
    private val draftMove: DraftMove by lazy { DraftMove(draftedNames, angle, neutral, tolerance) }
    private val directSloped: List<Surface> by lazy {
        body.facesCalledAll(draftedNames).mapNotNull { face -> runCatching { draftMove.surfaceOf(face) }.getOrNull() }
    }
    private val carriedSloped: List<Surface> by lazy {
        val about = body.bounds.grown(body.bounds.size.length)
        body.facesCalledAll(draftedNames).flatMap { face ->
            listOfNotNull(
                runCatching { draftMove.carriedOn(face, about)?.first }.getOrNull(),
                runCatching { draftMove.carriedRound(face, body.bounds) }.getOrNull(),
            )
        }
    }
    private val radii: List<Double> by lazy { own.mapNotNull { (it as? Cylinder)?.radius ?: (it as? Torus)?.minor }.distinct() }

    // Whether every drafted face meets every face beside it at a real edge: none runs smoothly into its neighbour.
    internal val sharp: Boolean by lazy {
        body.facesCalledAll(faces).all { face -> face.edges.none { smooth(face, it, body.facesOn(it)) } }
    }

    internal var wallRejected: Boolean = false
        private set

    internal fun refuseWall(): Nothing = fail(FailureKind.UNSUPPORTED_GEOMETRY, AT_A_WALL, faces = faces.toList(), remedy = REMEDY)

    /**
     * Whether extruding [face] along [sweepDir] toward [leaning] on side [out] exposes a straight side wall that
     * [checked] would refuse as [AT_A_WALL], read only from [face] and its immediate neighbours before cutting.
     */
    internal fun leavesWall(
        face: Face,
        leaning: Pair<Surface, Boolean>,
        out: Boolean,
        sweepDir: (Vec3) -> Vec3,
        exempt: Set<Face> = emptySet(),
    ): Boolean {
        if (!sharp) return false
        val found = face.loops.any { loop ->
            loop.coedges.any { use ->
                DraftShapesWork.edgesChecked += 1
                edgeLeavesWall(face, use.edge, use.forward, leaning, Triple(out, sweepDir, exempt))
            }
        }
        if (found) {
            wallRejected = true
            DraftShapesWork.rejectedBeforeCut += 1
        }
        return found
    }

    private fun edgeLeavesWall(
        face: Face,
        edge: Edge,
        forward: Boolean,
        leaning: Pair<Surface, Boolean>,
        sweep: Triple<Boolean, (Vec3) -> Vec3, Set<Face>>,
    ): Boolean {
        val (out, sweepDir, exempt) = sweep
        val wall = body.facesOn(edge).firstOrNull { it !== face } ?: return false
        if (edge.isClosed || edge.curve !is Line || wall in exempt) return false
        val t = (edge.start + edge.end) / 2.0
        val p = edge.curve.point(t)
        val dist = signedSide(leaning.first, leaning.second, p)
        val active = if (out) dist < -within else dist > within
        val dir = sweepDir(p).let { if (out) it else -it }
        val tangent = edge.curve.derivative(t).normalized().let { if (forward) it else -it }
        return active &&
            isExposedSweep(face.normalAt(p), wall.normalAt(p), tangent, dir, out) &&
            isForbiddenSidePlane(p, tangent, dir)
    }

    private fun isExposedSweep(nF: Vec3, nW: Vec3, tangent: Vec3, dir: Vec3, out: Boolean): Boolean {
        val movesRight = (if (out) dir dot nF else -(dir dot nF)) > fit.angular
        if (!movesRight || abs(dir dot nW) <= fit.angular) return false
        val tIn = (nF cross tangent).normalized()
        return if (out) {
            (tIn dot nW) < -fit.angular || ((tIn dot nW) > fit.angular && (dir dot nW) > fit.angular)
        } else {
            (tIn dot nW) > fit.angular || ((tIn dot nW) < -fit.angular && (dir dot nW) < -fit.angular)
        }
    }

    private fun isForbiddenSidePlane(p: Vec3, tangent: Vec3, dir: Vec3): Boolean {
        val sideNormal = (tangent cross dir).takeIf { it.length > fit.angular }?.normalized() ?: return false
        if (abs(sideNormal dot neutral.z) < abs(sin(angle)) + fit.angular) return false
        val plane = Plane(Frame.fromZ(p, sideNormal))
        return body.facesMeeting(Aabb(p, p), within).none { it.surface.coincidesWith(plane, fit, p) }
    }

    /**
     * Whether uniting ([out]) or subtracting [tool] against [on] exposes a face of [tool] strictly on the active side
     * of [leaning] that [checked] would refuse as [AT_A_WALL], avoiding the whole-body Boolean when it is doomed.
     */
    internal fun toolLeavesWall(tool: Body, on: Body, leaning: Pair<Surface, Boolean>, out: Boolean): Boolean {
        // A curved draft can trim away the tool wall when the cut continues past the picked face.
        if (leaning.first !is Plane || !sharp) return false
        val want = if (out) Containment.OUTSIDE else Containment.INSIDE
        val found = tool.faces.any { candidate -> toolFaceLeavesWall(candidate, on, leaning, out, want) }
        if (found) {
            wallRejected = true
            DraftShapesWork.rejectedBeforeCut += 1
        }
        return found
    }

    private fun toolFaceLeavesWall(candidate: Face, on: Body, leaning: Pair<Surface, Boolean>, out: Boolean, want: Containment): Boolean {
        if (step(candidate) || sameNamed(candidate)) return false
        val points = candidate.interiorPoints().ifEmpty { return false }
        if (points.all { on(leaning.first, it) } || givenLocally(candidate, points)) return false
        val exposed = points.any { p ->
            val dist = signedSide(leaning.first, leaning.second, p)
            val active = if (out) dist < -within else dist > within
            active && located(on, p) == want
        }
        return exposed && !givenInBody(candidate, points)
    }

    private fun located(on: Body, p: Vec3): Containment {
        DraftShapesWork.locatesChecked += 1
        return on.locate(p, fit)
    }

    private fun sameNamed(face: Face): Boolean = body.facesCalled(face.name).any { it.surface == face.surface } ||
        body.facesAnswering(face.name).any { it.surface == face.surface }

    private fun signedSide(surface: Surface, forward: Boolean, p: Vec3): Double =
        surface.signedDistance(p.x, p.y, p.z).let { if (forward) it else -it }

    /** [made] where its shape is right, else what [other] makes; refused as [made] is where that makes nothing. */
    fun checkedOr(made: Body, other: () -> Body?): Body = when (val first = outcomeOf { checked(made) }) {
        is Outcome.Done -> first.value
        is Outcome.Failed -> other()?.let(::checked) ?: first.orFail()
    }

    /** [made], refused where its shape is wrong. */
    fun checked(made: Body): Body {
        if (made.shelledHeld.value.count > body.shelledHeld.value.count && !cutApart(made)) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, IN_PIECES, faces = faces.toList(), remedy = REMEDY)
        }
        if (sharp && made.facesSince(body).any { !given(it) && !step(it) }) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, AT_A_WALL, faces = faces.toList(), remedy = REMEDY)
        }
        if (faces.any { left(it, made) }) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, PART_LEFT, faces = faces.toList(), remedy = REMEDY)
        }
        return made
    }

    /** Whether part of the face [name] still stands on its old surface in [made], where that is not the drafted one already. */
    private fun left(name: FaceName, made: Body): Boolean {
        val old = body.faceCalled(name)?.surface ?: return false
        return made.facesAnswering(name).any { face ->
            face.surface == old && face.interiorPoints().any { p -> !onSloped(p) }
        }
    }

    /**
     * Whether the draft itself cuts [made] apart: each piece is solid, and ends only at surfaces the draft has to give, at
     * no step. One it cut ends at a drafted face; another is loose otherwise, as the floor of a pocket in the face is.
     */
    private fun cutApart(made: Body): Boolean {
        val changedShells = made.shells.filter { piece -> piece.any { !body.holds(it) } }
        return changedShells.all { MassProperties.of(Body(it)).volume > 0.0 } &&
            made.facesSince(body).all(::given) &&
            made.shells.count { piece -> piece.none(::isDrafted) } < body.shelledHeld.value.count
    }

    private fun isDrafted(face: Face): Boolean = face.interiorPoints().any(::onSloped)

    private fun onSloped(p: Vec3): Boolean = directSloped.any { on(it, p) } || carriedSloped.any { on(it, p) }

    private fun smooth(face: Face, edge: Edge, users: List<Face>): Boolean {
        val others = users.filter { it !== face }
        if (others.isEmpty()) return false
        val mid = edge.midpoint
        val a = face.surface.gradient(mid).normalized()
        return others.any { other ->
            (a cross other.surface.gradient(mid).normalized()).length <= fit.angular || smoothAlong(edge, face, other, tolerance)
        }
    }

    /** Whether [face] lies on a surface the draft has to give, a step it leaves apart ([step]). */
    private fun given(face: Face): Boolean {
        if (sameNamed(face)) return true
        val points = face.interiorPoints().ifEmpty { return true }
        return givenLocally(face, points) || givenInBody(face, points)
    }

    private fun givenLocally(face: Face, points: List<Vec3>): Boolean = directSloped.any { surface -> points.all { on(surface, it) } } ||
        body.anyFaceMeeting(face.bounds, within) { it.surface == face.surface || points.all { p -> on(it.surface, p) } } ||
        carriedSloped.any { surface -> points.all { on(surface, it) } }

    private fun givenInBody(face: Face, points: List<Vec3>): Boolean {
        val round = (face.surface as? Cylinder)?.radius ?: (face.surface as? Torus)?.minor
        if (face.surface in own || (round != null && radii.any { abs(it - round) <= within })) return true
        DraftShapesWork.bodySurfaceScans++
        // Non-extended B-spline and offset faces cannot contain points outside their bounds, already checked in givenLocally.
        return analyticOwn.any { surface -> points.all { on(surface, it) } } || walls.any { surface -> points.all { on(surface, it) } }
    }

    // The cylinder or cone a B-spline face beside a drafted one follows, which the draft may run that face on as.
    private val walls: List<Surface> by lazy {
        wallsBeside(body, draftedNames).values.map { it.first }
    }

    // A flat wall that stands along the pull more nearly than the drafted face itself does: the step the draft leaves
    // where the face swings clear of the one beside it. A face that leans as the draft does is a face in its own right.
    private fun step(face: Face): Boolean {
        val normal = (face.surface as? Plane)?.frame?.z ?: return false
        return abs(normal dot neutral.z) < abs(sin(angle))
    }

    private fun on(surface: Surface, p: Vec3) = abs(surface.signedDistance(p.x, p.y, p.z)) <= within

    internal companion object {
        const val IN_PIECES = "this draft leaves the part in pieces or closes a hollow in, which is not built yet"
        const val AT_A_WALL = "this draft ends the face at a wall the part does not have, which is not built yet"
        const val PART_LEFT = "this draft leaves part of the face as it was, which is not built yet"
        private const val REMEDY = "draft it by a smaller angle or about another neutral plane"
    }
}

/**
 * Whether this refusal of a draft may come of edges a file keeps loosely, as where faces meant to meet at a corner
 * miss each other there: not invalid input, nor a fillet's own face, nor a drafted solid refused for its shape
 * ([DraftShapes]), nor a draft that would make the solid's faces meet differently ([MEETS_ANEW]).
 */
internal fun Failure.isOfLooseDraftEdges(): Boolean = kind != FailureKind.INVALID_INPUT &&
    message != DRAFT_FILLET_FACE &&
    message != DraftShapes.IN_PIECES &&
    message != DraftShapes.AT_A_WALL &&
    message != DraftShapes.PART_LEFT &&
    !message.startsWith(MEETS_ANEW)

internal fun Failure.canRefitDraft(body: Body, neutral: Frame, tolerance: Tolerance): Boolean {
    if (kind != FailureKind.UNSUPPORTED_GEOMETRY) return isOfLooseDraftEdges()
    // A distant loose edge can obscure the intersection that continues a curved draft past a wall.
    if (message == DraftShapes.AT_A_WALL) return faces.any { name -> body.facesCalled(name).any { it.surface !is Plane } }
    if (message != DRAFT_FILLET_FACE) return isOfLooseDraftEdges()
    // A round turned about its tangent rail goes flat. The fillet message can hide a missed corner there.
    val name = faces.singleOrNull() ?: return false
    return body.facesCalled(name).any { face ->
        val cylinder = face.surface as? Cylinder ?: return@any false
        val depth = (cylinder.frame.origin - neutral.origin) dot neutral.z
        abs(cylinder.frame.z dot neutral.z) <= tolerance.angular && abs(abs(depth) - cylinder.radius) <= tolerance.linear
    }
}

/** Counted work done by [DraftShapes] surface scans and pre-checks before whole-body Booleans. */
internal object DraftShapesWork {
    @Volatile
    var bodySurfaceScans = 0L

    @Volatile
    var edgesChecked: Long = 0L

    @Volatile
    var rejectedBeforeCut: Long = 0L

    @Volatile
    var locatesChecked: Long = 0L
}
