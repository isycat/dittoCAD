package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face

// The solids either side of a round face's whole surface, that a blend's cut is held to ([SectionCut]).

/** What lies on the body's side of the cylinder [face] lies on, or on its other, as far as [held] reaches, its faces named [name]. */
internal fun aroundCylinder(face: Face, held: Body, name: String, bodySide: Boolean, tolerance: Tolerance): Body {
    val surface = face.surface as Cylinder
    val axis = surface.frame.z
    val reach = held.bounds.size.length + (held.bounds.center - surface.frame.origin).length
    val frame = Frame.fromZ(surface.frame.origin - axis * reach, axis)
    val round = Solids.cylinder(surface.radius, 2 * reach, name, frame, tolerance).orFail()
    return if (face.forward == bodySide) round else outside(round, Frame.fromZ(surface.frame.origin, axis), reach, name, tolerance)
}

/**
 * What lies on the body's side of the cone [face] lies on, or on its other, as far as [held] reaches, its faces named
 * [name]: the cone turned whole about its axis from where it is as far as that, short of its apex, where the body lies
 * inside it, and the box about it less that where the body lies outside.
 */
internal fun aroundCone(face: Face, held: Body, name: String, bodySide: Boolean, tolerance: Tolerance): Body {
    val surface = face.surface as Cone
    val reach = held.bounds.size.length + (held.bounds.center - surface.frame.origin).length
    val radiusAt = { h: Double -> surface.radius + surface.slope * h }
    val apex = -surface.radius / surface.slope
    val (low, high) = when {
        apex in -reach..reach && surface.slope > 0.0 -> apex to reach
        apex in -reach..reach -> -reach to apex
        else -> -reach to reach
    }
    // At the apex the cone's side comes to the axis: no rim there.
    val rims = listOf(Vec2(radiusAt(low), low), Vec2(radiusAt(high), high)).filter { it.x > tolerance.linear }
    val outline = listOf(Vec2(0.0, low)) + rims + Vec2(0.0, high)
    val frame = Frame(surface.frame.origin, surface.frame.x, surface.frame.z)
    val upright = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    val inside = Solids.revolve(Profile.polygon(outline), frame, upright, TWO_PI, name, tolerance).orFail()
    return if (face.forward == bodySide) {
        inside
    } else {
        outside(inside, Frame.fromZ(surface.frame.origin, surface.frame.z), reach, name, tolerance)
    }
}

/** The box [reach] each way about [frame]'s origin, square to its z, less [inside], its faces named [name]. */
internal fun outside(inside: Body, frame: Frame, reach: Double, name: String, tolerance: Tolerance): Body {
    val corner = frame.origin - (frame.x + frame.y + frame.z) * reach
    val box = Solids.box(Vec3(2 * reach, 2 * reach, 2 * reach), name, Frame(corner, frame.x, frame.y), tolerance).orFail()
    return Booleans.subtract(box, inside, tolerance).orFail()
}
