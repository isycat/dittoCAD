package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate

/** A box about the tooth a cut is held to: [ways] square to each other, and its [spans] along them. */
private class ToothBox(val ways: List<Vec3>, val spans: List<ClosedFloatingPointRange<Double>>) {
    /** How far [places] lie from the box along the way that parts them most, below nought where none does. */
    fun gapTo(places: List<Vec3>): Double = ways.zip(spans).maxOf { (way, span) ->
        spanOf(places, way).let { maxOf(it.start - span.endInclusive, span.start - it.endInclusive) }
    }
}

private fun spanOf(places: List<Vec3>, way: Vec3): ClosedFloatingPointRange<Double> = places.map { it dot way }.let { it.min()..it.max() }

private fun placesOf(face: Face): List<Vec3> = face.edges.flatMap { edge ->
    listOf(edge.startVertex, edge.endVertex).map(Vertex::position) + edge.midpoint
}

/**
 * [cutter] held to the one tooth [edge] lies on, standing on the round floor [floor] as on a shaft: what of it lies
 * inside the floor is left off, and what lies past the tooth's sides, where a cut carried on over a narrow tooth would
 * come to the teeth beside it. The tooth is the faces that rise out of the floor, reached from the edge's own, but for a
 * flat end square to the shaft, which may be the end of every tooth on it. The box round it has a side square to the
 * floor's radius at the edge, so teeth standing round a shaft lie apart along it. Null where no such box parts the tooth
 * from the rest.
 */
internal fun Body.heldToTooth(cutter: Body, edge: Edge, floor: Face, name: String, tolerance: Tolerance): Body? {
    val shaft = floor.surface as Cylinder
    val reach = maxOf(tolerance.linear, fit)
    val axis = shaft.frame
    val across = { face: Face -> face.surface.let { it is Plane && (it.frame.z cross axis.z).length <= tolerance.angular } }
    val rises = { face: Face -> !across(face) && placesOf(face).any { shaft.signedDistance(it) > reach } }
    val tooth = LinkedHashSet(facesOn(edge).filter(rises))
    val asked = ArrayDeque(tooth)
    while (asked.isNotEmpty()) {
        asked.removeFirst().edges.flatMap(::facesOn).filter { it !in tooth && rises(it) }.forEach {
            tooth += it
            asked += it
        }
    }
    val from = edge.midpoint - axis.origin
    val out = (from - axis.z * (from dot axis.z)).normalized()
    val ways = listOf(out, axis.z cross out, axis.z)
    val places = tooth.flatMap(::placesOf)
    val box = ToothBox(ways, ways.map { spanOf(places, it) })
    val gap = faces.filter { it !in tooth && rises(it) }.minOfOrNull { box.gapTo(placesOf(it)) }
    // Half way to the next tooth, and no further past this one than it is thick: the cut's own far walls are left off.
    val margin = minOf(gap ?: Double.MAX_VALUE, box.spans.minOf { it.endInclusive - it.start }) / 2
    if (margin <= tolerance.linear) return null
    val corner = ways.zip(box.spans).fold(Vec3.ZERO) { at, (way, span) -> at + way * (span.start - margin) }
    val (deep, wide, long) = box.spans.map { it.endInclusive - it.start + 2 * margin }
    val about = Solids.box(Vec3(deep, wide, long), name, Frame(corner, ways[0], ways[1]), tolerance).orFail()
    val held = Booleans.intersect(cutter, about, tolerance).orFail()
    val foot = Frame(axis.origin + axis.z * ((corner - axis.origin) dot axis.z) - axis.z * margin, axis.x, axis.y)
    val inside = Solids.cylinder(shaft.radius, long + 2 * margin, name, foot, tolerance).orFail()
    return Booleans.subtract(held, inside, tolerance).orFail()
}

/**
 * The flat faces [wedge]'s blend of this body has grown past to their wrong side. A contact that lies off its own face
 * left it across an edge, and the face beyond that edge is one: where the blend is added and the contact lies outside
 * it, round an outside corner; where the blend is cut away and the contact lies behind it, round an inside corner. With
 * [rounds], so is a round floor the contact went into, as the shaft a narrow tooth stands on ([heldToTooth]).
 */
internal fun Body.overrun(wedge: Wedge, tolerance: Tolerance, rounds: Boolean = false): List<Face> {
    val outward = if (wedge.concave) 1.0 else -1.0
    val off = { beyond: Face, contact: Vec3 ->
        when {
            beyond.surface is Plane -> ((contact - planeOf(beyond).frame.origin) dot outwardNormal(beyond)) * outward
            rounds && beyond.surface is Cylinder && beyond.forward -> beyond.surface.signedDistance(contact) * outward
            else -> 0.0
        }
    }
    return listOf(wedge.first to wedge.onFirst, wedge.second to wedge.onSecond).flatMap { (face, on) ->
        val reach = LEFT_AT + tolerance.linear
        stationsOf(wedge, on).flatMap { (from, contact) ->
            fun eligible(it: Face) = it !== wedge.first && it !== wedge.second && off(it, contact) > tolerance.linear
            val possible = face.edgesAlong(from, contact, reach).any { facesOn(face.edges[it]).any(::eligible) }
            if (!possible || face.locate(contact, tolerance) != Containment.OUTSIDE) {
                emptyList()
            } else {
                val left = leftAt(face, from, contact, tolerance)
                face.edgeTree.holding(left, reach).map { face.edges[it] }
                    .filter { it.distanceTo(left) <= reach }
                    .flatMap(::facesOn)
                    .filter(::eligible)
                    .sortedWith(inBodyOrder)
            }
        }
    }.distinct()
}

// Every bisection point lies between these rounded endpoints, coordinate by coordinate, even when the segment runs backwards.
private fun Face.edgesAlong(from: Vec3, contact: Vec3, reach: Double): List<Int> {
    val end = from + (contact - from)
    val span = Aabb.of(listOf(from, end))
    return edgeTree.where { box ->
        span.maxX >= box.minX - reach && span.minX <= box.maxX + reach &&
            span.maxY >= box.minY - reach && span.minY <= box.maxY + reach &&
            span.maxZ >= box.minZ - reach && span.minZ <= box.maxZ + reach
    }
}
