package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.hypot

// A wall transverse to the opening already clips the cavity on its plane.
internal object PlaneOpening {
    fun flush(face: Face, fit: Tolerance, neighbours: (Edge) -> List<Face>): Boolean {
        val plane = face.surface as? Plane ?: return false
        if (face.loops.size != 1) return false
        return face.loops.single().coedges.all { use ->
            val other = neighbours(use.edge).singleOrNull { it !== face }
            other != null && transverse(plane.frame.z, other, fit) && convex(use, face, other, fit)
        }
    }

    fun barrel(face: Face, fit: Tolerance, neighbours: (Edge) -> List<Face>): Boolean {
        val cylinder = face.surface as? Cylinder ?: return false
        if (!face.forward || face.loops.size != 2) return false
        return face.loops.all { loop ->
            val use = loop.coedges.singleOrNull() ?: return@all false
            val rim = use.edge
            val other = neighbours(rim).singleOrNull { it !== face } ?: return@all false
            val end = other.surface as? Plane ?: return@all false
            rim.isClosed && rim.curve is Circle && (end.frame.z cross cylinder.frame.z).length <= fit.angular &&
                convex(use, face, other, fit)
        }
    }

    private fun transverse(normal: Vec3, face: Face, fit: Tolerance): Boolean = when (val wall = face.surface) {
        is Plane -> (normal cross wall.frame.z).length > fit.angular
        is Cylinder -> abs(normal dot wall.frame.z) > fit.angular
        is Cone -> {
            val along = abs(normal dot wall.frame.z)
            abs(along - abs(wall.slope) / hypot(1.0, wall.slope)) > fit.angular
        }
        else -> false
    }

    private fun convex(use: Coedge, face: Face, other: Face, fit: Tolerance): Boolean {
        val edge = use.edge
        val tangent = edge.curve.derivative((edge.start + edge.end) / 2.0)
        val outward = (if (use.forward) tangent else -tangent) cross face.normalAt(edge.midpoint)
        return (outward dot other.normalAt(edge.midpoint)) > tangent.length * fit.angular
    }

    fun opens(cavity: Body, opening: Face, made: Body, fit: Tolerance, through: (Vec3) -> Boolean = { true }): Boolean =
        cavity.facesMeeting(opening.bounds, fit.linear).any { patch ->
            patch.surface === opening.surface && patch.forward == opening.forward && patch.interiorPoints().any { p ->
                patch.locate(p, fit) == Containment.INSIDE && opening.locate(p, fit) == Containment.INSIDE &&
                    made.locate(p, fit) == Containment.OUTSIDE && through(p)
            }
        }
}

internal class OpeningDepth(private val body: Body, private val thickness: Double, private val fit: Tolerance) {
    fun through(cavity: Body, made: Body, openings: List<Face>): Boolean = openings.all { face ->
        PlaneOpening.opens(cavity, face, made, fit) { p ->
            val behind = p - face.normalAt(p) * thickness
            body.locate(behind, fit) == Containment.INSIDE && cavity.locate(behind, fit) == Containment.INSIDE &&
                made.locate(behind, fit) == Containment.OUTSIDE
        }
    }
}
