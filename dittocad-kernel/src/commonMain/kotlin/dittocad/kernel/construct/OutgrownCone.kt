package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.pieceName
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.coneLainOn
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * A cone's face that carries a rounded edge on, moved out past the faces beside it: beyond the flat face the two share
 * the cone's offset is filled, and short of it the rounded edge runs on as it was until it leaves that offset.
 */
internal class OutgrownCone(private val body: Body, private val picked: Face, asked: Tolerance) {
    private val tolerance = asked.over(body)

    fun moved(distance: Double): Body? {
        if (distance <= tolerance.linear || picked.loops.size != 1) return null
        val edges = edgesCarriedOn().ifEmpty { return null }
        val landing = body.coneOutside(picked)?.offset(distance) as? Cone ?: return null
        return edges.firstNotNullOfOrNull { Growth(landing, it).made() }
    }

    private fun beside(face: Face, edge: Edge): Face? = body.facesOn(edge).singleOrNull { it !== face }

    private fun edgesCarriedOn(): List<Rounded> = picked.edges.filter { it.curve !is Line }.flatMap { edge ->
        val strip = beside(picked, edge)?.takeIf { it.surface is Cylinder } ?: return@flatMap emptyList()
        val flats = strip.edges.filter { it.curve is Line }.mapNotNull { side -> beside(strip, side)?.takeIf { touches(strip, side, it) } }
        flats.filter { flat -> picked.edges.any { beside(picked, it) === flat } }.flatMap { floor ->
            flats.filter { it !== floor }.map { Rounded(strip, edge, floor, it) }
        }
    }

    private fun touches(strip: Face, side: Edge, flat: Face): Boolean {
        val round = strip.surface as Cylinder
        val centre = side.midpoint - strip.normalAtMiddleOf(side) * round.radius
        val apart = (flat.surface as? Plane)?.signedDistance(centre) ?: return false
        return abs(abs(apart) - round.radius) <= tolerance.linear && round.frame.offAxis(centre) <= tolerance.linear
    }

    /** The [strip] of a rounded edge that ends at [edge], between the flat faces [floor], beside the picked face, and [roof]. */
    private inner class Rounded(val strip: Face, edge: Edge, val floor: Face, val roof: Face) {
        private val round = strip.surface as Cylinder
        private val outOfFloor = floor.normalAt(floor.edges.first().midpoint)
        private val onward = round.frame.z.let { if ((picked.bounds.center - edge.midpoint) dot it > 0.0) it else -it }
        private val start = listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position)
            .minOf { (it - round.frame.origin) dot onward }
        val seam = picked.edges.first { beside(picked, it) === floor }.midpoint
        val section = Frame.fromZ(round.frame.origin + onward * start, onward, outOfFloor)

        private val low = Vec2(round.radius, 0.0)
        private val outOfRoof = roof.normalAt(roof.edges.first().midpoint).let { Vec2(it dot section.x, it dot section.y) }
        private val high = outOfRoof * round.radius
        private val corner = (low + high) * (1.0 / (1.0 + outOfRoof.x))
        private val deep = picked.bounds.size.length
        private val inward = (low - corner) * (deep / low.distanceTo(corner))
        private val upward = (high - corner) * (deep / high.distanceTo(corner))

        /** The sharp edge with the material behind it, as deep as the picked face goes. */
        val whole = listOf(corner, corner + upward, corner + upward + inward, corner + inward)
        val reach = whole.maxOf { hypot(it.x, it.y) }

        /** What the sharp edge has past the rounded one. */
        val shaving = Profile(
            ProfileLoop.Path(
                low,
                listOf(Segment.LineTo(corner), Segment.LineTo(high), Segment.ArcTo(low, Vec2(0.0, 0.0), outOfRoof.y <= 0.0)),
            ),
        )
    }

    private inner class Growth(private val landing: Cone, private val edge: Rounded) {
        private val axis = landing.frame.z
        private val apex = landing.frame.origin - axis * (landing.radius / landing.slope)
        private val name = "${picked.name.value}~grown"

        fun made(): Body? {
            val length = lengthWithin() ?: return null
            val solid = solid(length)
            val within = { tool: Body -> Booleans.intersect(solid, tool, tolerance).orFail() }
            val sharp = run(Profile.polygon(edge.whole), length, "edge")
            val grown = Booleans.union(within(pastFloor(solid)), within(sharp), tolerance).orFail()
            // The cone passes through hollows further in too: only the gap the picked face bounds is filled.
            val (gap, hollows) = Booleans.subtract(grown, body, tolerance).orFail().pieces(tolerance)
                .partition { it.locate(edge.seam, tolerance) == Containment.BOUNDARY }
            if (gap.size != 1) return null
            val filled = hollows.fold(Booleans.union(body, grown, tolerance).orFail()) { all, hollow ->
                Booleans.subtract(all, hollow, tolerance).orFail()
            }
            val made = Booleans.subtract(filled, within(run(edge.shaving, length, "shaving")), tolerance).orFail()
            return named(made)?.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
        }

        /** [made] with its new faces named after the faces whose surfaces they lie on; null where one lies on none of those. */
        private fun named(made: Body): Body? {
            val updated = LinkedHashMap<Face, Face>()
            for (face in made.facesSince(body)) {
                if (face.origins.none { body.faceNamed(it) != null }) {
                    val source = sourceOf(face) ?: return null
                    updated[face] = Face(face.surface, face.forward, face.loops, source.first, setOf(source.second.name))
                }
            }
            if (updated.isEmpty()) return made
            val replaced = LinkedHashMap<Face, List<Face>>()
            updated.values.mapTo(LinkedHashSet()) { it.name }.forEach { targetName ->
                disambiguateInto(made, targetName, updated, replaced)
            }
            return carriedBody(made, replaced, emptyList())
        }

        private fun disambiguateInto(made: Body, targetName: FaceName, updated: Map<Face, Face>, replaced: MutableMap<Face, List<Face>>) {
            val renamedTo = updated.entries.filter { it.value.name == targetName }.map { it.key }
            val same = (made.facesCalled(targetName).filter { it !in updated } + renamedTo).distinct()
            if (same.size == 1) {
                val only = same.single()
                updated[only]?.let { replaced[only] = listOf(it) }
            } else {
                same.sortedWith(compareBy({ it.bounds.minX }, { it.bounds.minY }, { it.bounds.minZ }))
                    .forEachIndexed { index, old ->
                        val base = updated[old] ?: old
                        val renamed = FaceName("$targetName#$index")
                        replaced[old] = listOf(Face(base.surface, base.forward, base.loops, renamed, base.origins))
                    }
            }
        }

        private fun sourceOf(face: Face): Pair<FaceName, Face>? {
            val at = face.edges.first().midpoint
            if (face.surface is Cone && face.surface.coincidesWith(landing, tolerance, at)) {
                val out = face.normalAt(at) dot landing.normal(landing.parameters(at)) > 0.0
                return (if (out) picked.name else pieceName(picked.name, listOf(edge.strip.name))) to picked
            }
            val wall = listOf(edge.strip, edge.floor, edge.roof).firstOrNull { face.surface.coincidesWith(it.surface, tolerance, at) }
                ?: return null
            val alike = face.normalAt(at) dot wall.normalAt(at) > 0.0
            return (if (alike) wall.name else pieceName(wall.name, listOf(picked.name))) to wall
        }

        // The rounded edge leaves the cone where its axis leaves the cone widened by all that lies round that axis.
        private fun lengthWithin(): Double? {
            val cosine = 1.0 / hypot(1.0, landing.slope)
            val from = edge.section.origin - (apex - axis * (edge.reach / (landing.slope * cosine)))
            val along = edge.section.z
            val square = cosine * cosine
            val a = (along dot axis) * (along dot axis) - square
            val b = (from dot axis) * (along dot axis) - square * (from dot along)
            val c = (from dot axis) * (from dot axis) - square * (from dot from)
            val root = b * b - a * c
            return if (a < 0.0 && root > 0.0) (-(b + sqrt(root)) / a).takeIf { it > tolerance.linear } else null
        }

        private fun solid(length: Double): Body {
            val high = listOf(0.0, length).maxOf { (edge.section.origin + edge.section.z * it - apex) dot axis } + edge.reach
            val outline = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(high * landing.slope, high), Vec2(0.0, high)))
            val upright = Frame(apex, landing.frame.x, axis)
            return Solids.revolve(outline, upright, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2.0 * PI, name, tolerance).orFail()
        }

        private fun pastFloor(solid: Body): Body {
            val plane = edge.floor.surface as Plane
            val out = edge.section.x
            val span = 2.0 * solid.bounds.size.length
            val under = solid.bounds.center.let { it - out * ((it - plane.frame.origin) dot out) }
            val outline = Profile.rectangle(span, span, Vec2(-span / 2.0, -span / 2.0))
            return Solids.extrude(outline, Frame.fromZ(under, out), span, "$name.floor", tolerance).orFail()
        }

        private fun run(profile: Profile, length: Double, role: String): Body =
            Solids.extrude(profile, edge.section, length, "$name.$role", tolerance).orFail()
    }
}

/** The cone [face] bulges on, widening along its axis; a B-spline strays from it no further than its edges from their faces. */
internal fun Body.coneOutside(face: Face): Cone? {
    val found = when (val surface = face.surface) {
        is Cone -> surface
        is BSplineSurface -> surface.coneLainOn(face.edges.maxOf { strayBy[it] ?: 0.0 })
        else -> null
    }?.takeIf { it.slope != 0.0 } ?: return null
    val at = face.edges.first().midpoint
    val turned = Frame(found.frame.origin, found.frame.x, -found.frame.y)
    val widening = if (found.slope > 0.0) found else found.copy(frame = turned, slope = -found.slope)
    return widening.takeIf { (face.normalAt(at) dot it.normal(it.parameters(at))) > 0.0 }
}
