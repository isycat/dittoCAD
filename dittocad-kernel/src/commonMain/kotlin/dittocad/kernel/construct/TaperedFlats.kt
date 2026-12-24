package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.sign

internal class TaperedFlats(private val wall: Double, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun joins(local: List<Face>, open: Set<FaceName>, exposed: (Edge) -> Boolean): List<Body>? {
        val triangle = 3
        val seats = local.asSequence().filter { it.surface is Plane && it.name !in open && it.edges.size == triangle }
        return seats.mapNotNull { seat(it, open) }.filter { exposed(it.edge) }.toList().map { it.fill() ?: return null }
    }

    private class Contact(val edge: Edge, val face: Face)

    private fun seat(flat: Face, open: Set<FaceName>): Seat? {
        val contacts = flat.edges.map { edge ->
            val other = incident(edge).singleOrNull { it !== flat && it.forward && it.name !in open } ?: return null
            Contact(edge, other)
        }
        val root = contacts.singleOrNull { it.face.surface is Cone } ?: return null
        val cone = root.face.surface as Cone
        val n = flat.normalAt(root.edge.midpoint)
        if (!aligned(root.face, root.edge, n) || abs(cone.slope) <= fit.angular) return null
        val round = contacts.singleOrNull { it.face.surface is Cylinder && aligned(it.face, it.edge, n) } ?: return null
        val cross = contacts.single { it !== root && it !== round }
        return seat(root, round, cross, open, n)
    }

    private fun seat(root: Contact, round: Contact, cross: Contact, open: Set<FaceName>, n: Vec3): Seat? {
        val cone = root.face.surface as Cone
        val up = cone.frame.z * -sign(cone.slope)
        val barrel = cross.face.surface as? Cylinder ?: return null
        val roll = round.face.surface as Cylinder
        val x = (n - up * (up dot n)).normalized()
        val frame = section(root.edge.midpoint, roll, barrel, x, up) ?: return null
        val bottom = end(root.face, open, -up)
        val top = end(round.face, open, up)
        val rising = (cross.face.normalAt(cross.edge.midpoint) dot up) > fit.angular
        val tangent = top != null && abs(((top - frame.origin) dot up) - roll.radius) <= fit.linear
        return if (rising && tangent && bottom != null) {
            val height = (bottom - frame.origin) dot up
            Seat(cross.edge, frame, height, roll.radius, barrel, n).takeIf { it.spansWall() }
        } else {
            null
        }
    }

    private fun aligned(face: Face, edge: Edge, direction: Vec3): Boolean = (face.normalAt(edge.midpoint) - direction).length <= fit.angular

    private fun end(side: Face, open: Set<FaceName>, normal: Vec3): Vec3? = side.edges.singleOrNull { edge ->
        incident(edge).any { it.surface is Plane && it.name !in open && aligned(it, edge, normal) }
    }?.midpoint

    private fun section(point: Vec3, roll: Cylinder, barrel: Cylinder, x: Vec3, up: Vec3): Frame? {
        val along = x cross up
        if ((along cross roll.frame.z).length > fit.angular || (x cross barrel.frame.z).length > fit.angular) return null
        val origin = roll.frame.origin + along * ((point - roll.frame.origin) dot along)
        return Frame(origin, x, up)
    }

    private inner class Seat(
        val edge: Edge,
        val frame: Frame,
        val bottom: Double,
        val radius: Double,
        val barrel: Cylinder,
        val normal: Vec3,
    ) {
        private val offset = barrel.frame.origin - frame.origin
        private val reach = offset dot frame.z
        private val inner = barrel.radius - wall
        private val round = radius - wall

        fun spansWall(): Boolean {
            val rise = -(offset dot frame.y)
            val above = rise + bottom > fit.linear && bottom < -fit.linear
            val clear = rise + radius < inner - fit.linear && round > fit.linear
            return above && clear && abs(reach) > fit.linear
        }

        fun fill(): Body? {
            val origin = if (reach > 0) frame.origin else frame.origin + frame.z * reach
            val start = Frame(origin, frame.x, frame.y)
            val slab = Solids.extrude(profile(), start, abs(reach), "shell.flat", fit).orNull() ?: return null
            val axis = barrel.frame.z
            val length = slab.bounds.size.length
            val centre = barrel.frame.origin - axis * (offset dot axis)
            val base = Frame(centre - axis * length, barrel.frame.x, barrel.frame.y)
            val core = Solids.cylinder(inner, 2 * length, "shell.core", base, fit).orNull() ?: return null
            return Booleans.subtract(slab, core, fit).orNull()
        }

        // In the plane of the taper the offset line and its tangent arc share the same normal.
        private fun profile(): Profile {
            val n = Vec2(normal dot frame.x, normal dot frame.y)
            val low = Vec2((round - bottom * n.y) / n.x, bottom)
            val outer = Vec2((radius - bottom * n.y) / n.x, bottom)
            val path = listOf(
                Segment.LineTo(n * round),
                Segment.ArcTo(Vec2(0.0, round), Vec2(0.0, 0.0), true),
                Segment.LineTo(Vec2(0.0, radius)),
                Segment.ArcTo(n * radius, Vec2(0.0, 0.0), false),
                Segment.LineTo(outer),
                Segment.LineTo(low),
            )
            return Profile(ProfileLoop.Path(low, path))
        }
    }
}
