package dittocad.kernel.geometry

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3

/** A curve grown by a [Similarity], and how its parameter grows with it: [rate] times the parameter it had. */
internal class GrownCurve(val curve: Curve, val rate: Double)

/**
 * Growth by [factor] about [about], the same every way: every length times [factor], every angle as it was. Every
 * surface and curve grows in closed form, by what defines it: a traced curve's knots, a blend's spine, radius and the
 * surfaces it rolls on. Null only where two curves a surface is ruled between would no longer run together.
 */
internal class Similarity(val factor: Double, val about: Vec3) {
    init {
        require(factor > 0.0) { "a similarity grows by a positive factor" }
    }

    fun point(p: Vec3): Vec3 = about + (p - about) * factor

    fun frame(frame: Frame): Frame = frame.copy(origin = point(frame.origin))

    fun length(length: Double): Double = length * factor

    /** An easing of sizes along a parameter that grows [rate] times: its sizes grown, its ends where the parameter takes them. */
    fun easing(easing: Easing, rate: Double) = Easing(length(easing.from), length(easing.to), easing.start * rate, easing.end * rate)

    fun surface(surface: Surface): Surface? = when (surface) {
        is Plane -> Plane(frame(surface.frame))
        is Cylinder -> Cylinder(frame(surface.frame), length(surface.radius))
        is Sphere -> Sphere(frame(surface.frame), length(surface.radius))
        // A cone's slope is an angle; its radius is at its frame's origin.
        is Cone -> surface.copy(frame = frame(surface.frame), radius = length(surface.radius))
        is Torus -> surface.copy(frame = frame(surface.frame), major = length(surface.major), minor = length(surface.minor))
        is BSplineSurface -> bSpline(surface)
        is OffsetSurface -> OffsetSurface(bSpline(surface.base), length(surface.distance))
        is Pipe -> pipe(surface)
        is Ruled -> ruled(surface)
        // The patch's reach out of each side is a length per unit of the polygon's own, unitless, distances.
        is SetbackPatch -> surface.sides.map { side(it) ?: return null }.let { SetbackPatch(it, length(surface.scale)) }
        else -> null
    }

    /** [curve] grown, with how its parameter grows: a line's and a traced curve's run by length, a circle's by angle. */
    fun curve(curve: Curve): GrownCurve? = when (curve) {
        is Line -> GrownCurve(Line(point(curve.origin), curve.direction), factor)
        is Circle -> GrownCurve(circle(curve), 1.0)
        is Ellipse -> GrownCurve(Ellipse(frame(curve.frame), length(curve.major), length(curve.minor)), 1.0)
        is TorusSection -> GrownCurve(
            curve.copy(origin = point(curve.origin), major = length(curve.major), minor = length(curve.minor)),
            1.0,
        )
        is Parabola -> GrownCurve(Parabola(point(curve.start), point(curve.control), point(curve.end)), 1.0)
        is BSplineCurve -> GrownCurve(curve.copy(points = curve.points.map(::point)), 1.0)
        is IntersectionCurve -> intersection(curve)?.let { GrownCurve(it, factor) }
        is TouchingBranch -> curve.grown(this)?.let { GrownCurve(it, factor) }
        is ContactCurve -> curve(curve.spine)?.let { spine ->
            surface(curve.surface)?.let { GrownCurve(ContactCurve(spine.curve, it), spine.rate) }
        }
        is NormalFoot -> curve.grown(this)
        is ChordSide -> curve.grown(this)
        // Runs from 0 to 1 across the section, however large.
        is SectionAcross -> curve.grown(this)?.let { GrownCurve(it, 1.0) }
        // Runs by the share of its chord, however large.
        is TubeSeam -> curve(curve.first)?.let { one ->
            curve(curve.second)?.let { other ->
                GrownCurve(
                    TubeSeam(
                        one.curve,
                        other.curve,
                        frame(curve.frame),
                        length(curve.radius),
                        curve.firstSide,
                        curve.secondSide,
                        point(curve.start),
                        point(curve.end),
                    ),
                    1.0,
                )
            }
        }
        // Runs by the angle φ the balls' section turns through.
        is MitreSeam -> GrownCurve(
            MitreSeam(path(curve.first), path(curve.second), frame(curve.frame), length(curve.radius), point(curve.near)),
            1.0,
        )
        // Runs by the angle about its axis; its radius and height grow by length, per radian as well.
        is ConicalSpiral -> GrownCurve(
            ConicalSpiral(
                frame(curve.frame),
                length(curve.rho),
                length(curve.rhoRate),
                length(curve.height),
                length(curve.heightRate),
                curve.span,
            ),
            1.0,
        )
        is EasedSpine -> curve(curve.base)?.let { base ->
            val span = curve.span.start * base.rate..curve.span.endInclusive * base.rate
            // Its lift and spread are directions, the offset they make the eased size times them.
            val bow = curve.bow?.let { it.copy(reach = length(it.reach), pull = length(it.pull)) }
            GrownCurve(EasedSpine(base.curve, curve.lift, curve.spread, easing(curve.size, base.rate), span, bow), base.rate)
        }
        else -> null
    }

    fun circle(circle: Circle) = Circle(frame(circle.frame), length(circle.radius))

    fun intersection(curve: IntersectionCurve): IntersectionCurve? {
        val first = surface(curve.first) ?: return null
        val second = surface(curve.second) ?: return null
        return IntersectionCurve(first, second, curve.trace.grown(this))
    }

    private fun bSpline(surface: BSplineSurface) = surface.copy(net = surface.net.map { row -> row.map(::point) })

    private fun pipe(pipe: Pipe): Pipe? {
        val spine = curve(pipe.spine) ?: return null
        val reference = surface(pipe.reference) ?: return null
        // The radius grows by length; its rate is per unit of the spine's parameter, which grows too.
        return Pipe(
            spine.curve,
            length(pipe.radius),
            reference,
            pipe.seam,
            length(pipe.rate) / spine.rate,
            pipe.law?.let { easing(it, spine.rate) },
        )
    }

    /** Ruled between two curves run together: grown only while their parameters still grow alike. */
    private fun ruled(ruled: Ruled): Ruled? {
        val first = curve(ruled.first) ?: return null
        val second = curve(ruled.second) ?: return null
        val within = ruled.within?.let { it.start * first.rate..it.endInclusive * first.rate }
        return Ruled(first.curve, second.curve, within).takeIf { first.rate == second.rate }
    }

    private fun side(side: PatchSide): PatchSide? = when (side) {
        is RulingSide -> side.copy(curve = circle(side.curve))
        is PlaneSide -> curve(side.curve)?.let { grown ->
            side.copy(curve = grown.curve, from = side.from * grown.rate, to = side.to * grown.rate)
        }
    }

    private fun path(path: PlanarPath): PlanarPath = when (path) {
        is PlanarPath.Straight -> path.copy(line = Line(point(path.line.origin), path.line.direction))
        is PlanarPath.Round -> path.copy(circle = circle(path.circle))
    }
}
