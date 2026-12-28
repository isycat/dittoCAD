package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.abs

// Where a fillet consumes the wall, the outer profile and both surviving sides must agree on its inner rim.
internal class ConsumedWalls(
    private val body: Body,
    private val tolerance: Tolerance,
    private val beside: (Face) -> Set<Face> = body::facesBeside,
) {
    private val fit by lazy { tolerance.over(body) }

    fun removed(rounds: List<Round>, closing: Set<FaceName>, deleting: Set<FaceName>): Body? {
        // Restoring the wall changes the supports of a fillet lifted only to reach one underneath.
        if (deleting.isEmpty() || !deleting.containsAll(closing)) return null
        val missing = (closing - rounds.mapTo(mutableSetOf()) { it.face }).takeIf { it.isNotEmpty() } ?: return null
        val gaps = missing.mapNotNull(body::faceOfName).takeIf { it.size == missing.size } ?: return null
        val sides = rounds.flatMapTo(mutableSetOf()) { it.sides.first + it.sides.second }
        val planes = beside(gaps.first()).filter { it.surface is Plane && it.name !in closing }
        val floor = planes.singleOrNull { it.name in sides } ?: return null
        val cap = planes.singleOrNull { it.name !in sides } ?: return null
        return restored(gaps, floor, cap, rounds)
    }

    private class Join(val face: Face, val edge: Edge, val other: Face)

    private class Wall(val surface: Surface, val outer: Face)

    fun restored(gaps: List<Face>, floor: Face, cap: Face, rounds: List<Round>): Body? {
        val move = across(gaps, floor, cap, rounds) ?: return null
        val made = outcomeOf { Resurfacing(body, move, tolerance).result() }.orNull() ?: return null
        return named(made, gaps.mapTo(mutableSetOf()) { it.name })?.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }

    fun across(gaps: List<Face>, floor: Face, cap: Face, rounds: List<Round>): SurfaceMove? {
        val direct = rounds.associateBy { it.face }
        val rims = gaps.associateWith { face -> face.edges.singleOrNull { cap in body.facesOn(it) } ?: return null }
        val joints = gaps.flatMap { face -> joints(face, floor, cap, direct) ?: return null }.distinctBy { it.edge }
        return if (joints.size == gaps.size + 1) inOneRow(joints, rims, floor, cap, rounds) else null
    }

    private fun inOneRow(joints: List<Join>, rims: Map<Face, Edge>, floor: Face, cap: Face, rounds: List<Round>): SurfaceMove? {
        if (joints.count { it.other !in rims } != 2 || joints.any { it.other !in rims && it.other.surface !is Plane }) return null
        val ends = joints.filter { it.other !in rims }
        val lifted = rounds.mapTo(mutableSetOf()) { it.face }
        val outside = beside(cap).filter { it !in rims && it.name !in lifted && it !== floor }
        val widths = outside.mapNotNull { widthBetween(ends.first().other, it) }
        val profile = widths.mapNotNull { profile(it, outside, rims, ends) }.singleOrNull() ?: return null
        val walls = rims.keys.associate { it.name to profile.getValue(it.name) }
        val seams = seamLines(joints, profile, cap) ?: return null
        val rails = rounds.flatMapTo(mutableSetOf()) { it.rails } + ends.map { it.edge }
        return Across(walls, seams, Unrounding(lifted, rails))
    }

    private fun seamLines(joints: List<Join>, profile: Map<FaceName, Wall>, cap: Face): Map<Set<FaceName>, Line>? {
        val seams = joints.associate { joint ->
            val pair = setOf(joint.face.name, joint.other.name)
            val one = profile.getValue(joint.face.name)
            val two = profile.getValue(joint.other.name)
            if (two.outer !in beside(one.outer)) return null
            pair to (seam(one.surface, two.surface, joint.edge, cap) ?: return null)
        }
        return seams.takeIf { it.size == joints.size }
    }

    private fun joints(face: Face, floor: Face, cap: Face, direct: Map<FaceName, Round>): List<Join>? {
        val foot = face.edges.singleOrNull { floor in body.facesOn(it) } ?: return null
        if (!smoothAlong(foot, face, floor, fit)) return null
        return face.edges.mapNotNull { edge ->
            val next = body.facesOn(edge).singleOrNull { it !== face } ?: return null
            if (next === floor || next === cap) return@mapNotNull null
            val wall = wallBeside(next, floor, direct) ?: return null
            Join(face, edge, wall)
        }.takeIf { it.size == 2 }
    }

    private fun wallBeside(next: Face, floor: Face, direct: Map<FaceName, Round>): Face? {
        val round = direct[next.name] ?: return next
        val supports = round.sides.first + round.sides.second
        if (floor.name !in supports) return null
        return supports.singleOrNull { it != floor.name }?.let(body::faceOfName)
    }

    private fun widthBetween(inside: Face, outside: Face): Double? {
        val inner = inside.surface as? Plane ?: return null
        val outer = outside.surface as? Plane ?: return null
        val p = inner.frame.origin
        if ((inside.normalAt(p) + outside.normalAt(p)).length > fit.angular) return null
        return depth(outer, outside.forward, p).takeIf { it > fit.linear }
    }

    private fun depth(surface: Surface, forward: Boolean, p: Vec3) = if (forward) -surface.signedDistance(p) else surface.signedDistance(p)

    private fun profile(width: Double, outside: List<Face>, rims: Map<Face, Edge>, ends: List<Join>): Map<FaceName, Wall>? {
        val walls = ends.associate { join ->
            val inner = join.other
            val outer = outside.singleOrNull { face ->
                val measured = widthBetween(inner, face) ?: return@singleOrNull false
                abs(measured - width) <= fit.linear
            } ?: return null
            inner.name to Wall(inner.surface, outer)
        }
        val missing = rims.entries.associate { (face, edge) ->
            val outer = outside.singleOrNull { wall -> follows(edge, wall, width) } ?: return null
            face.name to Wall(outer.surface.offset(if (outer.forward) -width else width), outer)
        }
        return (walls + missing).takeIf { profile -> profile.values.map { it.outer }.distinct().size == ends.size + rims.size }
    }

    private fun follows(edge: Edge, outer: Face, width: Double): Boolean {
        val surface = outer.surface
        val offsets = surface is Plane || (surface is Cylinder && outer.forward && surface.radius > width)
        return offsets && listOf(edge.startVertex.position, edge.endVertex.position).all { p ->
            abs(depth(surface, outer.forward, p) - width) <= fit.linear
        }
    }

    private fun seam(a: Surface, b: Surface, edge: Edge, cap: Face): Line? {
        val curves = intersect(a, b, fit) as? SurfaceIntersection.Curves ?: return null
        val line = curves.curves.singleOrNull() as? Line ?: return null
        val top = listOf(edge.startVertex, edge.endVertex).singleOrNull { v ->
            cap in body.facesAt.getValue(v)
        }?.position ?: return null
        return line.takeIf { it.point(it.parameter(top)).distanceTo(top) <= fit.linear }
    }

    private fun named(made: Body, changed: Set<FaceName>): Body? {
        val replaced = changed.associate { name ->
            val face = made.faceOfName(name) ?: return null
            val inner = FaceName("${name.value}.wall")
            if (made.faceCalled(inner) != null) return null
            face to listOf(Face(face.surface, face.forward, face.loops, inner, face.origins))
        }
        return carriedBody(made, replaced, emptyList())
    }

    private class Across(private val walls: Map<FaceName, Wall>, private val seams: Map<Set<FaceName>, Line>, move: SurfaceMove) :
        SurfaceMove by move {
        override fun surfaceOf(face: Face): Surface = walls[face.name]?.surface ?: face.surface

        override fun forwardOf(face: Face): Boolean = walls[face.name]?.let { !it.outer.forward } ?: face.forward

        override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? =
            edge.curve.takeUnless { a.name in walls || b.name in walls }

        override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? = seams[setOf(a.name, b.name)]

        override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? {
            if (faces.none { it.name in walls }) return null
            return faces.firstNotNullOfOrNull { other ->
                val plane = other.surface as? Plane ?: return@firstNotNullOfOrNull null
                val pair = faces.filterNot { it === other }.mapTo(mutableSetOf()) { it.name }
                val line = seams[pair] ?: return@firstNotNullOfOrNull null
                val along = line.direction dot plane.frame.z
                if (along == 0.0) null else line.point(-plane.signedDistance(line.origin) / along)
            }
        }
    }
}
