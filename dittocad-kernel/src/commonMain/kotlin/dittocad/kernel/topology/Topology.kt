package dittocad.kernel.topology

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.Integrals
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.measureOf
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3

/**
 * The identity of a face across evaluations. A base name says what made the face; a piece of a split face adds what
 * bounds it, so an unrelated edit neither renames the face nor gives its name to another face.
 */
data class FaceName(val value: String) : Comparable<FaceName> {
    override fun compareTo(other: FaceName): Int = value.compareTo(other.value)

    override fun toString(): String = value
}

/** Where a point lies relative to a face or a solid. */
enum class Containment { INSIDE, BOUNDARY, OUTSIDE }

/**
 * A value derived from immutable topology, computed on first use. Two threads may both compute it; either result is
 * the same, so no lock is taken.
 */
internal fun <T> cached(compute: () -> T): Lazy<T> = lazy(LazyThreadSafetyMode.PUBLICATION, compute)

/** A corner of the model. Vertices are compared by identity: two at one position are two until unified. */
class Vertex(val position: Vec3) {
    override fun toString(): String = "Vertex(${position.x}, ${position.y}, ${position.z})"
}

/**
 * A bounded piece of [curve] from parameter [start] to [end], with [start] below [end]. A closed edge has one vertex,
 * so its two ends are the same object.
 */
class Edge(val curve: Curve, val start: Double, val end: Double, val startVertex: Vertex, val endVertex: Vertex) {
    val isClosed: Boolean get() = startVertex === endVertex

    val midpoint: Vec3 get() = curve.point((start + end) / 2)

    /** Tight bounds, from the edge's ends and the curve's axis extremes within its span. */
    val bounds: Aabb by cached {
        val extremes = listOf(Vec3.X, Vec3.Y, Vec3.Z).flatMap(::extremes)
        Aabb.of(listOf(startVertex.position, endVertex.position) + extremes.map(curve::point))
    }

    /** How far the edge's vertices lie from its curve's own ends. */
    internal val endGap: Double by cached {
        maxOf(startVertex.position.distanceTo(curve.point(start)), endVertex.position.distanceTo(curve.point(end)))
    }

    /** The parameters strictly within this edge's span where its curve's height along [axis] has a local extreme. */
    fun extremes(axis: Vec3): List<Double> =
        if (curve.period == null) curve.extremes(axis, start, end) else withinSpan(curve.extremes(axis))

    /** The parameters among [values], moved by whole periods, that lie strictly within this edge's span. */
    fun withinSpan(values: List<Double>): List<Double> {
        val period = curve.period ?: return values.filter { it > start && it < end }
        return values.map { wrapped(it, start, period) }.filter { it > start && it < end }.sorted()
    }

    /** The parameter of the point of this edge nearest [p]. */
    fun parameterOf(p: Vec3): Double {
        val raw = curve.parameter(p)
        val period = curve.period ?: return raw.coerceIn(start, end)
        val within = wrapped(raw, start, period)
        if (within <= end) return within
        val toEnd = within - end
        val toStart = start + period - within
        return if (toEnd < toStart) end else start
    }

    fun distanceTo(p: Vec3): Double = curve.point(parameterOf(p)).distanceTo(p)

    /** The parameter at which the edge passes through [p] between its ends, or null where it does not or only ends there. */
    internal fun passing(p: Vec3, tolerance: Double): Double? {
        val ends = listOf(startVertex, endVertex).any { it.position.distanceTo(p) <= tolerance }
        return parameterOf(p).takeIf { !ends && curve.point(it).distanceTo(p) <= tolerance }
    }

    /** Points along the edge at [count] equal parameter steps, ends included. */
    fun samples(count: Int): List<Vec3> = List(count + 1) { index ->
        when (index) {
            0 -> startVertex.position
            count -> endVertex.position
            else -> curve.point(start + (end - start) * index / count)
        }
    }

    override fun toString(): String = "Edge(${startVertex.position} -> ${endVertex.position}, $curve)"
}

/** One use of an edge by a loop, along the edge when [forward]. */
data class Coedge(val edge: Edge, val forward: Boolean) {
    val startVertex: Vertex get() = if (forward) edge.startVertex else edge.endVertex
    val endVertex: Vertex get() = if (forward) edge.endVertex else edge.startVertex

    /** The curve parameter this use starts from. */
    val startParameter: Double get() = if (forward) edge.start else edge.end

    /** The curve parameter this use ends at. */
    val endParameter: Double get() = if (forward) edge.end else edge.start

    fun reversed() = Coedge(edge, !forward)
}

/** A closed boundary of a face, with the face's interior to its left seen against the face's outward normal. */
data class Loop(val coedges: List<Coedge>) {
    fun reversed() = Loop(coedges.asReversed().map(Coedge::reversed))
}

/**
 * A bounded region of [surface]. The outward normal is the surface's natural normal when [forward], else its opposite.
 * [origins] holds every name this face answers to, [name] among them: merged faces keep all of theirs.
 */
class Face(val surface: Surface, val forward: Boolean, val loops: List<Loop>, val name: FaceName, origins: Set<FaceName> = emptySet()) {
    /** Every name this face answers to: those it is given, and its own, whoever made it. */
    val origins: Set<FaceName> = if (name in origins) origins else origins + name

    val edges: List<Edge> by cached { loops.flatMap { loop -> loop.coedges.map(Coedge::edge) }.distinct() }

    /** Tight bounds: its edges' and, on a surface that swells beyond them, where it does ([boxFrom]). */
    val bounds: Aabb by cached { boxFrom(edges.map(Edge::bounds).reduce(Aabb::union)) }

    /** The boundary in the surface's parameters, by which a face on a surface no plane scans is located. */
    internal val rim: ParameterRim by cached { ParameterRim.of(this) }

    /** How far each edge strays from the surface ([straysOf]). */
    internal val strays: Map<Edge, Double> by cached { straysOf(this) }

    /** What the face adds to its solid's volume, area and moments ([measureOf]), integrated once whichever solids hold it. */
    internal val measure: Integrals by cached { measureOf(this) }

    /** What a check finds of the face alone ([BodyCheck.alone]), found once whichever solids hold it. */
    internal val alone: BodyCheck.Alone by cached { BodyCheck.alone(this) }

    /** The outward unit normal at [p], a point on the face. */
    fun normalAt(p: Vec3): Vec3 {
        val natural = surface.normal(surface.parameters(p))
        return if (forward) natural else -natural
    }

    override fun toString(): String = "Face($name, $surface, forward=$forward, loops=${loops.size})"
}

/**
 * How a body was made from [source] by a rigid [transform] alone, its faces perhaps renamed: its faces, edges and
 * vertices are the source's, in the same order, moved. What is worked out from the source's shape, as its display
 * mesh, holds for it moved.
 */
class Motion(val source: Body, val transform: Transform)

/**
 * A solid: closed oriented faces, in one or more connected shells. An empty body is a valid result of a Boolean. One
 * made by moving another rigidly says so in its [motion].
 */
class Body(val faces: List<Face>, val motion: Motion? = null) {
    val edges: List<Edge> by cached { faces.flatMap(Face::edges).distinct() }

    val vertices: List<Vertex> by cached {
        edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
    }

    val isEmpty: Boolean get() = faces.isEmpty()

    /**
     * How far the solid's edges stray from its faces, and its vertices from its edges, in millimetres. The kernel holds
     * its own to the model's resolution; a file's lie as near as the system that wrote it put them.
     */
    val fit: Double by cached {
        maxOf(faces.maxOfOrNull { face -> face.strays.values.maxOrNull() ?: 0.0 } ?: 0.0, edges.maxOfOrNull { it.endGap } ?: 0.0)
    }

    /** The solid's volume, surface area and centroid, integrated once however often they are asked for. */
    val properties: MassProperties by cached { MassProperties.of(this) }

    val bounds: Aabb by cached { faces.map(Face::bounds).reduce(Aabb::union) }

    /** The boxes holding each whole face, in a tree, to find the faces near a point or a ray without testing them all. */
    internal val faceTree: BoxTree by cached { BoxTree(faces.map { it.extent }) }

    /** Faces grouped by connection through shared edges. */
    val shells: List<List<Face>> by cached {
        val facesOfEdge = faces.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
        faces.fold(emptyList<List<Face>>() to emptySet<Face>()) { (shells, seen), seed ->
            if (seed in seen) {
                shells to seen
            } else {
                val shell = reachable(seed) { face -> face.edges.flatMap(facesOfEdge::getValue) }
                shells + listOf(shell) to seen + shell
            }
        }.first
    }

    fun faceNamed(name: FaceName): Face? = faces.firstOrNull { name in it.origins }

    companion object {
        val EMPTY = Body(emptyList())
    }
}

/** [seed] and everything reachable from it through [neighbours], breadth first. */
internal fun <T> reachable(seed: T, neighbours: (T) -> List<T>): List<T> =
    generateSequence(listOf(seed) to setOf(seed)) { (frontier, seen) ->
        frontier.flatMap(neighbours).filterNot { it in seen }.distinct().takeIf { it.isNotEmpty() }?.let { it to seen + it }
    }.flatMap { it.first }.toList()
