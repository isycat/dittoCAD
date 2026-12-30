package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3

/**
 * A point of a curve where two surfaces meet, with its parameters on each that is a spline where they are known
 * ([first] on the first surface, [second] on the second): the sheet of each the curve is followed along.
 *
 * It keeps each surface's gradient there once asked ([Meeting.across]): a step's proof, its tangent and the next step's
 * crossing angle all ask them at the same point, and each asking evaluated both surfaces again.
 */
internal class OnSheets(val point: Vec3, val first: Vec2? = null, val second: Vec2? = null) {
    /** The first surface's gradient here, and the nearest's parameters it was taken at where those may change. */
    var firstGradient: Vec3? = null
    var firstAt: Vec2? = null

    /** The second surface's gradient here, as [firstGradient]. */
    var secondGradient: Vec3? = null
    var secondAt: Vec2? = null

    /** The cross product of the two gradients kept, while both are. */
    var across: Vec3? = null

    /** How each surface bends here and about here ([Meeting.turnTogether]), once asked. */
    var bendsHeld: BendsHeld? = null

    /** The longest arc from here [Meeting.turnTogether] proved, along the tangent here, and the curvature it proved over it. */
    var provenArc: Double = 0.0
    var provenBend: Double = 0.0
}

/**
 * Whether the surface's gradient at a point follows from the point alone: a quadric's nearest point is a formula of it.
 * Any other's is taken at the parameters its nearest is asked at, which a spline knows from the sheet a step last
 * settled on ([BSplineSurface.parametersNear]), or searches its spread for.
 */
private val Surface.gradientOfPoint: Boolean get() = this is Plane || this is Cylinder || this is Sphere || this is Cone || this is Torus

/**
 * [gradient] at [p], read from [kept] where it was taken there at the same parameters; else taken, and kept with them.
 * [store] writes the gradient and its parameters back: a new one lets the kept cross product go.
 */
private inline fun Surface.gradientKept(p: Vec3, kept: Vec3?, keptAt: Vec2?, store: (Vec3, Vec2?) -> Unit): Vec3 {
    if (gradientOfPoint) return kept ?: gradient(p).also { store(it, null) }
    if (this is Pipe && !varies) return pipeGradientKept(p, kept, keptAt, store)
    val uv = parameters(p)
    if (kept != null && keptAt == uv) return kept
    TracingWork.gradients++
    val taken = if (this is BSplineSurface) distanceGradient(p, uv = uv) else normal(uv)
    store(taken, uv)
    return taken
}

private inline fun Pipe.pipeGradientKept(p: Vec3, kept: Vec3?, keptAt: Vec2?, store: (Vec3, Vec2?) -> Unit): Vec3 {
    val u = spine.parameter(p)
    val at = Vec2(u, 0.0)
    if (kept != null && keptAt == at) return kept
    TracingWork.gradients++
    val taken = pipeNormalAt(u, p) ?: normal(parameters(p))
    store(taken, at)
    return taken
}

/** [crossingSine] at a point of the curve, from the gradients it keeps. */
internal fun Meeting.crossingSine(at: OnSheets): Double = across(at).length

/** [tangentAt] a point of the curve, from the gradients it keeps. */
internal fun Meeting.tangentAt(at: OnSheets, along: Vec3): Vec3 {
    val across = across(at)
    val len = across.length
    if (len == 0.0) touchingTangent(at.point)
    val scale = if ((across dot along) < 0.0) -1.0 / len else 1.0 / len
    return Vec3(across.x * scale, across.y * scale, across.z * scale)
}

/** The failure where the curve's tangent is asked at [p], where the surfaces touch rather than cross. */
internal fun touchingTangent(p: Vec3): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "curves through points where two surfaces touch rather than cross are not built yet",
    listOf(p),
)

/** The cross product of the surfaces' gradients at [at], each kept there once taken ([OnSheets]). */
internal fun Meeting.across(at: OnSheets): Vec3 {
    val p = at.point
    val na = first.gradientKept(p, at.firstGradient, at.firstAt) { gradient, uv ->
        at.firstGradient = gradient
        at.firstAt = uv
        at.across = null
    }
    val nb = second.gradientKept(p, at.secondGradient, at.secondAt) { gradient, uv ->
        at.secondGradient = gradient
        at.secondAt = uv
        at.across = null
    }
    return at.across ?: (na cross nb).also { at.across = it }
}
