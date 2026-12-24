package dittocad.kernel.construct

import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.signedDistance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.over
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
    private val own: Set<Surface> = body.faces.mapTo(LinkedHashSet()) { it.surface }
    private val sloped: List<Surface> by lazy {
        (faces + body.roundsCarried(faces, neutral.z, tolerance)).let { drafted ->
            val move = DraftMove(drafted, angle, neutral, tolerance)
            val about = body.bounds.grown(body.bounds.size.length)
            body.faces.filter { it.name in drafted }.flatMap { face ->
                listOfNotNull(
                    runCatching { move.surfaceOf(face) }.getOrNull(),
                    runCatching { move.carriedOn(face, about)?.first }.getOrNull(),
                    runCatching { move.carriedRound(face, body.bounds) }.getOrNull(),
                )
            }
        }
    }
    private val radii: List<Double> by lazy { own.mapNotNull { (it as? Cylinder)?.radius ?: (it as? Torus)?.minor }.distinct() }

    // Whether every drafted face meets every face beside it at a real edge: none runs smoothly into its neighbour.
    private val sharp: Boolean by lazy {
        val users = body.facesOf
        body.faces.filter { it.name in faces }.all { face -> face.edges.none { smooth(face, it, users[it].orEmpty()) } }
    }

    /** [made] where its shape is right, else what [other] makes; refused as [made] is where that makes nothing. */
    fun checkedOr(made: Body, other: () -> Body?): Body = when (val first = outcomeOf { checked(made) }) {
        is Outcome.Done -> first.value
        is Outcome.Failed -> other()?.let(::checked) ?: first.orFail()
    }

    /** [made], refused where its shape is wrong. */
    fun checked(made: Body): Body {
        if (made.shells.size > body.shells.size && !cutApart(made)) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, IN_PIECES, faces = faces.toList(), remedy = REMEDY)
        }
        if (sharp && made.faces.any { !given(it) && !step(it) }) {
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
            face.surface == old && face.interiorPoints().any { p -> sloped.none { on(it, p) } }
        }
    }

    /**
     * Whether the draft itself cuts [made] apart: each piece is solid, and ends only at surfaces the draft has to give, at
     * no step. One it cut ends at a drafted face; another is loose otherwise, as the floor of a pocket in the face is.
     */
    private fun cutApart(made: Body): Boolean = made.shells.all { MassProperties.of(Body(it)).volume > 0.0 } && made.faces.all(::given) &&
        made.shells.count { piece -> piece.none(::isDrafted) } < body.shells.size

    private fun isDrafted(face: Face): Boolean = face.interiorPoints().any { p -> sloped.any { on(it, p) } }

    private fun smooth(face: Face, edge: Edge, users: List<Face>): Boolean = users.any { other ->
        val (a, b) = face.surface.gradient(edge.midpoint).normalized() to other.surface.gradient(edge.midpoint).normalized()
        other !== face && ((a cross b).length <= fit.angular || smoothAlong(edge, face, other, tolerance))
    }

    /** Whether [face] lies on a surface the draft has to give, a step it leaves apart ([step]). */
    private fun given(face: Face): Boolean {
        // A face the draft left on its own surface is asked nothing more: only what the draft made or moved is looked at.
        if (face.surface in own) return true
        val points = face.interiorPoints().ifEmpty { return true }
        val round = (face.surface as? Cylinder)?.radius ?: (face.surface as? Torus)?.minor
        if (round != null && radii.any { abs(it - round) <= within }) return true
        return (own.asSequence() + sloped).any { surface -> points.all { on(surface, it) } } ||
            walls.any { surface -> points.all { on(surface, it) } }
    }

    // The cylinder or cone a B-spline face beside a drafted one follows, which the draft may run that face on as.
    private val walls: List<Surface> by lazy {
        wallsBeside(body, faces + body.roundsCarried(faces, neutral.z, tolerance)).values.map { it.first }
    }

    // A flat wall that stands along the pull more nearly than the drafted face itself does: the step the draft leaves
    // where the face swings clear of the one beside it. A face that leans as the draft does is a face in its own right.
    private fun step(face: Face): Boolean {
        val normal = (face.surface as? Plane)?.frame?.z ?: return false
        return abs(normal dot neutral.z) < abs(sin(angle))
    }

    private fun on(surface: Surface, p: Vec3) = abs(surface.signedDistance(p.x, p.y, p.z)) <= within

    private companion object {
        const val IN_PIECES = "this draft leaves the part in pieces or closes a hollow in, which is not built yet"
        const val AT_A_WALL = "this draft ends the face at a wall the part does not have, which is not built yet"
        const val PART_LEFT = "this draft leaves part of the face as it was, which is not built yet"
        const val REMEDY = "draft it by a smaller angle or about another neutral plane"
    }
}
