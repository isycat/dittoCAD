package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName

internal class StripOpening private constructor(
    private val frame: Frame,
    private val length: Double,
    private val section: List<Vec2>,
    private val left: FaceName,
    private val right: FaceName,
    private val fit: Tolerance,
) {
    fun meets(floor: Face): Boolean {
        val ends = section.takeLast(2).flatMap { p ->
            val corner = frame.origin + frame.x * p.x + frame.y * p.y
            listOf(corner, corner + frame.z * length)
        }
        val vertices = floor.loops.singleOrNull()?.coedges?.map { it.startVertex.position }.orEmpty()
        return vertices.size == ends.size && floor.edges.all { it.curve is Line } &&
            ends.all { p -> vertices.any { it.distanceTo(p) <= fit.linear } }
    }

    fun passage(name: String): Body = Solids.extrude(Profile.polygon(section), frame, length, name, fit).orFail()

    fun names(name: String, behind: (FaceName) -> FaceName): Map<FaceName, FaceName> {
        val leftSide = section.lastIndex
        return mapOf(
            FaceName("$name.${ExtrusionRoles.side(0, leftSide - 2)}") to behind(right),
            FaceName("$name.${ExtrusionRoles.side(0, leftSide)}") to behind(left),
        )
    }

    private class Side(val edge: Edge, val wall: Face, val normal: Vec3) {
        val delta = edge.endVertex.position - edge.startVertex.position

        fun smooth(out: Vec3, fit: Tolerance): Boolean =
            (wall.surface is Cone || wall.surface is Cylinder) && (out - normal).length <= fit.angular
    }

    private class Strip(val frame: Frame, val length: Double, val width: Double)

    companion object {
        fun between(face: Face, thickness: Double, fit: Tolerance, incident: (Edge) -> List<Face>): StripOpening? {
            val rectangle = face.loops.size == 1 && face.edges.size == 4 && face.edges.all { it.curve is Line }
            if (face.surface !is Plane || !rectangle) return null
            val out = face.normalAtMiddleOf(face.edges.first())
            val sides = face.edges.mapNotNull { edge ->
                incident(edge).singleOrNull { it !== face }?.let { Side(edge, it, it.normalAtMiddleOf(edge)) }
            }
            val (ends, walls) = sides.partition { it.smooth(out, fit) }
            if (ends.size != 2 || walls.size != 2 || walls.any { it.wall.surface !is Plane }) return null
            return strip(walls, ends, out, fit)?.let { section(face, walls, it, thickness, fit) }
        }

        private fun strip(walls: List<Side>, ends: List<Side>, out: Vec3, fit: Tolerance): Strip? {
            val (a, b) = walls
            val width = a.edge.midpoint.distanceTo(b.edge.midpoint)
            if (width <= fit.linear) return null
            val across = (b.edge.midpoint - a.edge.midpoint) / width
            val along = across cross -out
            val length = a.delta.length
            fun parallel(v: Vec3, axis: Vec3, size: Double) = minOf((v - axis * size).length, (v + axis * size).length) <= fit.linear
            if (walls.any { !parallel(it.delta, along, length) } || ends.any { !parallel(it.delta, across, width) }) return null
            return Strip(Frame(a.edge.midpoint - along * (length / 2), across, -out), length, width)
        }

        private fun section(face: Face, walls: List<Side>, strip: Strip, thickness: Double, fit: Tolerance): StripOpening? {
            val (a, b) = walls
            val frame = strip.frame
            val l = -(a.normal dot frame.x)
            val r = b.normal dot frame.x
            if (minOf(l, r) <= fit.angular || walls.any { (it.normal dot frame.y) >= -fit.angular }) return null
            // At depth y the offset of each side reaches (thickness - y cos(angle)) / sin(angle) into the strip.
            fun left(y: Double) = (thickness + y * (a.normal dot frame.y)) / l
            fun right(y: Double) = strip.width - (thickness + y * (b.normal dot frame.y)) / r
            val mouth = right(0.0) - left(0.0)
            val base = right(thickness) - left(thickness)
            if (mouth < -fit.linear && base > fit.linear) {
                // Overlapping walls meet inside the part and leave a triangular end on the cavity.
                val depth = thickness * -mouth / (base - mouth)
                val tip = Vec2(left(depth), depth)
                val wedge = listOf(tip, Vec2(right(thickness), thickness), Vec2(left(thickness), thickness))
                return StripOpening(frame, strip.length, wedge, a.wall.name, b.wall.name, fit)
            }
            if (mouth <= fit.linear) {
                fail(
                    FailureKind.INVALID_INPUT,
                    "the walls behind ${a.wall.name} and ${b.wall.name} meet across ${face.name}",
                    faces = listOf(face.name, a.wall.name, b.wall.name),
                    remedy = "use thinner walls",
                )
            }
            val profile = listOf(
                Vec2(left(0.0), 0.0),
                Vec2(right(0.0), 0.0),
                Vec2(right(thickness), thickness),
                Vec2(left(thickness), thickness),
            )
            return StripOpening(frame, strip.length, profile, a.wall.name, b.wall.name, fit)
        }
    }
}
