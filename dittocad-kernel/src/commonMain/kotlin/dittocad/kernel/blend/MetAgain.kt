package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.locate
import kotlin.math.abs

/**
 * How far [wedge]'s cut round its circular edge is carried on past [end]: halfway to where the circle, or one of those
 * its blend meets its two faces on, comes to [body] again there, nearer than the blend's size: across a groove from the
 * land the edge lies on stands the next land, and a cut carried on by the blend's size would take of it. A blend wider
 * than the groove may pass over the next land's rounded edge and into its face, so its contacts tell of it where the edge
 * does not. Null where none of them comes to the body that near, or the edge is no circle's.
 */
internal fun metAgain(body: Body, wedge: Wedge, end: Vertex, tolerance: Tolerance): Double? {
    val circle = wedge.edge.curve as? Circle ?: return null
    // A trace's box encloses its own ends. A file's vertices can be out by the body's fit.
    val gap = maxOf(body.fit, tolerance.linear)
    val candidates = body.faceLevelsHeld.value.where({ it.grown(gap).contains(end.position, wedge.size) }, body::holds)
    BlendWork.nearGroove(candidates.size)
    val near = candidates.filter { it.bounds.contains(end.position, wedge.size) }.sortedWith(body.inBodyOrder)
    val passes = { along: Circle -> body.passes(along, wedge, end, near, tolerance) }
    val again = passes(circle).firstOrNull { (_, _, inside) -> inside }?.let { (from) -> from / 2 }
    val contacts = listOf(wedge.onFirst, wedge.onSecond).mapNotNull { on ->
        // Past the end the contact's own face may go on, and only then falls away: the gap starts there.
        val left = passes(circle.through(on)).dropWhile { (_, _, inside) -> inside }
        left.firstOrNull()?.let { (out) -> left.firstOrNull { (_, _, inside) -> inside }?.let { (back) -> (out + back) / 2 } }
    }
    return (contacts + listOfNotNull(again)).minOrNull()
}

/** This circle's like about its axis through [p]. */
private fun Circle.through(p: Vec3): Circle {
    val up = frame.z * ((p - frame.origin) dot frame.z)
    return Circle(Frame(frame.origin + up, frame.x, frame.y), (p - frame.origin - up).length)
}

/**
 * The stretches of [along], one of the circles of [wedge], past [end] of its edge as far as the blend is wide, each with
 * how far along the edge's own circle it runs from and to and whether it lies in or on this body. In or out, a circle
 * stays so between the places it crosses the surfaces of the faces [near] it.
 */
private fun Body.passes(
    along: Circle,
    wedge: Wedge,
    end: Vertex,
    near: List<Face>,
    tolerance: Tolerance,
): List<Triple<Double, Double, Boolean>> {
    val edge = wedge.edge
    val radius = (edge.curve as Circle).radius
    val run = wedge.size / radius
    val (at, way) = if (end === edge.endVertex) edge.end to 1.0 else edge.start to -1.0
    val (low, high) = if (way > 0) at to at + run else at - run to at
    val crossed = near.flatMap { face ->
        curveSurfaceContact(along, low, high, face.surface, tolerance).parameters.map {
            abs(it - at) *
                radius
        }
    }
        .filter { it > tolerance.linear && it < wedge.size }.sorted()
    return (listOf(0.0) + crossed + wedge.size).zipWithNext { from, to ->
        Triple(from, to, locate(along.point(at + way * (from + to) / 2 / radius), tolerance) != Containment.OUTSIDE)
    }
}
