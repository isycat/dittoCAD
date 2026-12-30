package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.failShort
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The surface moved [distance] along its natural normal: every analytic surface's offset is one of its own kind, which
 * keeps a rolling ball's centre path and its contacts exact, and a B-spline's is drawn over its parameters. An offset that would turn a surface inside out has none.
 */
internal fun Surface.offset(distance: Double): Surface = when (this) {
    is Plane -> Plane(Frame(frame.origin + frame.z * distance, frame.x, frame.y))
    is Cylinder -> Cylinder(frame, positive(radius + distance))
    is Sphere -> Sphere(frame, positive(radius + distance))
    is Torus -> Torus(frame, major, positive(minor + distance), seam)
    is Cone -> Cone(frame, radius + distance * sqrt(1.0 + slope * slope), slope)
    is Pipe -> copy(
        radius = positive(radius + distance),
        law = law?.let {
            it.copy(from = positive(it.from + distance), to = positive(it.to + distance))
        },
    )
    is Ruled -> notCrossable()
    is BSplineSurface -> OffsetSurface(this, distance)
    is OffsetSurface -> OffsetSurface(base, this.distance + distance)
}

/**
 * The surface [distance] off this one along its natural normal, as a file's offset surface is: a plane, cylinder,
 * sphere, torus or cone of the same kind, and an offset over a B-spline's parameters for one. Its normal is its own
 * derivatives crossed: moved past the axis of a cylinder, the centre of a sphere or of a torus's tube, it is the one of
 * the size left on the far side, its normal pointing away from that axis or centre as every such surface's does. Null
 * where nothing of it is left but a line or a point, or the surface has no offset of its kind.
 */
fun Surface.offsetAlongNormal(distance: Double): Surface? = when (this) {
    is Plane -> Plane(Frame(frame.origin + frame.z * distance, frame.x, frame.y))
    is Cylinder -> beyondCentre(radius + distance) { Cylinder(frame, it) }
    is Sphere -> beyondCentre(radius + distance) { Sphere(frame, it) }
    is Torus -> beyondCentre(minor + distance) { Torus(frame, major, it, seam) }
    is Cone -> Cone(frame, radius + distance * sqrt(1.0 + slope * slope), slope)
    is BSplineSurface -> OffsetSurface(this, distance)
    is OffsetSurface -> OffsetSurface(base, this.distance + distance)
    is Pipe, is Ruled -> null
}

/** The surface [made] of a size [size] on either side of its centre, or null where it is none. */
private fun beyondCentre(size: Double, made: (Double) -> Surface): Surface? = if (size == 0.0) null else made(abs(size))

/** What an offset refuses with when a rolling ball's radius meets or exceeds a curved face's own. */
internal const val BALL_DOES_NOT_FIT = "a blend's ball does not fit inside a curved face it rolls on"

// Short of fitting by as much as the ball's radius passes the face's.
private fun positive(size: Double): Double = size.takeIf { it > 0.0 } ?: failShort(
    BALL_DOES_NOT_FIT,
    -size,
)

/**
 * Checks in O(1) that offsetting this surface by [distance] along its natural normal does not invert an analytic
 * curved surface, failing with the same refusal as [offset] before any search or surface construction runs.
 */
internal fun Surface.checkOffsetFits(distance: Double) {
    when (this) {
        is Cylinder -> positive(radius + distance)
        is Sphere -> positive(radius + distance)
        is Torus -> positive(minor + distance)
        is Pipe -> {
            positive(radius + distance)
            law?.let {
                positive(it.from + distance)
                positive(it.to + distance)
            }
        }
        else -> Unit
    }
}

/** Whether offsetting this surface by [distance] along its natural normal keeps every analytic radius positive. */
internal fun Surface.fitsOffset(distance: Double): Boolean = when (this) {
    is Cylinder -> radius + distance > 0.0
    is Sphere -> radius + distance > 0.0
    is Torus -> minor + distance > 0.0
    is Pipe -> radius + distance > 0.0 && law?.let { it.from + distance > 0.0 && it.to + distance > 0.0 } != false
    else -> true
}

/**
 * The second derivatives of the surface's signed distance at [p]: how its gradient turns as [p] moves. On the surface
 * this is the shape operator; off it, the shape operator of the offset surface through [p].
 */
internal fun Surface.hessian(p: Vec3): Matrix3 = when (this) {
    is Plane -> Matrix3.ZERO
    is Cylinder -> around(frame, p).let { (radial, distance) -> circling(frame.z, radial, 1.0 / distance) }
    is Sphere -> {
        val offset = p - frame.origin
        val distance = offset.length
        val unit = offset / distance
        (Matrix3.IDENTITY + Matrix3.outer(unit, unit) * -1.0) * (1.0 / distance)
    }
    is Torus -> torusHessian(this, p)
    is Cone -> around(frame, p).let { (radial, distance) -> circling(frame.z, radial, 1.0 / (distance * sqrt(1.0 + slope * slope))) }
    is Pipe -> if (varies) canalHessian(this, p) else pipeHessian(this, p)
    is Ruled -> distanceHessian(p)
    is BSplineSurface -> pastSides(p, spanU to spanV, periodU != null, ::distanceGradient) ?: distanceHessian(p)
    is OffsetSurface -> pastSides(p, base.spanU to base.spanV, periodU != null) { at, uv -> normal(followed(at, uv)) }
        ?: distanceHessian(p)
}

/**
 * [hessian]'s form along [along], `aᵀ H a`: how sharply the offset of the surface through [p] bends along it, times its
 * length squared. Worked as numbers where the surface's kind lets it be: a point's every step onto a curve two surfaces
 * meet in asks it of both, and the matrices each made were most of the garbage a collision search's traces left.
 */
internal fun Surface.bendAlong(p: Vec3, along: Vec3): Double = when (this) {
    is Plane -> 0.0
    is Cylinder -> roundAlong(frame, p, along)
    is Cone -> roundAlong(frame, p, along) / sqrt(1.0 + slope * slope)
    is Sphere -> {
        val offset = p - frame.origin
        val distance = offset.length
        val share = (offset dot along) / distance
        ((along dot along) - share * share) / distance
    }
    is BSplineSurface -> distanceBendAlong(p, along)
    is OffsetSurface -> offsetBendAlong(p, along)
    else -> hessian(p).form(along)
}

private fun OffsetSurface.offsetBendAlong(p: Vec3, along: Vec3): Double {
    val uv = parameters(p)
    val pastU = periodU == null && (uv.x <= base.spanU.start || uv.x >= base.spanU.endInclusive)
    val pastV = uv.y <= base.spanV.start || uv.y >= base.spanV.endInclusive
    val sideways = standsSideways(p - point(uv), normal(uv), p)
    return when {
        !sideways || (!pastU && !pastV) -> distanceHessian(p).form(along)
        pastU && pastV -> 0.0
        else -> {
            val sq = along dot along
            if (sq == 0.0) return 0.0
            val unit = along / sqrt(sq)
            val step = MEASURE_STEP * maxOf(1.0, p.length)
            val diff = normal(followed(p + unit * step, uv)) - normal(followed(p - unit * step, uv))
            ((diff dot unit) / (step + step)) * sq
        }
    }
}

/** [circling]'s form along [along] about [frame]'s z axis, weighed by one over [p]'s distance from the axis. */
private fun roundAlong(frame: Frame, p: Vec3, along: Vec3): Double {
    val axis = frame.z
    val offset = p - frame.origin
    val across = offset - axis * (offset dot axis)
    val distance = across.length
    val round = (axis cross across) dot along
    return round / distance * (round / distance) / distance
}

/** The unit direction from [frame]'s z axis to [p], square to the axis, with the distance. */
private fun around(frame: Frame, p: Vec3): Pair<Vec3, Double> {
    val offset = p - frame.origin
    val across = offset - frame.z * (offset dot frame.z)
    val distance = across.length
    return across / distance to distance
}

/** `w c cᵀ` for c the direction circling [axis] at [radial]. */
private fun circling(axis: Vec3, radial: Vec3, weight: Double): Matrix3 {
    val round = axis cross radial
    return Matrix3.outer(round, round) * weight
}

/** Along the tube's meridian the gradient turns by one over the distance from the tube's centre circle; round the axis, less. */
private fun torusHessian(torus: Torus, p: Vec3): Matrix3 {
    val (radial, distance) = around(torus.frame, p)
    val height = (p - torus.frame.origin) dot torus.frame.z
    val fromCircle = radial * (distance - torus.major) + torus.frame.z * height
    val reach = fromCircle.length
    val unit = fromCircle / reach
    val meridian = radial * -(unit dot torus.frame.z) + torus.frame.z * (unit dot radial)
    return Matrix3.outer(meridian, meridian) * (1.0 / reach) +
        circling(torus.frame.z, radial, (distance - torus.major) / (distance * reach))
}

/**
 * The distance from a canal, its balls' radius varying, is the distance from the nearest ball's centre less its radius
 * where the ball touches it, and its gradient that ball's normal there, away from its centre: the Hessian is taken as
 * that gradient's rate, by central differences [CANAL_STEP] of the canal's least radius apart each way.
 */
private fun canalHessian(pipe: Pipe, p: Vec3): Matrix3 {
    val step = CANAL_STEP * (pipe.law?.smallest ?: pipe.radius).coerceAtLeast(CANAL_STEP)
    val gradient = { at: Vec3 ->
        val uv = pipe.parameters(at)
        val normal = pipe.normal(uv)
        if ((normal dot (pipe.point(uv) - pipe.spine.point(uv.x))) < 0.0) -normal else normal
    }
    val rate = { axis: Vec3 -> (gradient(p + axis * step) - gradient(p - axis * step)) / (2 * step) }
    val (x, y, z) = Triple(rate(Vec3.X), rate(Vec3.Y), rate(Vec3.Z))
    // Symmetric, as a Hessian is: the differences' mean with their transpose.
    return Matrix3(
        Vec3(x.x, (x.y + y.x) / 2, (x.z + z.x) / 2),
        Vec3((x.y + y.x) / 2, y.y, (y.z + z.y) / 2),
        Vec3((x.z + z.x) / 2, (y.z + z.y) / 2, z.z),
    )
}

private const val CANAL_STEP = 1e-5

/**
 * The distance from a pipe is the distance from its spine less the radius; its gradient points from the nearest spine
 * point, which slides along the spine as [p] moves, by the spine's speed less its curvature's pull.
 */
private fun pipeHessian(pipe: Pipe, p: Vec3): Matrix3 {
    val t = pipe.spine.parameter(p)
    val centre = pipe.centreFor(p)
    val tangent = pipe.spine.derivative(t).normalized()
    val offset = p - centre
    val distance = offset.length
    val unit = offset / distance
    // Past an open spine's end the pipe runs on straight ([Pipe.centreFor]), and does not bend along it.
    val slide = if (pipe.pastSpine(p) > 0.0) 1.0 else 1.0 - (offset dot pipe.spine.curvature(t))
    val across = Matrix3.IDENTITY + Matrix3.outer(unit, unit) * -1.0
    val along = Matrix3.IDENTITY + Matrix3.outer(tangent, tangent) * (-1.0 / slide)
    return product(across, along) * (1.0 / distance)
}

private fun product(a: Matrix3, b: Matrix3): Matrix3 {
    val columns = listOf(Vec3.X, Vec3.Y, Vec3.Z).map { a * (b * it) }
    return Matrix3(
        Vec3(columns[0].x, columns[1].x, columns[2].x),
        Vec3(columns[0].y, columns[1].y, columns[2].y),
        Vec3(columns[0].z, columns[1].z, columns[2].z),
    )
}

/**
 * The curvature vector of the curve at [t], per unit of arc length: it points towards the centre of curvature and its
 * length is the curvature. A traced curve's comes from its surfaces: on each it must bend by that surface's normal
 * curvature along the tangent, which fixes both its shares across the curve.
 */
internal fun Curve.curvature(t: Double): Vec3 = when (this) {
    is Line -> Vec3.ZERO
    is Circle -> (point(t) - frame.origin) * (-1.0 / (radius * radius))
    is Ellipse -> bending(derivative(t), (point(t) - frame.origin) * -1.0)
    is TorusSection -> bending(derivative(t), secondDerivative(t))
    is Parabola -> bending(derivative(t), bend)
    is BSplineCurve -> bending(derivative(t), secondDerivative(t))
    is MitreSeam -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ball rolling along two blends' seam is not built yet")
    is TubeSeam -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ball rolling along two blends' seam is not built yet")
    is NormalFoot -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ball rolling along a chamfer's edge is not built yet")
    is ChordSide -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ball rolling along a blend cutter's side is not built yet")
    is ConicalSpiral -> bending(derivative(t), secondDerivative(t))
    is EasedSpine -> bending(derivative(t), secondDerivative(t))
    is SectionAcross -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ball rolling along a chamfer's end is not built yet")
    is TouchingBranch -> bend(t)
    is IntersectionCurve -> curvatureAt(t)
    is ContactCurve -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ball rolling along another ball's contact is not built yet")
}

/**
 * The curvature vector at [p] of the curve along [tangent] where [first] meets [second]: on each it bends by that
 * surface's normal curvature along the tangent, which fixes both its shares across the curve.
 */
internal fun bendingBetween(first: Surface, second: Surface, p: Vec3, tangent: Vec3): Vec3 {
    val (na, nb) = first.gradient(p) to second.gradient(p)
    val ka = first.bendAlong(p, tangent)
    val kb = second.bendAlong(p, tangent)
    val c = na dot nb
    val squeeze = 1.0 - c * c
    return na * ((-ka + c * kb) / squeeze) + nb * ((-kb + c * ka) / squeeze)
}

/** The curvature vector of a curve with velocity [velocity] and acceleration [acceleration]. */
internal fun bending(velocity: Vec3, acceleration: Vec3): Vec3 {
    val speed = velocity dot velocity
    return (acceleration - velocity * ((acceleration dot velocity) / speed)) / speed
}

/**
 * The second derivatives of the signed distance at [p] where it lies past a side of its patch, spanning the [spans]
 * of u and v and open along u unless [closedU]; null where it does not. Its nearest point is then on
 * that side, and [p] stands off it sideways, not only along the normal there as a point over the side itself does.
 * Out there the nearest point runs along the side and the distance is to the patch carried on straight past it: the
 * patch's own bend across the side is not the surface's. Past one side they are measured from how the [gradient] changes
 * about [p], each point measured on the sheet of [p]'s nearest (the gradient taking the parameters searched from); past two, at a corner, the gradient is the corner's normal and does not change. A fillet's centre
 * path running on past a B-spline wall's end, where the wall's offset is flat, bent by the wall's bend at its end, and
 * the fillet's derivatives there were a tenth out, its volume three parts in a million.
 */
private fun Surface.pastSides(
    p: Vec3,
    spans: Pair<ClosedFloatingPointRange<Double>, ClosedFloatingPointRange<Double>>,
    closedU: Boolean,
    gradient: (Vec3, Vec2) -> Vec3,
): Matrix3? {
    val (spanU, spanV) = spans
    val uv = parameters(p)
    val pastU = !closedU && (uv.x <= spanU.start || uv.x >= spanU.endInclusive)
    val pastV = uv.y <= spanV.start || uv.y >= spanV.endInclusive
    val sideways = standsSideways(p - point(uv), normal(uv), p)
    return when {
        !sideways || (!pastU && !pastV) -> null
        pastU && pastV -> Matrix3.ZERO
        // Measured on the sheet of the distance [p]'s nearest is on: each point measured is searched for from that
        // nearest, not over the whole surface again (six searches of a spline wall's whole spread for each bend, which
        // held a core for over 50 s in the RC buggy's collision search), and a sheet beside it never mixed in.
        else -> measuredHessian(p) { at -> gradient(at, uv) }
    }
}

/** How far sideways, as a share of a point's distance from the origin, a point stands off a side of a patch to lie past it. */
private const val SIDEWAYS = 1e-9

/** Whether [p], [offset] from its nearest point of a surface whose unit normal there is [normal], stands off it sideways. */
internal fun standsSideways(offset: Vec3, normal: Vec3, p: Vec3): Boolean =
    (offset - normal * (offset dot normal)).length > SIDEWAYS * maxOf(1.0, p.length)

/** The second derivatives of a distance whose [gradient] is known, measured about [p] over a step as fine as rounding allows. */
private fun measuredHessian(p: Vec3, gradient: (Vec3) -> Vec3): Matrix3 {
    val step = MEASURE_STEP * maxOf(1.0, p.length)
    val (x, y, z) = listOf(Vec3.X, Vec3.Y, Vec3.Z).map { axis -> (gradient(p + axis * step) - gradient(p - axis * step)) / (step + step) }
    // Each row as measured and each column, averaged: the distance's second derivatives are the same either way.
    val measured = Matrix3(Vec3(x.x, y.x, z.x), Vec3(x.y, y.y, z.y), Vec3(x.z, y.z, z.z))
    return (measured + Matrix3(x, y, z)) * HALF
}

/** The step, as a share of a point's distance from the origin, the gradient is measured over past its side: its error goes as its square. */
private const val MEASURE_STEP = 1e-6

private const val HALF = 0.5
