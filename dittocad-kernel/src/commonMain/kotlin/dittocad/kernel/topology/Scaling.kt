package dittocad.kernel.topology

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TorusSection
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3

/**
 * The body grown [factor] times about [about], the same in every direction, with the same topology and face names: every
 * length times [factor], every angle as it was. Null where a face or an edge lies on a surface or a curve that is not
 * scaled in closed form yet: a plane, cylinder, sphere, cone or torus, and a line, circle, ellipse, a torus's section, a
 * parabola or a B-spline are; what a blend rolls or two surfaces trace where they meet are not. [factor] is positive.
 */
fun Body.scaled(factor: Double, about: Vec3): Body? {
    require(factor > 0.0) { "a body is scaled by a positive factor" }
    val scaling = Scaling(factor, about)
    val surfaces = faces.associateWith { scaling.surface(it.surface) ?: return null }
    val vertices = vertices.associateWith { Vertex(scaling.point(it.position)) }
    val scaledEdges = edges.associateWith { edge ->
        val (curve, rate) = scaling.curve(edge.curve) ?: return null
        Edge(curve, edge.start * rate, edge.end * rate, vertices.getValue(edge.startVertex), vertices.getValue(edge.endVertex))
    }
    return Body(
        faces.map { face ->
            val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(scaledEdges.getValue(it.edge), it.forward) }) }
            Face(surfaces.getValue(face), face.forward, loops, face.name, face.origins)
        },
    )
}

/** Points, frames, surfaces and curves grown [factor] times about [about]. */
private class Scaling(val factor: Double, val about: Vec3) {
    fun point(p: Vec3): Vec3 = about + (p - about) * factor

    fun frame(frame: Frame): Frame = frame.copy(origin = point(frame.origin))

    fun surface(surface: Surface): Surface? = when (surface) {
        is Plane -> Plane(frame(surface.frame))
        is Cylinder -> Cylinder(frame(surface.frame), surface.radius * factor)
        is Sphere -> Sphere(frame(surface.frame), surface.radius * factor)
        // A cone's slope is an angle; its radius is at its frame's origin.
        is Cone -> surface.copy(frame = frame(surface.frame), radius = surface.radius * factor)
        is Torus -> surface.copy(frame = frame(surface.frame), major = surface.major * factor, minor = surface.minor * factor)
        is BSplineSurface -> surface.copy(net = surface.net.map { row -> row.map(::point) })
        else -> null
    }

    /**
     * [curve] grown, with how its parameter grows with it: a line's runs by length, so its edges' ends move out with it;
     * every other here runs by angle or by its own knots, which stay as they were.
     */
    fun curve(curve: Curve): Pair<Curve, Double>? = when (curve) {
        is Line -> Line(point(curve.origin), curve.direction) to factor
        is Circle -> Circle(frame(curve.frame), curve.radius * factor) to 1.0
        is Ellipse -> Ellipse(frame(curve.frame), curve.major * factor, curve.minor * factor) to 1.0
        is TorusSection -> curve.copy(origin = point(curve.origin), major = curve.major * factor, minor = curve.minor * factor) to 1.0
        is Parabola -> Parabola(point(curve.start), point(curve.control), point(curve.end)) to 1.0
        is BSplineCurve -> curve.copy(points = curve.points.map(::point)) to 1.0
        else -> null
    }
}
