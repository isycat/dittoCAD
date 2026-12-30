package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over

// Where a polygon touches a shaft each flat and the shaft gain a common edge when a shoulder moves.
internal class TangentShoulder(private val body: Body, asked: Tolerance, private val neighbours: (Edge) -> List<Face> = body::facesOn) {
    private val tolerance = asked.over(body)

    fun shifted(face: Face, by: Vec3): Body? {
        val plane = face.surface as? Plane ?: return null
        if (face.loops.size != 1 || face.edges.count { it.curve is Line } != 2 || by.length <= tolerance.linear) return null
        if ((by cross plane.frame.z).length > tolerance.linear) return null
        val edge = face.edges.singleOrNull { it.curve !is Line }?.takeIf { it.curve is Circle } ?: return null
        val shaft = across(face, edge) ?: return null
        val drum = shaft.surface as? Cylinder ?: return null
        if ((drum.frame.z cross plane.frame.z).length > tolerance.angular) return null
        val moved = outcomeOf { make(face, edge, shaft, plane, by) }.orNull() ?: return null
        return moved.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun across(face: Face, edge: Edge) = neighbours(edge).singleOrNull { it !== face }

    private fun make(face: Face, edge: Edge, shaft: Face, plane: Plane, by: Vec3): Body? {
        val vertices = listOf(edge.startVertex, edge.endVertex)
        return tangentWalls(face, edge, vertices, shaft)?.let { walls ->
            Shoulder(face, plane, shaft, walls.values, by).moved(vertices, walls.keys)
        }
    }

    private fun tangentWalls(face: Face, edge: Edge, vertices: List<Vertex>, shaft: Face): Map<Edge, Face>? {
        val walls = face.edges.filterNot { it === edge }.associateWith { across(face, it) ?: return null }
        if (walls.values.any { it.surface !is Plane }) return null
        val corners = walls.map { (side, wall) ->
            val corner = vertices.singleOrNull { it === side.startVertex || it === side.endVertex } ?: return null
            val n = wall.normalAt(corner.position)
            val m = shaft.normalAt(corner.position)
            if ((n dot m) <= 0.0 || (n cross m).length > tolerance.angular) return null
            corner
        }
        return walls.takeIf { corners.toSet().size == vertices.size }
    }

    private inner class Shoulder(val face: Face, val plane: Plane, val shaft: Face, val walls: Collection<Face>, val by: Vec3) {
        fun moved(vertices: List<Vertex>, sides: Set<Edge>): Body? {
            val tip = face.loops.single().coedges.map { it.startVertex }.singleOrNull { it !in vertices } ?: return null
            val along = body.facesAt[tip].orEmpty()
                .flatMapTo(LinkedHashSet()) { it.edges }
                .filter { it.startVertex === tip || it.endVertex === tip }
                .singleOrNull { it !in sides } ?: return null
            val line = along.curve as? Line ?: return null
            if ((line.direction cross plane.frame.z).length > tolerance.angular || !neighbours(along).containsAll(walls)) return null
            return raised(vertices, tip, along, line)
        }

        private fun raised(vertices: List<Vertex>, tip: Vertex, along: Edge, line: Line): Body? {
            val points = (vertices + tip).associateWith { Vertex(it.position + by) }
            val joins = vertices.associateWith { v ->
                Edge(Line(v.position, by.normalized()), 0.0, by.length, v, points.getValue(v))
            }
            val translated = face.edges.associateWith { old ->
                val curve = when (val c = old.curve) {
                    is Circle -> c.copy(frame = c.frame.copy(origin = c.frame.origin + by))
                    is Line -> c.copy(origin = c.origin + by)
                    else -> return null
                }
                Edge(curve, old.start, old.end, points.getValue(old.startVertex), points.getValue(old.endVertex))
            }
            val start = points[along.startVertex] ?: along.startVertex
            val end = points[along.endVertex] ?: along.endVertex
            val a = line.parameter(start.position)
            val b = line.parameter(end.position)
            if (b - a <= tolerance.linear) return null
            val ridge = Edge(line, a, b, start, end)

            fun replaced(use: Coedge): List<Coedge> {
                if (use.edge === along) return listOf(Coedge(ridge, use.forward))
                val fresh = translated[use.edge] ?: return listOf(use)
                return listOfNotNull(
                    joins[use.startVertex]?.let { Coedge(it, true) },
                    Coedge(fresh, use.forward),
                    joins[use.endVertex]?.let { Coedge(it, false) },
                )
            }

            val moved = Plane(plane.frame.copy(origin = plane.frame.origin + by))
            val outline = Loop(face.loops.single().coedges.map { Coedge(translated.getValue(it.edge), it.forward) })
            val cap = Face(moved, face.forward, listOf(outline), face.name, face.origins)
            val near = (walls + shaft).associateWith { side ->
                val loops = side.loops.map { loop -> Loop(loop.coedges.flatMap(::replaced)) }
                listOf(Face(side.surface, side.forward, loops, side.name, side.origins))
            }
            return carriedBody(body, near + (face to listOf(cap)), emptyList())
        }
    }
}
