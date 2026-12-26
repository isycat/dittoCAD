package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

/** The [round] a rim's ball leaves over [fillet], [up] from it, between the rim rounds of its walls, the first running smoothly into it. */
internal class RimOver(val fillet: Face, val round: Face, val up: Vec3, val first: RimSide, val last: RimSide) {
    val section: Circle = first.section ?: rimUnmet(fillet)
    val sides: List<RimSide> = listOf(first, last)
}

/** A [wall] the fillet meets in [rail] and the [round] of its rim, meeting the round over the fillet smoothly in [arc], on [section]. */
internal class RimSide(val wall: Face, val rail: Edge, val round: Face, val arc: Edge?, val section: Circle?)

internal val Edge.ends: Set<Vertex> get() = setOf(startVertex, endVertex)

internal fun Body.across(edge: Edge, face: Face): Face? = facesOn(edge).singleOrNull { it !== face }

internal fun Body.shared(one: Face, other: Face): List<Edge> = one.edges.filter { across(it, one) === other }

internal fun rimUnmet(fillet: Face): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "the rim round over a fillet does not roll on round it to the next one",
    faces = listOf(fillet.name),
)

/** A [fillet] between flat walls made smaller, its rim's ball rolled on over each face the one above runs smoothly into. */
internal class RimRolledOn(private val body: Body, private val fillet: Face, private val tolerance: Tolerance) {
    /** The body with the fillet at [radius], what lies below the rim made so by [resized]; null where the rim's ball stays on one face. */
    fun result(radius: Double, resized: (Body) -> Body?): Body? {
        val was = (fillet.surface as? Cylinder)?.takeIf { !fillet.forward && radius < it.radius } ?: return null
        val rim = fillet.edges.firstNotNullOfOrNull { rimOver(it, was) } ?: return null
        val roll = RimRoll(body, rim, thinner(rim, was, radius), tolerance).takeIf { it.paths.size > 1 }
        val below = roll?.let { below(rim) }?.let(resized) ?: return null
        return RimClosing(body, rim, below, roll, tolerance).sound()
    }

    /** The cylinder of [radius] that touches both walls where the fillet, [was], does. */
    private fun thinner(rim: RimOver, was: Cylinder, radius: Double): Cylinder {
        val (one, other) = rim.sides.map { it.wall.normalAt(it.rail.midpoint) }
        val by = (one + other) * ((radius - was.radius) / (1.0 + (one dot other)))
        return Cylinder(was.frame.copy(origin = was.frame.origin + by), radius)
    }

    private fun rimOver(end: Edge, was: Cylinder): RimOver? {
        val round = body.across(end, fillet)?.takeIf { it.surface !is Plane } ?: return null
        val rails = fillet.edges.filter { rail -> rail !== end && rail.ends.any(end.ends::contains) }
        val sides = rails.mapNotNull { side(it, end, round) }.sortedBy { it.arc == null }
        val section = sides.firstOrNull()?.section
        val convex = section != null && sides[0].arc?.midpoint?.let { ((it - section.frame.origin) dot round.normalAt(it)) > 0.0 } == true
        if (sides.size != 2 || !convex) return null
        val rail = sides.first().rail
        val top = rail.ends.first { it in end.ends }
        val up = if (((top.position - rail.midpoint) dot was.frame.z) > 0.0) was.frame.z else -was.frame.z
        return RimOver(fillet, round, up, sides.first(), sides.last())
    }

    private fun side(rail: Edge, end: Edge, round: Face): RimSide? {
        val wall = body.across(rail, fillet)?.takeIf { it.surface is Plane } ?: return null
        val beside = round.edges.mapNotNull { body.across(it, round) }.distinct()
        val along = beside.singleOrNull { it !== wall && it !== fillet && body.shared(it, wall).isNotEmpty() } ?: return null
        val arc = body.shared(round, along).singleOrNull()?.takeIf { edge -> edge.ends.any { it in end.ends && it in rail.ends } }
        return RimSide(wall, rail, along, arc, arc?.let { Swept.arcOf(it, tolerance.linear) })
    }

    private fun below(rim: RimOver): Body? {
        val middle = rim.sides.map { it.rail.midpoint }.minBy { it dot rim.up }
        val parts = Splits.byPlane(body, middle, rim.up, RimClosing.CUT, tolerance).orFail()
        return parts.rear.singleOrNull { it.faceCalled(fillet.name) != null }
    }
}
