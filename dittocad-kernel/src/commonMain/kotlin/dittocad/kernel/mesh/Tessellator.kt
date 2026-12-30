package dittocad.kernel.mesh

import dittocad.kernel.Tasks
import dittocad.kernel.check.emptiestGap
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.about
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.refusingFaults
import dittocad.kernel.exact.Predicates
import dittocad.kernel.geometry.AtRest
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.ChordSide
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Closing
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ConicalSpiral
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Forgettable
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.MitreSeam
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TorusSection
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.TubeSeam
import dittocad.kernel.geometry.chords
import dittocad.kernel.geometry.closedSideSweep
import dittocad.kernel.geometry.closings
import dittocad.kernel.geometry.contactLength
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.geometry.ends
import dittocad.kernel.geometry.isFlat
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.geometry.ringBand
import dittocad.kernel.geometry.signedDistance
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Found
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.box
import dittocad.kernel.topology.parametersFrom
import dittocad.numbers.Message
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.round
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Triangles of one face in model space; triangles wind counterclockwise about the outward normal. Its [positions] and
 * [normals] are kept as their numbers ([PackedPoints], [PackedDirections]), each read a vector made anew.
 */
class FaceMesh internal constructor(
    val face: Face,
    positions: List<Vec3>,
    normals: List<Vec3>,
    /** Its triangles' corners, three to a triangle, each the index of its point ([MeshCorners]). */
    val triangles: MeshCorners,
    /** Whether this mesh was made from another's while a drag went on ([Tessellator.mesh]): it is no mesh at rest. */
    val passing: Boolean,
    laid: Laid?,
) {
    constructor(face: Face, positions: List<Vec3>, normals: List<Vec3>, triangles: IntArray, passing: Boolean = false) :
        this(face, positions, normals, MeshCorners.of(triangles), passing, null)

    /** A mesh of [face] whose triangles are another mesh's, [triangles], kept once for both. */
    constructor(face: Face, positions: List<Vec3>, normals: List<Vec3>, triangles: MeshCorners, passing: Boolean = false) :
        this(face, positions, normals, triangles, passing, null)

    internal constructor(face: Face, positions: List<Vec3>, normals: List<Vec3>, triangles: IntArray, passing: Boolean, laid: Laid?) :
        this(face, positions, normals, MeshCorners.of(triangles), passing, laid)

    // Let go at rest unless the face's body is in use ([AtRest]): a mesh no drag patches is made anew if it ever is.
    private val laidKept: KeptLaid? = laid?.let { KeptLaid(it).also(face::keepsLaid) }

    /**
     * How the mesh lies in the chart it was made in, where it keeps that: what a step of a drag patches it by. Let go at
     * rest unless its face's body is in use, as what is worked out of the face is: null then, and a patch makes the mesh
     * anew.
     */
    internal val laid: Laid? get() = laidKept?.laid

    val positions: List<Vec3> = PackedPoints.of(positions)

    val normals: List<Vec3> = PackedDirections.of(normals)

    // The box a mesh this one keeps the points of found already.
    private var boxKept: Aabb? = null

    // Its box and centroid once found, each in a field of its own, as an edge's and a face's are ([Edge.bounds]).
    @Volatile
    private var boxFound: Found<Aabb?>? = null

    @Volatile
    private var centroidFound: Found<Vec3?>? = null

    /** A box round its points, null where it has none: found once for its points, however many edits keep them. */
    val box: Aabb? get() = (boxFound ?: Found(boxKept ?: positions.takeIf { it.isNotEmpty() }?.let(Aabb::of)).also { boxFound = it }).value

    /** This mesh for [face], made anew of the same edges divided as they were: its points, and their box, kept. */
    internal fun keptFor(face: Face): FaceMesh =
        FaceMesh(face, positions, normals, triangles, passing, laid?.on(face)).also { it.boxKept = box }

    /** The middle of its area, each triangle weighed by its own: found once a mesh; null for a face of no area. */
    val centroid: Vec3? get() = (centroidFound ?: Found(centroidOf()).also { centroidFound = it }).value

    private fun centroidOf(): Vec3? {
        var area = 0.0
        var sx = 0.0
        var sy = 0.0
        var sz = 0.0
        val third = TRIANGLE_CORNERS.toDouble()
        for (base in 0 until triangles.size step TRIANGLE_CORNERS) {
            val a = positions[triangles[base]]
            val b = positions[triangles[base + 1]]
            val c = positions[triangles[base + 2]]
            val abx = b.x - a.x
            val aby = b.y - a.y
            val abz = b.z - a.z
            val acx = c.x - a.x
            val acy = c.y - a.y
            val acz = c.z - a.z
            val cx = aby * acz - abz * acy
            val cy = abz * acx - abx * acz
            val cz = abx * acy - aby * acx
            val weight = sqrt(cx * cx + cy * cy + cz * cz)
            area += weight
            sx += ((a.x + b.x + c.x) / third) * weight
            sy += ((a.y + b.y + c.y) / third) * weight
            sz += ((a.z + b.z + c.z) / third) * weight
        }
        return if (area > 0.0) Vec3(sx / area, sy / area, sz / area) else null
    }
}

internal const val TRIANGLE_CORNERS = 3

/** The points along one edge, shared by the meshes of both faces it bounds. */
class EdgePolyline(val edge: Edge, points: List<Vec3>) {
    /** Kept as their numbers ([PackedPoints]): kept as vectors, the RC buggy's edges' points took 16 MB at rest (2026-12-02). */
    val points: List<Vec3> = PackedPoints.of(points)
}

/**
 * A body's display mesh: its faces' and its edges'. One that is another mesh moved rigidly, as a moved body's is, says
 * so in its [motion], so what is worked out from that mesh's shape, as the order its triangles paint in, holds moved.
 */
class BodyMesh(val faces: List<FaceMesh>, val edges: List<EdgePolyline>, val motion: MeshMotion? = null) {
    /** The body as a mesher divided its edges for this mesh, and how it was asked to, where one did ([Tessellator.mesh]). */
    internal var divided: Divided? = null
        internal set

    internal constructor(faces: List<FaceMesh>, edges: List<EdgePolyline>, divided: Divided) : this(faces, edges) {
        this.divided = divided
    }

    /** Where each face's mesh is in [faces], the first of a face: found once a mesh, however many scenes draw it. */
    val faceIndex: Map<Face, Int> by lazy { faces.indices.reversed().associateBy { faces[it].face } }

    /**
     * A box round the mesh, null where it has no points: found once a mesh; a moved mesh's from its source's corners,
     * moved, so moving a body never measures it again.
     */
    val box: Aabb? by lazy {
        motion?.let { moved -> moved.source.box?.let { box -> Aabb.of(box.corners.map(moved.transform::point)) } }
            // Each face's bounded and the boxes joined: all the points put in one list first was the most a part's first
            // placing among the others made.
            ?: faces.mapNotNull { it.box }.reduceOrNull(Aabb::union)
    }

    /** Whether any face's mesh here is one made while a drag went on ([FaceMesh.passing]). */
    val passing: Boolean by lazy { faces.any { it.passing } }
}

/**
 * The [body] a mesher divided the edges of at [rule], its settings: an edge's division turns on its curve, the surfaces
 * of the faces it bounds and the edges of their other loops that come near it alone, so another body's mesh by the same
 * rule takes the division of each edge for which they are the same.
 */
internal class Divided(val body: Body, val rule: List<Double>)

/** The loops of a face an edit changed: those [now] the face has that it had not, and those it [was] bounded by and is not. */
private class Changed(val now: List<Loop>, val was: List<Loop>) {
    companion object {
        fun of(was: Face, now: Face): Changed {
            if (was.loops === now.loops) return Changed(emptyList(), emptyList())
            val before = was.loops.toCollection(LinkedHashSet())
            val after = now.loops.toCollection(LinkedHashSet())
            return Changed(now.loops.filter { it !in before }, was.loops.filter { it !in after })
        }
    }
}

/**
 * Each edge of [body] with the edges of the other loops of each face it bounds, found for an edge when first asked: an
 * edit's mesh asks it of the edges it may keep, and a face of many holes had each hole's edge listed with every other
 * hole's at every mesh, before any was asked.
 */
internal class Beside(body: Body) {
    private val of: Map<Edge, Lazy<List<Edge>>> = body.facesOf.mapValues { (edge, faces) ->
        lazy {
            faces.distinct().flatMap { face ->
                face.loops.filter { loop -> loop.coedges.any { it.edge === edge } }.flatMap { loop ->
                    face.loops.filter { it !== loop }.flatMap { other -> other.coedges.map { it.edge } }
                }
            }.distinct()
        }
    }

    operator fun get(edge: Edge): List<Edge> = of[edge]?.value.orEmpty()
}

/** How a mesh is [source] moved by the rigid [transform]. */
class MeshMotion(val source: BodyMesh, val transform: Transform)

/** What a failure says where meshing stopped on a fault of the kernel's own. */
internal const val MESH_FAULT = "it could not be meshed, the kernel having stopped on a fault of its own"

/**
 * Display meshes within [chordTolerance] millimetres of the exact faces. An edge's division depends on the edge alone, so
 * the meshes of neighbouring faces meet without cracks; curved faces are refined until every triangle is within tolerance.
 * A body's faces are pieces of work that share nothing but its edges' divisions, each made once: [tasks] runs them,
 * side by side where the platform can.
 *
 * A mesh written for another program may be bound further: no triangle side longer than [longestSide] millimetres, and
 * no triangle turned from the surface's normal at any of its corners by more than [normalTurn] radians. Unbound, as a
 * display mesh is, neither is asked.
 */
class Tessellator(
    internal val chordTolerance: Double = 0.01,
    private val maxTurn: Double = PI / DEFAULT_TURN_DIVISOR,
    private val tasks: Tasks = Tasks.ONE_BY_ONE,
    private val longestSide: Double = Double.POSITIVE_INFINITY,
    private val normalTurn: Double = Double.POSITIVE_INFINITY,
) {
    /**
     * [body]'s mesh. Given [previous], the mesh of the body an edit made this one from, a face on the same surface with
     * the same edges, divided at the same points, keeps its mesh from there: a press-pull, a fillet or any edit of one
     * face meshes that face and the faces round it, never the rest of the body again.
     *
     * [passing] says the mesh is shown only until the next one comes, as each step of a drag's is. A face, flat or not,
     * that differs from one of [previous] in a few of its loops is then that face's mesh with the triangles round those
     * loops made again ([MeshPatch]), not the whole face's: it covers the face through the same points of its boundary,
     * in other triangles than a mesh made from nothing has, and says so ([FaceMesh.passing]). A mesh that is not passing
     * keeps no such face's from [previous]: once the drag is over, the face is meshed as from nothing.
     */
    fun mesh(body: Body, previous: BodyMesh? = null, passing: Boolean = false): Outcome<BodyMesh> = outcomeOf {
        refusingFaults(emptyList(), MESH_FAULT) {
            val rims = Rims(body, previous)
            val kept = previous?.let { Kept(it, passing) }
            val faces = tasks.all(body.faces.map { face -> { outcomeOf { kept?.of(face, rims) ?: meshed(face, rims) } } })
            BodyMesh(faces.map { it.orFail() }, body.edges.map { edge -> EdgePolyline(edge, rims.points(edge)) }, rims.divided())
        }
    }

    /**
     * [face]'s mesh; what stops it is said of that face, a fault of the kernel's own on the way as much as a refusal:
     * whoever draws the body draws the rest of it and names the face, and is not stopped.
     */
    private fun meshed(face: Face, rims: Rims): FaceMesh =
        about(face.name, { face.bounds.center }) { refusingFaults(listOf(face.name), MESH_FAULT) { meshFace(face, rims) } }

    /**
     * The face meshes of [previous] by surface, each kept for a face of the same surface and edge points; where the mesh
     * asked for is [passing], a face that differs from one of them in a few loops takes that one's, patched.
     */
    private inner class Kept(private val previous: BodyMesh, private val passing: Boolean) {
        private val points = previous.edges.associate { it.edge to it.points }
        private val bySurface = previous.faces.filter { passing || !it.passing }.groupBy { it.face.surface }

        /** [face]'s mesh as [previous] had it, or that patched, or null where no face there was the same or near it. */
        fun of(face: Face, rims: Rims): FaceMesh? {
            val alike = bySurface[face.surface]?.filter { it.face.forward == face.forward } ?: return carried(face, rims)
            // The very face, its edges divided as they were, is its mesh before: its points need no comparing.
            alike.firstOrNull { old -> old.face === face && face.edges.all { points[it] === rims.points(it) } }?.let { return it }
            sameEdges(face, rims, alike)?.let { return it.keptFor(face) }
            val loops = loopPoints(face, rims::points)
            return rested(face, loops, alike) ?: if (passing) patched(face, loops, alike) else null
        }

        /**
         * The mesh of [alike] for a face made anew of [face]'s very edges, each divided as it was, the points not compared;
         * or of one whose edges run through the same points.
         */
        private fun sameEdges(face: Face, rims: Rims, alike: List<FaceMesh>): FaceMesh? =
            alike.firstOrNull { old -> sameRim(old.face, face, rims) } ?: face.edges.map(rims::points).toSet().let { rim ->
                alike.firstOrNull { old -> old.face.edges.map { points[it] }.toSet() == rim }
            }

        /** [face]'s mesh made from one of [alike] round the loops that changed, as it would be made from nothing ([RestPatch]). */
        private fun rested(face: Face, loops: List<List<Vec3>>, alike: List<FaceMesh>): FaceMesh? = if (bounded || face.tiled) {
            null
        } else {
            alike.firstNotNullOfOrNull { old -> RestPatch.of(face, loops, old, loopPoints(old.face, points::getValue), ::settled) }
        }

        private fun sameRim(old: Face, face: Face, rims: Rims): Boolean {
            val was = old.edges
            val now = face.edges
            return was.size == now.size && now.indices.all { was[it] === now[it] && points[now[it]] === rims.points(now[it]) }
        }

        // The meshes before by their faces' names, where a face moved along one way finds its mesh to carry ([carried]).
        private val byName by lazy { previous.faces.groupBy { it.face.name } }

        /** Where the mesh asked for is [passing], [face]'s as the mesh before of a face of its name, moved as it moved. */
        private fun carried(face: Face, rims: Rims): FaceMesh? {
            // A flat face is meshed with no refining, its mesh from nothing as cheap to make as one carried, and made exactly.
            if (!passing || bounded) return null
            if (face.tiled || face.surface.isFlat(Tolerance.DEFAULT)) return null
            val olds = byName[face.name] ?: return null
            val loops = loopPoints(face, rims::points)
            return olds.firstNotNullOfOrNull { old ->
                val was = loopPoints(old.face, points::getValue)
                carried(old, was, face, loops) ?: reshaped(old, was, face, loops, chordTolerance)
            }
        }

        private fun patched(face: Face, loops: List<List<Vec3>>, alike: List<FaceMesh>): FaceMesh? =
            alike.firstNotNullOfOrNull { old -> MeshPatch.of(face, loops, old, loopPoints(old.face, points::getValue), ::filled) }
    }

    /**
     * What a patch triangulated, [triangulation], [given] the surface's points at its points, held to the surface as a
     * face's whole mesh is: seeded and refined within [pieces], its boundary. Null where it does not come within the
     * tolerance, for the face to be meshed whole.
     */
    private fun filled(triangulation: Triangulation, chart: Chart, given: Map<Vec2, Vec3>, pieces: List<Pair<Vec2, Vec2>>): Placed? {
        val placed = Placed(triangulation, chart, given)
        if (!chart.curved) return placed
        return outcomeOf {
            val refinement = refinement(chart, pieces.map { it.toList() })
            refine(placed, refinement, seeded(placed, pieces, refinement.bound * SEED_SIDE))
            placed
        }.orNull()
    }

    /**
     * The edges [beside] [edge], those of the other loops of each face it bounds, that may come within a gap's reach of
     * it, meeting it at no corner ([Rims.nearest]).
     */
    private fun nearIn(beside: Beside, edge: Edge): List<Edge> = nearIn(beside[edge], edge)

    private fun nearIn(beside: List<Edge>, edge: Edge): List<Edge> {
        val reach = chordTolerance / GAP_SHARE
        val corners = setOf(edge.startVertex, edge.endVertex)
        return beside.filter { other ->
            other !== edge && other.startVertex !in corners && other.endVertex !in corners &&
                other.box.overlaps(edge.box, reach) && !apart(edge, other, reach) && !apart(other, edge, reach)
        }
    }

    /**
     * Whether no point of [edge] comes within [reach] of [other], told by how far [other] is from the middle of [edge]'s
     * box where [other] is a line or a circle, whose nearest point is exact: a round rim's box holds every hole of its
     * face, and each hole was near it by their boxes, so a rim moved divided every hole's edge again and measured each
     * of their points against the rim (Wabeco's round plate).
     */
    private fun apart(edge: Edge, other: Edge, reach: Double): Boolean {
        if (other.curve !is Line && other.curve !is Circle) return false
        val box = edge.box
        return other.distanceTo(box.center) - (box.max - box.min).length / 2 >= reach
    }

    /** What divides an edge besides its curve and the faces it bounds: the mesh's settings. */
    private val rule = listOf(chordTolerance, maxTurn, longestSide, normalTurn)

    /**
     * The edges of one body divided for its mesh, each once however many faces it bounds: both faces' meshes and the
     * edge's own line run through the same points, and a curve dear to divide is asked once. An edge is divided when
     * the first face that it bounds asks, and the other waits for it where the two are meshed side by side.
     */
    private inner class Rims(private val body: Body, previous: BodyMesh? = null) {
        /**
         * The divisions [previous] has of this body's edges that it divided by the same [rule] where nothing an edge's
         * division turns on differs: the surfaces of the faces it bounds, and the edges of their other loops that come
         * near it ([near]). Each of those is divided as it was: an edit of one face divides the edges round what it
         * changed, not every edge of the faces it touched, nor the body's.
         */
        private val kept: Map<Edge, List<Vec3>> by lazy { keptOf(previous) }

        private fun keptOf(previous: BodyMesh?): Map<Edge, List<Vec3>> = previous?.divided?.takeIf { it.rule == rule }?.let { before ->
            val then = before.body.facesOf
            val now = body.facesOf
            // Each face's loops the edit changed, worked out once a face: only through those can what lies near an
            // edge differ, so a hole's edge is held against the moved rim alone, not against every other hole again.
            val changed = LinkedHashMap<Face, Changed>()
            previous.edges.filter { line ->
                val edge = line.edge
                val was = then[edge] ?: return@filter false
                val bounds = now[edge] ?: return@filter false
                was.size == bounds.size && was.indices.all { was[it].surface === bounds[it].surface } &&
                    was.indices.all { k ->
                        val loops = changed.getOrPut(bounds[k]) { Changed.of(was[k], bounds[k]) }
                        sameEdges(nearAmong(loops.was, edge), nearAmong(loops.now, edge))
                    }
            }.associate { it.edge to it.points }
        }.orEmpty()

        // The edges of [loops] but the one [edge] lies in that come near [edge], as [near] finds them among all loops.
        private fun nearAmong(loops: List<Loop>, edge: Edge): List<Edge> {
            if (loops.isEmpty()) return emptyList()
            val beside = loops.filter { loop -> loop.coedges.none { it.edge === edge } }.flatMap { loop -> loop.coedges.map { it.edge } }
            return nearIn(beside, edge)
        }

        // Whether [a] and [b] hold the very same edges.
        private fun sameEdges(a: List<Edge>, b: List<Edge>) = a.size == b.size && a.all { edge -> b.any { it === edge } }

        /**
         * Where an edge passes through a point one of its faces' surfaces closes to, between its ends: the edge is divided
         * there, so the face's chart has the point, which has no u of its own, among its points.
         */
        // Asked only of an edge divided anew: each edge of the body was asked at each mesh, those kept as well.
        private fun passed(edge: Edge): List<Double> = body.facesOf[edge].orEmpty().flatMap { face ->
            meshClosings(face.surface).mapNotNull { edge.passing(it.point, Tolerance.DEFAULT.linear) }
        }

        private val pieces: Map<Edge, Lazy<Double>> = body.edges.associateWith { edge -> lazy { counted(edge) } }
        private val points: Map<Edge, Lazy<List<Vec3>>> = body.edges.associateWith { edge ->
            lazy { kept[edge] ?: placed(edge).also { MeshWork.dividedOne() } }
        }
        private val measured: Map<Edge, Lazy<BSplineCurve.Chords>?> = body.edges.associateWith { edge ->
            (edge.curve as? BSplineCurve)?.let { curve -> lazy { curve.Chords(edge.start, edge.end, chordsOf(edge)) } }
        }

        // Each edge with the edges of the other loops of each face it bounds.
        private val besideOf = Beside(body)
        private val fineness: Map<Edge, Lazy<Fineness>> = body.edges.associateWith { edge -> lazy { nearest(edge) } }

        /** The edges of the other loops of the faces [edge] bounds that may come within a gap's reach of it ([nearest]). */
        private fun near(edge: Edge): List<Edge> = nearIn(besideOf, edge)

        /** What [mesh] tells a later mesh of how this body's edges were divided. */
        fun divided(): Divided = Divided(body, rule)

        /** How finely [edge] is divided: within the mesh's tolerance, or finer where it runs near another loop of a face it bounds. */
        private fun finenessOf(edge: Edge): Fineness = fineness.getValue(edge).value

        /** How many chords a stretch of [edge] of a length and a bend takes, divided as finely as it is ([finenessOf]). */
        private fun chordsOf(edge: Edge): (Double, Double) -> Double = { length, bend ->
            finenessOf(edge).let { fine -> maxOf(chordsFor(length, bend, fine.tolerance), length / fine.longest) }
        }

        /**
         * The mesh's tolerance, or a share of the gap to the nearest edge of another loop of a face [edge] bounds, not
         * meeting it at a corner, where that is less, with chords no longer than the gap: a pocket's rim 0.017 mm inside a screw head's
         * rim, each drawn in chords straying 0.02 mm, crossed it where the face was laid flat, and on a cone a chord
         * straight in the face's chart strays from its edge more the longer it is (Wabeco). Chords that stray less than
         * a third of the gap each cannot cross.
         */
        private fun nearest(edge: Edge): Fineness {
            val reach = chordTolerance / GAP_SHARE
            val others = near(edge)
            if (others.isEmpty()) return Fineness(chordTolerance, longestSide)
            // Only a sample within the reach of the other edge's box can come nearer it than the reach, and a gap as far
            // as that is no gap: a face's outline edge whose box holds its holes had each of its samples measured
            // against each hole's edge, and theirs against it (the most of meshing a file's faces outside their charts).
            val mine = sampled(edge)
            val gap = others.minOf { other ->
                minOf(gapFrom(mine, other, reach), gapFrom(sampled(other), edge, reach))
            }
            // Loops that touch, or all but, are not parted by any chords: a file's own, they are left to the mesh to refuse.
            if (gap >= reach || gap * GAP_SHARE < chordTolerance * FINEST_CHORD) return Fineness(chordTolerance, longestSide)
            return Fineness(gap * GAP_SHARE, minOf(gap * GAP_CHORDS, longestSide))
        }

        /** How near [samples] come to [edge], or [reach] where none comes nearer: those outside its box grown so not measured. */
        private fun gapFrom(samples: List<Vec3>, edge: Edge, reach: Double): Double {
            var least = reach
            for (p in samples) {
                if (!edge.box.contains(p, reach)) continue
                MeshWork.gapMeasured()
                least = minOf(least, edge.distanceTo(p))
            }
            return least
        }

        private fun sampled(edge: Edge): List<Vec3> = List(GAP_SAMPLES + 1) {
            edge.curve.point(edge.start + (edge.end - edge.start) * it / GAP_SAMPLES)
        }

        /** How many pieces [edge] is divided into, before any point a closing surface adds. */
        fun steps(edge: Edge): Double = pieces.getValue(edge).value

        /** A B-spline [edge] measured for its chords, once for their count and for where they end. */
        private fun chords(edge: Edge): BSplineCurve.Chords = checkNotNull(measured.getValue(edge)).value

        /** The curve's points [edge] is divided at, from its start to its end. */
        fun points(edge: Edge): List<Vec3> = points.getValue(edge).value

        private fun placed(edge: Edge): List<Vec3> {
            val through = passed(edge)
            val division = if (through.isEmpty()) division(edge) else (division(edge) + through).distinct().sorted()
            return division.map(edge.curve::point)
        }

        private fun division(edge: Edge): List<Double> {
            // Counted before it is divided, by whichever face asks first: an edge's measure is worked on by one at a time.
            val steps = steps(edge).toInt()
            // A B-spline curve divides itself, stretch by stretch between its creases.
            if (edge.curve is BSplineCurve) return chords(edge).division()
            return List(steps + 1) { edge.start + (edge.end - edge.start) * it / steps }
        }

        /** How many pieces [edge] is divided into, each within the tolerance of the curve, counted before any is made. */
        private fun counted(edge: Edge): Double {
            val span = edge.end - edge.start
            val fine = finenessOf(edge)
            val turnFor = { radius: Double -> minOf(turnFor(radius, fine.tolerance), fine.longest / radius) }
            val chordsFor = chordsOf(edge)
            val steps = when (val curve = edge.curve) {
                is Line -> ceil(edge.curve.point(edge.start).distanceTo(edge.curve.point(edge.end)) / fine.longest)
                is Circle -> ceil(span / turnFor(curve.radius))
                is Ellipse -> ceil(span / turnFor(curve.major))
                is TorusSection -> ceil(span / turnFor(curve.minor))
                is MitreSeam -> ceil(span / turnFor(curve.radius))
                is TubeSeam -> ceil(maxOf(span * PI / 2 / turnFor(curve.radius), span * curve.reach / fine.longest))
                is TouchingBranch -> ceil(curve.chords(edge.start, edge.end, chordsFor))
                is NormalFoot -> ceil(span / (curve.reach / FOOT_STEPS_PER_TURN))
                is ChordSide -> ceil(span / (curve.reach / FOOT_STEPS_PER_TURN))
                is SectionAcross -> ceil(span * SECTION_STEPS)
                is ConicalSpiral -> ceil(span / turnFor(curve.rho + abs(curve.rhoRate) * maxOf(abs(edge.start), abs(edge.end))))
                is EasedSpine -> (1.0 / curve.curvatureBound).let { radius ->
                    ceil(abs(span) * curve.greatestSpeed / (radius * turnFor(radius)))
                }
                is IntersectionCurve -> ceil(curve.chords(edge.start, edge.end, chordsFor))
                // Its speed is least between its ends, so the span times the faster end's speed bounds its length.
                is BSplineCurve -> chords(edge).count
                is Parabola -> {
                    val radius = 1.0 / curve.curvatureBound
                    val length = abs(span) * maxOf(curve.derivative(edge.start).length, curve.derivative(edge.end).length)
                    if (radius.isInfinite()) 1.0 else ceil(length / (radius * turnFor(radius)))
                }
                is ContactCurve -> {
                    val radius = 1.0 / curve.curvatureBound()
                    val length = curve.contactLength(edge.start, edge.end)
                    ceil(length / (radius * turnFor(radius)))
                }
            }
            return max(1.0, steps)
        }
    }

    /** How finely an edge is divided: its chords stray from it by no more than [tolerance], and are no longer than [longest]. */
    private class Fineness(val tolerance: Double, val longest: Double)

    /**
     * How many chords within the tolerance an arc of [length] bending by [curvature] takes: none shorter than a
     * [FINEST_CHORD] of the tolerance, since an arc lies within half its length of its chord however it bends.
     */
    private fun chordsFor(length: Double, curvature: Double, tolerance: Double = chordTolerance): Double = if (curvature <= 0.0) {
        1.0
    } else {
        minOf(length / ((1.0 / curvature) * turnFor(1.0 / curvature, tolerance)), length / (tolerance * FINEST_CHORD))
    }

    /**
     * The turn of an arc of [radius] whose chord strays from it by the tolerance. Its half-angle's sine is taken, not
     * the cosine of the whole: on an arc all but straight the cosine rounds to one, and the turn to nothing.
     */
    private fun turnFor(radius: Double, tolerance: Double = chordTolerance): Double =
        if (tolerance >= radius) maxTurn else minOf(maxTurn, QUARTERS * asin(sqrt(tolerance / (2.0 * radius))))

    private fun meshFace(face: Face, edges: Rims): FaceMesh {
        if (face.tiled) return wholeMesh(face)
        apexFan(face, edges)?.let { return it }
        requireWithinBudget(face, face.edges.sumOf(edges::steps), "on its boundary")
        val rims = loopPoints(face, edges::points)
        val (chart, unwrapped) = charted(face, rims)
        val loops = unwrapped.map { it.loop }
        val drawn = chart.polygons(loops, face, chordTolerance, longestSide)
        val polygons = untangled(drawn, chordTolerance, chart::point)
        val refinement = if (chart.curved || bounded) refinement(chart, polygons) else null
        if (polygons !== drawn) requireSimple(polygons, face, chart)
        val triangulation = Triangulation(polygons.flatten())
        polygons.forEach { polygon ->
            val indices = polygon.map(triangulation::insert)
            indices.indices.forEach { triangulation.constrain(indices[it], indices[(it + 1) % indices.size]) }
        }
        // The boundary's points are the first put in: what refinement adds comes after them.
        val boundary = triangulation.points.size
        triangulation.removeOutside()
        val placed = Placed(triangulation, chart, buildMap { unwrapped.forEach { putAll(it.points) } })
        refinement?.let { refine(placed, it, seeded(placed, pieces(polygons), it.bound * SEED_SIDE)) }
        MeshWork.put(triangulation.points.size)
        // A chart drawn with its axes swapped is the parameters seen in a mirror: its triangles wind the other way.
        val live = triangulation.liveCorners(turned = face.forward == chart.swapped)
        // A mesh of its boundary's points alone, laid as its loops are, is the constrained Delaunay triangulation of them,
        // the same however made: its triangles in their places' order, so one made again round a few loops ([RestPatch])
        // is this one exactly.
        val canonical = !bounded && triangulation.points.size == boundary && polygons == loops
        val (indices, used) = numbered(if (canonical) placesOrdered(live, triangulation.points::get) else live, triangulation.points.size)
        val positions = positions(placed, used, boundary, rims, unwrapped)
        val normals = normalsAt(face, placed, used, positions)
        return FaceMesh(face, positions, normals, indices, passing = false, laid(unwrapped, placed, used, canonical))
    }

    /**
     * The mesh's points at the points [used] of [placed]: a boundary point, one of the first [boundary], its edge's own
     * where that lies off the surface ([welded]), found among the face's points on its edges, [rims], where the loops
     * [unwrapped] have none for it; the surface's elsewhere.
     */
    private fun positions(placed: Placed, used: IntArray, boundary: Int, rims: List<List<Vec3>>, unwrapped: List<Unwrapped>): List<Vec3> {
        val edges = buildMap { unwrapped.forEach { putAll(it.edges) } }
        val feet = buildMap { unwrapped.forEach { putAll(it.points) } }
        val welds by lazy { Welds(rims.flatten(), unwrapped.maxOfOrNull { it.gap } ?: 0.0) }
        return used.map { index ->
            val at = placed.triangulation.points[index]
            when {
                index >= boundary -> placed[index]
                else -> edges[at]?.let { welded(it, feet.getValue(at)) } ?: welds.onEdge(placed[index])
            }
        }
    }

    /**
     * The mesh of a face worked out of its tiles ([Face.tiled]): its tiles' meshes as one, each tile meshed as a face of its own, the circles
     * they meet along divided alike for both.
     */
    private fun wholeMesh(face: Face): FaceMesh {
        val tiles = mesh(Body(face.tiles)).orFail().faces
        val starts = tiles.runningFold(0) { start, tile -> start + tile.positions.size }
        val triangles = tiles.flatMapIndexed { k, tile -> tile.triangles.toList().map { it + starts[k] } }.toIntArray()
        return FaceMesh(face, tiles.flatMap { it.positions }, tiles.flatMap { it.normals }, triangles, passing = false, laid = null)
    }

    /**
     * The normals of [face] at the points [used] of [placed], at [positions]: where a point's parameters are found by a
     * search, the chart already holds them, its normal turned outward; else the surface's own.
     */
    private fun normalsAt(face: Face, placed: Placed, used: IntArray, positions: List<Vec3>): List<Vec3> = if (face.surface.isSearched) {
        used.map { placed.normal(it).let { normal -> if (face.forward) normal else -normal } }
    } else {
        positions.map(face::normalAt)
    }

    /**
     * How a mesh of the points [used] of what was [placed] lies in its chart: which of them each of its face's loops,
     * [unwrapped], runs through, but one that goes round the surface or has a point that is not among them.
     */
    private fun laid(unwrapped: List<Unwrapped>, placed: Placed, used: IntArray, canonical: Boolean): Laid {
        val chart = placed.chart
        val triangulation = placed.triangulation
        val numbers = renumbered(used, triangulation.points.size)
        val runs = unwrapped.map { loop ->
            loop.loop.takeIf { loop.points.size == it.size && !chart.goesRound(it) }
                ?.let { run -> IntArray(run.size) { at -> triangulation.indices[run[at]]?.let(numbers::get) ?: UNPLACED } }
                ?.takeIf { run -> run.none { it < 0 } }
        }
        val feet = if (canonical && chart.curved) used.map(placed::get) else null
        return Laid(chart, used.map(triangulation.points::get), runs, canonical, feet)
    }

    /** The pieces of [polygons], each closed, one after another. */
    private fun pieces(polygons: List<List<Vec2>>): List<Pair<Vec2, Vec2>> =
        polygons.flatMap { polygon -> polygon.indices.map { polygon[it] to polygon[(it + 1) % polygon.size] } }

    /** [face]'s chart and its loops, [rims], laid in it: drawn again with v along x where the loops go round a torus's tube. */
    private fun charted(face: Face, rims: List<List<Vec3>>): Pair<Chart, List<Unwrapped>> {
        val drawn = Chart.of(face, chordTolerance, rims, chordTolerance / tan(maxTurn), even = longestSide.isFinite()) { bend ->
            reachAt(1.0 / bend)
        }
        val laid = rims.map(drawn::unwrap)
        return drawn.roundTube(laid)?.let { across -> across to rims.map(across::unwrap) } ?: (drawn to laid)
    }

    /**
     * A cone's face bounded by one whole circle round its axis, reaching its apex: a fan from the circle's chords to the
     * apex. Its rulings are straight, so each triangle strays from the cone no more than its chord does from the circle,
     * least at the apex; each triangle's corner there takes its own ruling's normal. Null for any other face.
     */
    private fun apexFan(face: Face, edges: Rims): FaceMesh? {
        val cone = face.surface as? Cone ?: return null
        val ring = face.loops.singleOrNull()?.coedges?.singleOrNull()?.takeIf { it.edge.isClosed } ?: return null
        if (cone.slope == 0.0) return null
        val apex = cone.frame.origin - cone.frame.z * (cone.radius / cone.slope)
        val points = coedgePoints(ring, edges.points(ring.edge))
        val positions = points + points.indices.map { apex }
        val normals = points.map(face::normalAt) + points.indices.map { i ->
            face.normalAt((points[i] + points[(i + 1) % points.size]) * HALF)
        }
        // The loop has the face on its left about the outward normal, so the apex lies left of each chord.
        val triangles = points.indices.flatMap { i -> listOf(i, (i + 1) % points.size, points.size + i) }.toIntArray()
        return FaceMesh(face, positions, normals, triangles)
    }

    /** The points each loop of [face] runs through, its edges divided as [divided] has them. */
    private fun loopPoints(face: Face, divided: (Edge) -> List<Vec3>): List<List<Vec3>> =
        face.loops.map { loop -> loop.coedges.flatMap { coedgePoints(it, divided(it.edge)) } }

    private fun coedgePoints(coedge: Coedge, divided: List<Vec3>): List<Vec3> {
        val edge = coedge.edge
        val inner = divided.drop(1).dropLast(1)
        val along = listOf(edge.startVertex.position) + inner + edge.endVertex.position
        return (if (coedge.forward) along else along.asReversed()).dropLast(1)
    }

    /**
     * Puts a point at each corner of a pattern of even triangles of [side] in the chart, row by row, wherever the
     * triangle there strays from the surface, and returns how many. A face that bends all over is then cut into
     * triangles as large as the tolerance allows; the middles of straying triangles alone, round after round, leave
     * some twice as many. No point is put within [SEED_CLEARANCE] of a side from the boundary, whose pieces are given,
     * or of a point already there.
     */
    private fun seeded(placed: Placed, pieces: List<Pair<Vec2, Vec2>>, side: Double): Int {
        if (side.isInfinite() || side <= 0.0) return 0
        val triangulation = placed.triangulation
        var near = triangulation.live.firstOrNull() ?: return 0
        var added = 0
        pattern(pieces, side).forEach { seed ->
            val holder = triangulation.holding(seed, near).takeIf { it >= 0 } ?: return@forEach
            near = holder
            val wanted = clear(holder, seed, triangulation, side * SEED_CLEARANCE) && straying(holder, placed) > chordTolerance
            if (wanted && triangulation.insert(seed, holder) >= 0) {
                near = triangulation.made - 1
                added++
            }
        }
        return added
    }

    /**
     * The corners of even triangles of [side] that lie within [pieces], a boundary's, row by row, each row half a side
     * along from the one before: a row's points lie between the boundary's pieces it crosses, taken in pairs.
     */
    private fun pattern(pieces: List<Pair<Vec2, Vec2>>, side: Double): Sequence<Vec2> {
        val points = pieces.map { it.first }
        val (left, low) = points.minOf { it.x } to points.minOf { it.y }
        val rise = side * EVEN_RISE
        val rows = ((points.maxOf { it.y } - low) / rise).toInt()
        val crossing = crossingRows(pieces, low, rise, rows)
        return (1..rows).asSequence().flatMap { row ->
            val y = low + row * rise
            val shift = left + if (row % 2 == 0) 0.0 else side * HALF
            crossing[row].orEmpty().map { (a, b) -> a.x + (y - a.y) / (b.y - a.y) * (b.x - a.x) }
                .sorted()
                .chunked(2)
                .filter { it.size == 2 }
                .flatMap { (from, to) -> (ceil((from - shift) / side).toInt()..floor((to - shift) / side).toInt()) }
                .map { Vec2(shift + it * side, y) }
        }
    }

    /**
     * The [pieces] that cross each row of a pattern, the rows [rise] apart from [low] up to [rows], in the order they are
     * given: each piece is weighed against the rows its height spans, not every piece against every row. A face's
     * boundary of many pieces and a pattern of many rows were weighed each against each, as many as both multiplied.
     */
    private fun crossingRows(pieces: List<Pair<Vec2, Vec2>>, low: Double, rise: Double, rows: Int): Array<MutableList<Pair<Vec2, Vec2>>?> {
        // A row's list is made when a piece first crosses it: a row no piece crosses holds none.
        val crossing = arrayOfNulls<MutableList<Pair<Vec2, Vec2>>>(rows + 1)
        pieces.forEach { piece ->
            val (a, b) = piece
            // A row either side of the span besides, each weighed as every row was: its height worked out as the row's.
            val first = maxOf(1, floor((minOf(a.y, b.y) - low) / rise).toInt() - 1)
            val last = minOf(rows, ceil((maxOf(a.y, b.y) - low) / rise).toInt() + 1)
            for (row in first..last) {
                MeshWork.weighedOne()
                val y = low + row * rise
                if ((a.y <= y) != (b.y <= y)) (crossing[row] ?: ArrayList<Pair<Vec2, Vec2>>(2).also { crossing[row] = it }) += piece
            }
        }
        return crossing
    }

    /** Whether [p], in triangle [index], lies further than [margin] from its corners and from its sides that are the boundary's. */
    private fun clear(index: Int, p: Vec2, triangulation: Triangulation, margin: Double): Boolean {
        // Corner by corner, number by number: asked of every seed of a pattern, the corners and vectors each made were
        // the most a curved face's meshing made of any one thing.
        val points = triangulation.points
        for (side in 0 until TRIANGLE) {
            val a = points[triangulation.corner(index, side)]
            val b = points[triangulation.corner(index, (side + 1) % TRIANGLE)]
            if (!(p.distanceTo(a) > margin)) return false
            if (triangulation.isConstrained(index, side) && !(nearestGap(p, a, b) > margin)) return false
        }
        return true
    }

    /**
     * Inserts a point in every triangle that strays from the surface, never on the boundary, round after round until
     * none strays. A triangle whose centre cannot be inserted, as one too thin for its centre to fall inside it, is left.
     * [seeds] points were put in before, and count towards the [refinement]'s limit.
     */
    private fun refine(placed: Placed, refinement: Refinement, seeds: Int) {
        val (limit, turns) = refinement.limit to refinement.turns
        val triangulation = placed.triangulation
        val stuck = LinkedHashSet<Int>()
        var added = seeds
        // A triangle strays as far as it did when it was made, so each pass measures only the triangles made since the
        // last: those measured before are within the tolerance, replaced or stuck.
        var measured = 0
        repeat(limit) {
            // Past its own share of points, a triangle turned too far is kept: it turns at a crease or a pole of the surface.
            val turning = added <= turns
            val straying = triangulation.liveFrom(measured).filter {
                it !in stuck && straying(it, placed).let { stray -> stray > chordTolerance && (turning || stray != TURNING) }
            }
            measured = triangulation.made
            if (straying.isEmpty()) return
            straying.forEach { index ->
                val corners = triangulation.triangle(index)?.map(triangulation.points::get) ?: return@forEach
                val known = triangulation.points.size
                triangulation.insert(Vec2(corners.sumOf { it.x } / TRIANGLE, corners.sumOf { it.y } / TRIANGLE), index)
                if (triangulation.points.size == known) stuck += index else added++
            }
            if (added > limit) return requireNear(placed, limit)
        }
        requireNear(placed, limit)
    }

    /**
     * Refuses a mesh refinement ran out of points on, unless each triangle that seems to stray lies near the surface
     * after all. A triangle is measured from the chart's middle, which beside an edge the chart is stretched along, as
     * at a patch's point, lies along the surface from the triangle's own: no point put in brings the two together.
     */
    private fun requireNear(placed: Placed, limit: Int) {
        val near = placed.triangulation.live.all { index ->
            val stray = straying(index, placed)
            stray <= chordTolerance || (stray < TURNING && placed.farthest(index) <= chordTolerance)
        }
        if (!near) refinementFailed(placed.chart.face, limit)
    }

    /**
     * The chord the surface's bend allows in the chart, [bound], nothing where it gives none; refinement's point budget,
     * [limit]; and how many of those points it may put in for triangles turned too far from the surface, [turns].
     */
    private class Refinement(val bound: Double, val limit: Int, val turns: Int = 0)

    /**
     * Refinement's point budget. A triangle no wider than the chart's reach strays less than the tolerance, so a face
     * needs about one point per square of that side over its chart besides its boundary; the budget allows a few times
     * that. A face that would need more points than a mesh may hold is refused before any is inserted. Where the
     * surface gives no bound on its bend, the boundary's pieces measure the reach instead.
     */
    private fun refinement(chart: Chart, polygons: List<List<Vec2>>): Refinement {
        val points = polygons.flatten()
        val heights = points.minOf { it.y }..points.maxOf { it.y }
        val bound = reach(chart, heights, points)
        val reach = bound.takeIf { it > 0.0 } ?: boundaryReach(polygons)
        val cells = ceil((points.maxOf { it.x } - points.minOf { it.x }) / reach) * ceil((heights.endInclusive - heights.start) / reach)
        val needed = points.size + cells + sidesNeeded(chart.face)
        requireWithinBudget(chart.face, needed, "over its surface")
        // Points put in for the turn alone have a share of their own, before the rest's.
        val turns = if (normalTurn.isFinite()) (TURN_ALLOWANCE * needed).toInt() else 0
        return Refinement(bound, (REFINEMENT_ALLOWANCE * needed).toInt() + turns, turns)
    }

    /**
     * About how many points keep every side of [face]'s triangles within [longestSide]: the area of the box round it, which
     * no face in it but one bent to and fro many times exceeds, over an even triangle's of that side. The chart may
     * be stretched, so the face's own size in millimetres measures it.
     */
    private fun sidesNeeded(face: Face): Double {
        if (longestSide.isInfinite()) return 0.0
        val size = face.bounds.max - face.bounds.min
        val area = 2.0 * (size.x * size.y + size.y * size.z + size.z * size.x)
        return ceil(area / (longestSide * longestSide * EVEN_RISE * HALF))
    }

    private fun requireWithinBudget(face: Face, needed: Double, where: String) {
        if (needed <= MAX_FACE_POINTS) return
        fail(
            FailureKind.INVALID_INPUT,
            Message.say(
                "a mesh of ${face.name} within {} of the surface needs about " +
                    "${needed.toLong()} points $where, more than the $MAX_FACE_POINTS one face's mesh may hold",
                Message.Size.Length(chordTolerance),
            ),
            at = listOf(face.bounds.center),
            faces = listOf(face.name),
            fix = Message.of("mesh with a coarser chord tolerance"),
        )
    }

    /** The length in [chart] within which no chord strays from the surface by more than the tolerance, over [heights]. */
    private fun reach(chart: Chart, heights: ClosedFloatingPointRange<Double>, points: List<Vec2>): Double =
        when (val surface = chart.face.surface) {
            is Plane -> Double.POSITIVE_INFINITY
            is Cylinder -> surface.radius * turnFor(surface.radius)
            is Sphere -> surface.radius * turnFor(surface.radius)
            is Torus -> minOf(chart.scaleU * turnFor(surface.major + surface.minor), chart.scaleV * turnFor(surface.minor))
            is Cone -> {
                val radii = listOf(heights.start, heights.endInclusive).map { abs(surface.radius + surface.slope * it / chart.scaleV) }
                // A face reaching its apex bends without bound there: its edges' pieces measure it instead.
                if (radii.min() <= chordTolerance) 0.0 else chart.scaleU * turnFor(radii.max())
            }
            // A ruled surface runs straight from one curve to the other, so it bends no more than they do.
            is Ruled -> reachAt(1.0 / maxOf(surface.first.curvatureBound(), surface.second.curvatureBound()))
            // Measured over a spread of its points where the face lies; the refinement checks every triangle against the surface itself.
            is BSplineSurface, is OffsetSurface -> chart.reach
            // Measured on the chart's own points: the face's bounds would trace its edges' extremes.
            is Pipe -> if (!surface.varies && (surface.spine is BSplineCurve || surface.spine is TouchingBranch)) {
                // A fitted spine gives no bound on its bend, and a branch through a touching point one far too large beside
                // that point: the pipe's own bend is measured at the points instead.
                reachAt(1.0 / points.maxOf { surface.bendAt(chart.point(it)) })
            } else if (!surface.varies) {
                val arc = (heights.start / chart.scaleV)..(heights.endInclusive / chart.scaleV)
                surface.ringBand(arc)?.let { reachAt(1.0 / it.bend) / it.stretch }
                    ?: reachAt(1.0 / surface.curvatureBound(chart.point(points.first()), points.maxOf { it.distanceTo(points.first()) }))
            } else {
                // A canal's bending is taken as its narrowest ball's, or its spine's bend past its widest ball where that is more.
                val radii = points.map { surface.radiusAt(surface.spine.parameter(chart.point(it))) }
                val spineBend = surface.spine.curvatureBound()
                val bend = maxOf(1.0 / radii.min(), spineBend / (1.0 - spineBend * radii.max()))
                // One that narrows to a tip bends without bound there, as a cone does at its apex.
                if (radii.min() <= chordTolerance) 0.0 else reachAt(1.0 / bend)
            }
        }

    /**
     * The median length of the boundary's pieces, for a surface that gives no bound on its bending: its edges were divided
     * by how they bend, so where they bend most the pieces are shortest.
     */
    private fun boundaryReach(polygons: List<List<Vec2>>): Double {
        val lengths = polygons.flatMap { polygon ->
            (polygon + polygon.first()).zipWithNext { a, b -> a.distanceTo(b) }
        }.filter { it > 0.0 }.sorted()
        return lengths[lengths.size / 2]
    }

    /** The length within which an arc of [radius] strays from its chord by less than the tolerance; any length when it is straight. */
    private fun reachAt(radius: Double): Double = if (radius.isInfinite()) Double.POSITIVE_INFINITY else radius * turnFor(radius)

    private fun refinementFailed(face: Face, limit: Int): Nothing = fail(
        FailureKind.LIMIT_EXCEEDED,
        Message.say("the mesh of ${face.name} did not come within {} of the surface in $limit points", Message.Size.Length(chordTolerance)),
        at = listOf(face.bounds.center),
        faces = listOf(face.name),
    )

    /**
     * How far triangle [index] strays from the surface: its middle, and the middles of its sides. Where a surface bends
     * opposite ways, as a ring's inner side or a pipe's inside of a bend, the two bends cancel at a triangle's middle
     * and its sides stray instead, as they do across a crease. A side on the boundary is a piece of an edge, which the
     * edge's own division keeps to its curve: no point put inside the face would part it, so refinement is not asked
     * to. Past the tolerance it strays, however far: what is left unmeasured is measured for the triangles made in its
     * place.
     */
    private fun straying(index: Int, placed: Placed): Double = placed.measured(index) {
        val corners = placed.cornersOf(index)
        if (tooLong(corners, placed)) return@measured Double.POSITIVE_INFINITY
        val stray = (0 until TRIANGLE).fold(placed.straying(corners)) { most, side ->
            val skipped = most > chordTolerance || placed.triangulation.isConstrained(index, side)
            if (skipped) most else maxOf(most, placed.sideStraying(index, side))
        }
        if (stray <= chordTolerance && turning(index, corners, placed)) TURNING else stray
    }

    /** Whether no triangle of what was [placed] strays from the surface: refinement would put no point in. */
    private fun settled(placed: Placed): Boolean = placed.triangulation.live.all { straying(it, placed) <= chordTolerance }

    /** Whether a mesh is bound beyond its chord tolerance, as one written for another program is. */
    private val bounded = longestSide.isFinite() || normalTurn.isFinite()

    /** Whether the triangle through [corners] has a side longer than [longestSide]. */
    private fun tooLong(corners: IntArray, placed: Placed): Boolean = longestSide.isFinite() && longestOf(corners, placed) > longestSide

    private fun longestOf(corners: IntArray, placed: Placed): Double {
        val a = placed[corners[0]]
        val b = placed[corners[1]]
        val c = placed[corners[2]]
        return maxOf(a.distanceTo(b), b.distanceTo(c), c.distanceTo(a))
    }

    /**
     * Whether triangle [index], through [corners], turns from the surface by more than [normalTurn] at a corner inside
     * the face. The boundary is not asked how it turns: a side there is a chord of an
     * edge, which sags from the surface, and a boundary point of a file's face may lie off it, so a point put in nearer
     * either would tilt the triangle more, not less; the edge's own division keeps its pieces within the turn. Nor is a
     * triangle so small that a sag within the tolerance tilts it by the turn, nor a corner where the surface closes to a
     * point, which has no one normal.
     */
    private fun turning(index: Int, corners: IntArray, placed: Placed): Boolean {
        if (normalTurn.isInfinite() || corners.indices.any { placed.triangulation.isConstrained(index, it) }) return false
        val a = placed[corners[0]]
        val b = placed[corners[1]]
        val c = placed[corners[2]]
        val normal = (b - a) cross (c - a)
        // A triangle this small may tilt by that much within the tolerance alone: smaller ones would tilt no less.
        if (normal.length == 0.0 || longestOf(corners, placed) <= chordTolerance / tan(normalTurn)) return false
        val least = cos(normalTurn)
        return corners.filterNot { placed.given(it) || placed.closing(it) }.any { corner ->
            val surface = placed.normal(corner)
            surface.length > 0.0 && abs(normal.normalized() dot surface.normalized()) < least
        }
    }

    private companion object {
        const val DEFAULT_TURN_DIVISOR = 12.0
        const val FOOT_STEPS_PER_TURN = 128.0

        /** Pieces across a chamfer's end, from its contact on one face to the other. */
        const val SECTION_STEPS = 8.0
        const val TRIANGLE = 3

        /** A chord's stray is its arc's radius times twice the squared sine of a quarter of its turn. */
        const val QUARTERS = 4.0

        /** The shortest chord an edge is ever divided into, as a share of the tolerance. */
        const val FINEST_CHORD = 1.0 / 64.0

        /** The share of the gap between two edges of a face each may stray from its chords by: a third, so theirs cannot meet. */
        const val GAP_SHARE = 1.0 / 3.0

        /**
         * The longest chord of an edge near another loop, in gaps: on a Wabeco cone a chord straight in the face's chart
         * strayed 0.028 mm from its edge, a loop 0.019 mm away, where the chord was as long as the curve's bend allows; no
         * longer than eight gaps, the face meshes at every step of the drag (stepDragBench).
         */
        const val GAP_CHORDS = 8.0

        /** The places along an edge its gap to another is asked at. */
        const val GAP_SAMPLES = 64
        const val HALF = 0.5
        const val REFINEMENT_ALLOWANCE = 4.0

        /** The share of refinement's points a mesh bound by a turn may put in for that alone, in points the face needs. */
        const val TURN_ALLOWANCE = 8.0

        /** What a triangle within the tolerance but turned too far from the surface strays by, to refinement. */
        const val TURNING = Double.MAX_VALUE

        /**
         * The side of the even triangles a bending face is seeded with, as a share of the chord the tolerance allows:
         * such a triangle strays most at its middle, a third of its side squared over the bend's radius times two, where
         * a chord strays an eighth, so a side of √(3/4) of the chord strays as much; a little under leaves room for the
         * chart's stretch.
         */
        const val SEED_SIDE = 0.8

        /** How far from the boundary's pieces and from other points a seed is put, as a share of the triangles' side. */
        const val SEED_CLEARANCE = 0.4

        /** The height of an even triangle over its side: √3 / 2. */
        const val EVEN_RISE = 0.8660254037844386

        /** The most points one face's mesh may hold: some two million triangles, past what a display can use. */
        const val MAX_FACE_POINTS = 1 shl 20

        /** In the place of a loop's point among a mesh's: the mesh has no such point. */
        const val UNPLACED = -1
    }
}

/**
 * A face's triangulation in its [chart], with the surface's point at each of its points: found the first time a triangle
 * with that corner is measured and kept by the point's index, since a mesh point is a corner of several triangles. The
 * boundary's were found when its loops were laid in the chart, and are [given].
 */
internal class Placed(val triangulation: Triangulation, val chart: Chart, private val given: Map<Vec2, Vec3>) {
    private val known = ArrayList<Vec3?>(triangulation.points.size)
    private val normals = ArrayList<Vec3?>(triangulation.points.size)

    /** Whether a point's normal is read from the chart: taken with the point, the surface gives both at one evaluation. */
    private val charted = chart.face.surface.isSearched

    /** The surface's point at the triangulation's point [index]. */
    operator fun get(index: Int): Vec3 {
        repeat(triangulation.points.size - known.size) {
            known += null
            normals += null
        }
        return known[index] ?: triangulation.points[index].let { at ->
            given[at] ?: chart.point(at).also { if (charted) normals[index] = chart.normal(at) }
        }.also { known[index] = it }
    }

    /** The points the surface closes to, where it has no one normal. */
    private val closings: List<Vec3> by lazy { meshClosings(chart.face.surface).map { it.point } }

    /** Whether the triangulation's point [index] lies where the surface closes to a point. */
    fun closing(index: Int): Boolean = this[index].let { at -> closings.any { it.distanceTo(at) <= Tolerance.DEFAULT.linear } }

    /** Whether the triangulation's point [index] is one of the boundary's, given before any was put in. */
    fun given(index: Int): Boolean = triangulation.points[index] in given

    /** The surface's normal at the triangulation's point [index], as its chart gives it. */
    fun normal(index: Int): Vec3 = this[index].let {
        normals[index]
            ?: chart.normal(triangulation.points[index]).also { normals[index] = it }
    }

    /**
     * How far the middle of the mesh points [corners], taken flat between them, lies from the surface. Where that is a
     * formula it is asked of the surface itself: the middle may lie along the surface from the chart's middle, which is
     * no straying, and at an apex, where every angle round the axis is one point, the chart's middle is no guide.
     * Elsewhere that distance is a search, far dearer than the mesh it guides: the middle is measured from the chart's
     * middle on the surface, square to the surface there. The middle is summed number by number, as a sum of each
     * coordinate over the corners: asked of every triangle and side a mesh makes.
     */
    fun straying(corners: IntArray): Double {
        MeshWork.measured()
        val count = corners.size.toDouble()
        var x = 0.0
        var y = 0.0
        var z = 0.0
        for (corner in corners) {
            val at = this[corner]
            x += at.x
            y += at.y
            z += at.z
        }
        if (!charted) return abs(chart.face.surface.signedDistance(x / count, y / count, z / count))
        val points = triangulation.points
        return chart.stray(
            Vec3(x / count, y / count, z / count),
            Vec2(
                corners.sumOf { points[it].x } / count,
                corners.sumOf { points[it].y } / count,
            ),
        )
    }

    /** How far triangle [index]'s middle, or that of a side no edge runs along, lies from the point of the surface nearest it. */
    fun farthest(index: Int): Double {
        val corners = cornersOf(index).map(::get)
        val sides = corners.indices.filterNot { triangulation.isConstrained(index, it) }.map {
            listOf(
                corners[it],
                corners[
                    (it + 1) %
                        corners.size,
                ],
            )
        }
        val surface = chart.face.surface
        return (sides + listOf(corners)).maxOf { ends ->
            val middle = ends.reduce(Vec3::plus) / ends.size.toDouble()
            surface.point(surface.parameters(middle)).distanceTo(middle)
        }
    }

    // The corners of the triangle and of the side asked last ([cornersOf], [sideStraying]), written over for each.
    private val triangleCorners = IntArray(TRIANGLE)
    private val sideCorners = IntArray(2)

    /** The points of live triangle [index], written into one array kept for it: good until the next triangle is asked. */
    fun cornersOf(index: Int): IntArray = triangleCorners.also { corners ->
        for (k in 0 until TRIANGLE) corners[k] = triangulation.corner(index, k)
    }

    /** How far each triangle strays, and the middle of each of its three sides, by the triangle's index: not a number until measured. */
    private var triangles = DoubleArray(0)
    private var sides = DoubleArray(0)

    private fun room(index: Int) {
        if (index < triangles.size) return
        // Room at once for every triangle made so far, then twice as much: grown from one, both were copied a dozen
        // times over for each face refined.
        val size = maxOf(index + 1, triangles.size * 2, triangulation.made)
        triangles = triangles.copyOf(size).also { it.fill(Double.NaN, triangles.size) }
        sides = sides.copyOf(size * TRIANGLE).also { it.fill(Double.NaN, sides.size) }
    }

    /** How far triangle [index] strays, as [measure] finds it the first time: a triangle keeps its index and its points. */
    fun measured(index: Int, measure: () -> Double): Double {
        room(index)
        if (triangles[index].isNaN()) triangles[index] = measure()
        return triangles[index]
    }

    /**
     * How far the middle of the side of triangle [index] from its corner [side] to the next strays: measured once for
     * the two triangles the side parts, the second taking it from the first.
     */
    fun sideStraying(index: Int, side: Int): Double {
        room(index)
        val slot = index * TRIANGLE + side
        if (sides[slot].isNaN()) {
            val from = triangulation.corner(index, side)
            val to = triangulation.corner(index, (side + 1) % TRIANGLE)
            sides[slot] = across(index, side, to).takeIf { !it.isNaN() } ?: straying(
                sideCorners.also {
                    it[0] = from
                    it[1] = to
                },
            )
        }
        return sides[slot]
    }

    /** What the triangle across that side of triangle [index] found for it, where it has measured it: there the side starts at [to]. */
    private fun across(index: Int, side: Int, to: Int): Double {
        val other = triangulation.across(index, side)
        if (other < 0 || other >= triangles.size) return Double.NaN
        return (0 until TRIANGLE).firstOrNull { triangulation.corner(other, it) == to }?.let { sides[other * TRIANGLE + it] } ?: Double.NaN
    }

    private companion object {
        const val TRIANGLE = 3
    }
}

/**
 * A face's boundary points as its edges give them. A file's edges lie on its faces only to the file's accuracy, so the
 * face's mesh takes its boundary points from the edges, as its neighbours' meshes do, and not from its surface: the
 * meshes then meet without cracks. [points] are the edges', and [gap] the furthest any of them lies from the surface's
 * point the mesh would put in its place.
 */
private class Welds(points: List<Vec3>, private val gap: Double) {
    private val cell = gap * CELL_GAPS

    // Each cell's points by one number made of the cell's place, no key or list made for a point looked up: the welds
    // made a key for each of 27 cells about each boundary point, and a list of their points, a twelfth of meshing
    // MiniSB's solids (2026-11-20). Cells whose numbers meet share a list: a point of another cell lies beyond the
    // reach of a weld, or is passed over as further than the one nearest.
    private val cells = LinkedHashMap<Long, MutableList<Vec3>>().also { cells ->
        if (gap > WELDED) points.forEach { p -> cells.getOrPut(key(at(p.x), at(p.y), at(p.z))) { ArrayList(1) }.add(p) }
    }

    private fun at(coordinate: Double): Long = floor(coordinate / cell).toLong()

    private fun key(x: Long, y: Long, z: Long): Long = (x * MIX_X) xor (y * MIX_Y) xor z

    /** The edges' point that [p], the surface's point for a boundary point of the chart, stands for; [p] where the edges lie on the surface. */
    fun onEdge(p: Vec3): Vec3 {
        if (cells.isEmpty()) return p
        val x = at(p.x)
        val y = at(p.y)
        val z = at(p.z)
        var nearest: Vec3? = null
        var least = Double.POSITIVE_INFINITY
        for (around in 0 until AROUND) {
            val held = cells[key(x + around / 9 - 1, y + around / 3 % 3 - 1, z + around % 3 - 1)] ?: continue
            for (q in held) {
                val distance = q.distanceTo(p)
                if (distance < least) {
                    least = distance
                    nearest = q
                }
            }
        }
        return nearest?.takeIf { least <= gap * REACH } ?: p
    }

    private companion object {
        const val CELL_GAPS = 4.0
        const val REACH = 1.001

        // A cell and the 26 about it, numbered x, then y, then z, each from one below to one above.
        const val AROUND = 27

        // Large odd numbers that spread the cells' places over a key's bits.
        const val MIX_X = 73_856_093L
        const val MIX_Y = 19_349_663L
    }
}

/** A piece of a polygon's boundary in a chart. */
private class Segment(val from: Vec2, val to: Vec2) {
    val left = minOf(from.x, to.x)
    val right = maxOf(from.x, to.x)
    val low = minOf(from.y, to.y)
    val high = maxOf(from.y, to.y)

    private fun sharesAnEnd(other: Segment) = from == other.from || from == other.to || to == other.from || to == other.to

    /**
     * Whether the two segments cross, each passing strictly through the other: never where one lies wholly above the
     * other, nor where they share an end, as a boundary's neighbours do. The point two share is in line with either,
     * which the exact test has to work out in full, and every piece of a boundary has such a neighbour.
     */
    fun crosses(other: Segment): Boolean = low <= other.high &&
        other.low <= high &&
        !sharesAnEnd(other) &&
        Predicates.orient2d(from, to, other.from) * Predicates.orient2d(from, to, other.to) < 0 &&
        Predicates.orient2d(other.from, other.to, from) * Predicates.orient2d(other.from, other.to, to) < 0

    /** Where this segment meets the line through [other]. */
    fun meeting(other: Segment): Vec2 {
        val direction = to - from
        val otherDirection = other.to - other.from
        return from + direction * (((other.from - from) cross otherDirection) / (direction cross otherDirection))
    }
}

/**
 * The points [surface] closes to whatever its u, as its mesh takes them: a cone's apex and the like ([closings]), and
 * each end of a B-spline patch's v along which it is one point. In the chart such a point is the side of the parameters
 * there, from the u a loop comes to it by to the u it leaves by: held as one point of the chart it had one u for every
 * triangle round it, and none of them came within the tolerance of a patch that bends.
 */
private fun meshClosings(surface: Surface): List<Closing> = when (surface) {
    is BSplineSurface -> surface.pointSides
    is OffsetSurface -> surface.pointSides
    else -> surface.closings()
}

/**
 * [polygon] with each loop it ties in itself narrower than [width] cut away at the crossing: a hole with a sliver's tail,
 * two arcs a two-thousandth of a millimetre apart running from it, drawn in chords crosses itself (four plates of a public
 * KR600 file). A crossing that parts two loops each wider than that is left, for the mesh to refuse.
 */
private fun untangledLoop(polygon: List<Vec2>, width: Double, placed: (Vec2) -> Vec3): List<Vec2> {
    var loop = polygon
    while (loop.size > CORNERS) {
        val segment = { i: Int -> Segment(loop[i], loop[(i + 1) % loop.size]) }
        val crossing = loop.indices.asSequence().flatMap { i ->
            (i + 2 until loop.size).asSequence().filter { j -> (j + 1) % loop.size != i }.map { j -> i to j }
        }.firstOrNull { (i, j) -> segment(i).crosses(segment(j)) } ?: return loop
        val (i, j) = crossing
        val at = segment(i).meeting(segment(j))
        val (outside, inside) = (loop.subList(0, i + 1) + at + loop.subList(j + 1, loop.size)) to (listOf(at) + loop.subList(i + 1, j + 1))
        loop = when {
            narrower(inside, width, placed) -> outside
            narrower(outside, width, placed) -> inside
            else -> return loop
        }
    }
    return loop
}

/**
 * Whether [loop], a chart's, is narrower than [width] all along where it is [placed] on the surface: twice the area it
 * spans over its length, its mean width, is no more. The area is that of the loop as it stands in space, its two sides
 * taken against each other, so a sliver bent round a surface is as narrow as it is flat.
 */
private fun narrower(loop: List<Vec2>, width: Double, placed: (Vec2) -> Vec3): Boolean {
    val at = loop.map(placed)
    val area = at.indices.fold(Vec3.ZERO) { sum, i -> sum + ((at[i] - at.first()) cross (at[(i + 1) % at.size] - at.first())) }.length / 2
    return 2 * area <= width * at.indices.sumOf { at[(it + 1) % at.size].distanceTo(at[it]) }
}

/** [drawn] with each loop untangled, or itself where it crosses nowhere, as nearly every boundary: that one is looked through once. */
private fun untangled(drawn: List<List<Vec2>>, width: Double, placed: (Vec2) -> Vec3): List<List<Vec2>> =
    if (firstCrossing(drawn) == null) drawn else drawn.map { untangledLoop(it, width, placed) }

/** Fails where two segments of [polygons], the boundary of [face] laid flat on [chart], still cross. */
private fun requireSimple(polygons: List<List<Vec2>>, face: Face, chart: Chart) {
    val crossing = firstCrossing(polygons) ?: return
    fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "the boundary of ${face.name} crosses itself where the face is laid flat to be meshed",
        at = listOf(chart.point(crossing)),
        faces = listOf(face.name),
    )
}

/**
 * A point where two segments of [polygons] cross, or null where none do: the triangulation needs boundaries that only
 * meet at their points. Segments are sorted by their left ends, so each is checked only against those it overlaps in x,
 * with the boundary turned to lie its longer way along x: the long sides of a narrow face overlap one another across it.
 */
internal fun firstCrossing(polygons: List<List<Vec2>>): Vec2? {
    val points = polygons.flatten()
    if (points.isEmpty()) return null
    val upright = points.maxOf { it.y } - points.minOf { it.y } > points.maxOf { it.x } - points.minOf { it.x }
    val turned = { p: Vec2 -> if (upright) Vec2(p.y, p.x) else p }
    val segments = polygons.flatMap { polygon ->
        polygon.indices.map { Segment(turned(polygon[it]), turned(polygon[(it + 1) % polygon.size])) }
    }
        .sortedBy { it.left }
    return segments.indices.firstNotNullOfOrNull { i ->
        val one = segments[i]
        var next = i + 1
        while (next < segments.size && segments[next].left <= one.right && !one.crosses(segments[next])) next++
        segments.getOrNull(next)?.takeIf { it.left <= one.right }?.let { turned(one.meeting(it)) }
    }
}

/**
 * One of a surface's parameters laid along a chart's axis: all of it by one scale, or from station to station, each
 * stretch by its own, so that a surface bending more in one place than another is drawn longer there. An axis that
 * [wraps] goes on past its last station as from its first, as a parameter that comes round does; any other goes on as
 * its end stretch runs.
 */
internal class Axis(parameters: List<Double>, places: List<Double>, private val wraps: Boolean = false) {
    constructor(scale: Double) : this(listOf(0.0, 1.0), listOf(0.0, scale))

    private val parameters = parameters.toDoubleArray()
    private val places = places.toDoubleArray()

    /** How far the axis runs from its first station to its last. */
    val length: Double get() = places.last() - places.first()

    /** The axis's length to each unit of its parameter: its scale, where it has one. */
    val scale: Double get() = length / (parameters.last() - parameters.first())

    fun place(parameter: Double): Double = carried(parameter, parameters, places)

    fun parameter(place: Double): Double = carried(place, places, parameters)

    private fun carried(value: Double, from: DoubleArray, to: DoubleArray): Double {
        val span = from.last() - from.first()
        val turns = if (wraps) floor((value - from.first()) / span) else 0.0
        val within = value - turns * span
        val stretch = stretchOf(from, within)
        val share = (within - from[stretch]) / (from[stretch + 1] - from[stretch])
        return to[stretch] + (to[stretch + 1] - to[stretch]) * share + turns * (to.last() - to.first())
    }

    /** The last stretch of [stations], which rise, that starts at or before [value], between [low] and [high]: the first where none does. */
    private tailrec fun stretchOf(stations: DoubleArray, value: Double, low: Int = 0, high: Int = stations.size - 2): Int {
        if (low >= high) return low
        val middle = (low + high + 1) / 2
        return if (stations[middle] <= value) stretchOf(stations, value, middle, high) else stretchOf(stations, value, low, middle - 1)
    }
}

/**
 * A [loop] laid in a chart, the surface's [points] at the places of those of its points that have one of their own, and
 * the furthest any of its points lies from the surface's point for it, [gap].
 */
internal class Unwrapped(val loop: List<Vec2>, val gap: Double, val points: Map<Vec2, Vec3>, val edges: Map<Vec2, Vec3> = emptyMap()) {
    /** The mesh's point for the loop's point laid at [at]: its edge's own where that lies off the surface, else the surface's ([welded]). */
    fun position(at: Vec2): Vec3? = edges[at]?.let { welded(it, points.getValue(at)) }

    /** This loop moved along the chart by [moved]. */
    fun moved(moved: (Vec2) -> Vec2): Unwrapped =
        Unwrapped(loop.map(moved), gap, points.mapKeys { moved(it.key) }, edges.mapKeys { moved(it.key) })

    /** This loop laid [sided], its points where the surface closes to one drawn as sides of the chart. */
    fun sided(sided: List<Vec2>): Unwrapped = Unwrapped(sided, gap, points, edges)
}

/**
 * How a face's mesh lies in the [chart] it was made in: the chart's point at each of the mesh's, its [places], and for
 * each of the face's loops the mesh's points it runs through, in the loop's order, among [loops]; null for a loop the
 * mesh does not run through point for point, as one that goes round the surface, passes a point it closes to, or was a
 * sliver left out. Its places and feet are kept as their numbers ([PackedPlaces], [PackedPoints]).
 */
internal class Laid(
    val chart: Chart,
    places: List<Vec2>,
    val loops: List<IntArray?>,
    val canonical: Boolean = false,
    /** For a [canonical] mesh of a surface that bends, the surface's point at each of the mesh's, as its straying is measured from. */
    feet: List<Vec3>? = null,
) {
    val places: List<Vec2> = PackedPlaces.of(places)

    val feet: List<Vec3>? = feet?.let(PackedPoints::of)

    /**
     * The middle of the mesh's run along the chart's x, found as it is made: a lazy value kept the places given, as
     * vectors, till it was read, 0.79 million of them on the RC buggy at rest (2026-12-01).
     */
    val middle: Double = ((places.minOfOrNull { it.x } ?: 0.0) + (places.maxOfOrNull { it.x } ?: 0.0)) / 2

    /** This, of the same mesh given to [face], one on the same surface facing the same way. */
    fun on(face: Face) = Laid(chart.on(face), places, loops, canonical, feet)
}

/** The point a mesh takes for a boundary point of its face: the surface's, [foot], or the [edge]'s own where that lies off the surface. */
internal fun welded(edge: Vec3, foot: Vec3): Vec3 = if (edge.distanceTo(foot) > WELDED) edge else foot

/** Edges nearer their surface than this are on it: the surface's own points serve. */
private const val WELDED = 1e-9

/** A face's parameter plane scaled to millimetres, where its loops become polygons to triangulate. */
internal class Chart(
    val face: Face,
    private val alongU: Axis,
    val period: Double?,
    private val alongV: Axis = Axis(1.0),
    val curved: Boolean = period != null,
    /** The chord the surface's bend allows in a chart drawn by its own measure of that, as a B-spline's is. */
    val reach: Double = Double.POSITIVE_INFINITY,
    /** The surface's parameters at points of the boundary found before the chart was drawn, which are not searched for again. */
    private val known: Map<Vec3, Vec2> = emptyMap(),
    /**
     * Where v is laid along the chart's x and u along its y, for a face that goes round a torus's tube: the place along
     * u that the face's u is laid within a turn on from, the middle of the widest stretch the face leaves out. Null
     * where u lies along x.
     */
    private val fromU: Double? = null,
) {
    /** Whether v is laid along the chart's x and u along its y. */
    val swapped: Boolean get() = fromU != null

    constructor(face: Face, scaleU: Double, period: Double?, scaleV: Double = 1.0, curved: Boolean = period != null) :
        this(face, Axis(scaleU), period, Axis(scaleV), curved)

    val scaleU: Double get() = alongU.scale
    val scaleV: Double get() = alongV.scale

    /** This chart for [face], one on the same surface facing the same way. */
    fun on(face: Face): Chart = if (face === this.face) this else Chart(face, alongU, period, alongV, curved, reach, known, fromU)

    /** Whether [loop], laid here, goes round the surface. */
    fun goesRound(loop: List<Vec2>): Boolean = turns(loop) != 0

    /**
     * The loop through [points] laid here with the middle of its run along x within half a period of [middle]; null
     * for one that goes round the surface or passes a point the surface closes to.
     */
    fun laidNear(points: List<Vec3>, middle: Double): Unwrapped? {
        val closings = meshClosings(face.surface)
        if (points.any { point -> closings.any { point.distanceTo(it.point) <= Tolerance.DEFAULT.linear } }) return null
        val laid = unwrap(points).takeUnless { goesRound(it.loop) } ?: return null
        val shift = period?.let { -round((middle(laid.loop) - middle) / it) * it } ?: 0.0
        val moved = { p: Vec2 -> Vec2(p.x + shift, p.y) }
        return if (shift == 0.0) laid else laid.moved(moved)
    }

    /** The surface's point nearest [p], and its place in the chart. */
    private fun foot(p: Vec3): Pair<Vec2, Vec3> = (known[p] ?: face.surface.parameters(p)).let { uv ->
        val place = Vec2(alongU.place(uv.x), alongV.place(uv.y))
        (fromU?.let { from -> Vec2(place.y, wrapped(place.x, from, alongU.scale * TWO_PI)) } ?: place) to face.surface.point(uv)
    }

    /** The surface's parameters at a chart point. */
    private fun parameters(chart: Vec2): Vec2 = (if (swapped) Vec2(chart.y, chart.x) else chart).let {
        Vec2(alongU.parameter(it.x), alongV.parameter(it.y))
    }

    /**
     * This face's chart drawn with v along its x, where [loops], laid in this chart, go round a torus's tube and none
     * round its axis: the loops then wind round the chart's period as rings round a cylinder do, and are joined the
     * same way. Null where they do not.
     */
    fun roundTube(loops: List<Unwrapped>): Chart? {
        val torus = face.surface as? Torus ?: return null
        if (swapped || torus.closings().isNotEmpty() || loops.any { turns(it.loop) != 0 }) return null
        val tube = alongV.scale * TWO_PI
        val round = loops.any { unwrapped ->
            val loop = unwrapped.loop
            val climb = (loop + loop.first()).zipWithNext { a, b -> wrapped(b.y - a.y, -tube / 2, tube) }.sum()
            abs(round(climb / tube)) >= 1.0
        }
        if (!round) return null
        val turn = alongU.scale * TWO_PI
        val from = emptiestGap(loops.map { it.loop.map { p -> Vec2(wrapped(p.x, 0.0, turn), p.y / alongV.scale) } }, turn, face.forward)
        return Chart(face, alongU, tube, alongV, curved, reach, known, fromU = from)
    }

    fun point(chart: Vec2): Vec3 = face.surface.point(parameters(chart))

    /** How far [flat] lies from the surface's point at a chart point, square to the surface there. */
    fun stray(flat: Vec3, chart: Vec2): Double = parameters(chart).let { uv ->
        abs((face.surface.point(uv) - flat) dot face.surface.normal(uv))
    }

    fun normal(chart: Vec2): Vec3 = face.surface.normal(parameters(chart))

    /**
     * A loop's points in chart coordinates, u continuous across the periodic seam. A point where the surface closes to
     * one point has no u of its own: it becomes the side of the chart there, from the u of the point before it to that of
     * the point after, run the way that keeps the face on the loop's left ([closedSideSweep]).
     */
    fun unwrap(points: List<Vec3>): Unwrapped {
        val closings = meshClosings(face.surface)
        val closed = points.map { point -> closings.firstOrNull { point.distanceTo(it.point) <= Tolerance.DEFAULT.linear } }
        val open = points.indices.filter { closed[it] == null }
        val feet = open.map { foot(points[it]) }
        val raw = feet.map { it.first }
        val gaps = open.indices.map { points[open[it]].distanceTo(feet[it].second) } +
            points.indices.mapNotNull { closed[it]?.point?.distanceTo(points[it]) }
        val flat = if (period == null || raw.isEmpty()) {
            raw
        } else {
            raw.indices.drop(1).runningFold(raw.first()) { previous, next ->
                val passed = closed[open[next] - 1]
                val x = if (passed == null) {
                    wrapped(raw[next].x, previous.x - period / 2, period)
                } else {
                    previous.x + sweep(previous, raw[next], passed, period)
                }
                Vec2(x, raw[next].y)
            }
        }
        val found = Unwrapped(
            flat,
            gaps.maxOrNull() ?: 0.0,
            flat.indices.associate { flat[it] to feet[it].second },
            flat.indices.associate { flat[it] to points[open[it]] },
        )
        if (open.size == points.size || open.isEmpty()) return found
        val placed = open.zip(flat).toMap()
        val sided = points.indices.flatMap { index ->
            val level = alongV.place(closed[index]?.level ?: 0.0)
            placed[index]?.let(::listOf) ?: run {
                // The nearest points either way round the loop that have a u.
                val before = (1..points.size).firstNotNullOf { placed[(index - it + points.size) % points.size] }
                val after = (1..points.size).firstNotNullOf { placed[(index + it) % points.size] }
                listOf(Vec2(before.x, level), Vec2(after.x, level)).distinct()
            }
        }
        return found.sided(sided)
    }

    /** How far the chart's u runs along the side where the surface closes to [passed], between the points either side of it. */
    private fun sweep(before: Vec2, after: Vec2, passed: Closing, period: Double): Double =
        closedSideSweep(before.x, after.x, (before.y > alongV.place(passed.level)) == face.forward, period)

    private fun turns(loop: List<Vec2>): Int {
        if (period == null) return 0
        val closing = wrapped(loop.first().x, loop.last().x - period / 2, period)
        return round((closing - loop.first().x) / period).toInt()
    }

    /** The loops as closed polygons; two rings around a periodic surface become one polygon joined by a cut. */
    fun polygons(
        loops: List<List<Vec2>>,
        face: Face,
        chordTolerance: Double,
        longest: Double = Double.POSITIVE_INFINITY,
    ): List<List<Vec2>> {
        val found = loops.filter { turns(it) != 0 }
        val outer = loops.filter { turns(it) == 0 }.maxByOrNull { abs(enclosed(it)) }?.takeIf { found.isEmpty() }
        // A hole narrower than the chords that draw it, whose sides drawn so cross each other, is a file's sliver.
        val patches = loops.filter { turns(it) == 0 && (it === outer || !sliver(it, chordTolerance)) }
        if (found.isEmpty()) return aligned(patches, outer?.let(::middle))
        // One ring round a cone's apex bounds the face with the apex: the apex is its other ring, a line in the chart.
        val rings = found.singleOrNull()?.let { ring -> apexRing(ring)?.let { listOf(ring, it) } } ?: found
        if (rings.size != 2 || period == null || rings.any { abs(turns(it)) != 1 }) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a face with ${rings.size} rings, winding ${rings.joinToString { abs(turns(it)).toString() }} times, cannot be meshed yet",
                faces = listOf(face.name),
            )
        }
        val (a, b) = rings.map { if (turns(it) > 0) it else it.asReversed() }
        return joined(Rings(a, b, period), patches, face, Cut(chordTolerance, longest))
    }

    /**
     * The line in the chart where a cone's apex lies, or the pole of a sphere a dome holds, at each of [ring]'s turns
     * round it, running the way the ring does. One ring round a sphere runs round the pole it holds the way u rises with
     * the face above it: half a ball a file bounds by its seam alone, parted along its equator.
     */
    private fun apexRing(ring: List<Vec2>): List<Vec2>? {
        if (abs(turns(ring)) != 1) return null
        val level = when (val surface = face.surface) {
            is Cone -> (-surface.radius / surface.slope).takeIf { surface.slope != 0.0 }
            is Sphere -> surface.ends().single { it.highest == ((turns(ring) > 0) == face.forward) }.level
            else -> null
        } ?: return null
        return ring.map { Vec2(it.x, alongV.place(level)) }
    }

    /**
     * Moves every loop by whole periods so the middle of its run along u lies within half a period of [centre]: the
     * middle of the face's outer loop, the loop that encloses the most, so every hole lands inside it whatever order
     * the face lists its loops in and wherever each starts, as on a seam (SolidCore's `holes_beside_outer`, Apache-2.0).
     */
    private fun aligned(loops: List<List<Vec2>>, centre: Double?): List<List<Vec2>> {
        if (period == null || centre == null) return loops
        return loops.map { loop ->
            val shift = -round((middle(loop) - centre) / period) * period
            loop.map { Vec2(it.x + shift, it.y) }
        }
    }

    /** The middle of [loop]'s run along u. */
    private fun middle(loop: List<Vec2>): Double = (loop.minOf { it.x } + loop.maxOf { it.x }) * HALF

    /**
     * Whether [loop] crosses itself in the chart and is narrower than [width] all along on the surface. Its width is
     * gauged on the surface, not in the chart, which is drawn many times shorter along a way the surface runs straight:
     * a window four millimetres by one in a cylinder's side is a line's width in its chart, and was left out of the mesh.
     */
    private fun sliver(loop: List<Vec2>, width: Double): Boolean = narrower(loop, width, ::point) && firstCrossing(listOf(loop)) != null

    /** The area [loop] encloses in the chart, positive where it runs counterclockwise. */
    private fun enclosed(loop: List<Vec2>): Double = loop.indices.sumOf { loop[it] cross loop[(it + 1) % loop.size] } * HALF

    /** The band between rings [a] and [b], cut open into one polygon, followed by [patches] moved into its period. */
    private fun joined(rings: Rings, patches: List<List<Vec2>>, face: Face, cut: Cut): List<List<Vec2>> =
        rings.a.indices.firstNotNullOfOrNull { start -> joinedFrom(start, rings, patches, cut) }
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "no cut connects the two rings without crossing a hole", faces = listOf(face.name))

    /** The band cut open from point [start] of [a] to the nearest point of [b], or null when the cut crosses a hole. */
    private class Rings(val a: List<Vec2>, val b: List<Vec2>, val period: Double)

    /** How finely the cut joining two rings is divided: each piece within [tolerance] of the surface, none longer than [longest]. */
    private class Cut(val tolerance: Double, val longest: Double)

    private fun joinedFrom(start: Int, rings: Rings, patches: List<List<Vec2>>, cut: Cut): List<List<Vec2>>? = with(rings) {
        val ringA = rotated(a, start, 0.0)
        val p = ringA.first()
        val bStart = b.indices.minBy { abs(nearest(b[it].x, p.x) - p.x) }
        val ringB = rotated(b, bStart, nearest(b[bStart].x, p.x) - b[bStart].x)
        val q = ringB.first()
        val holes = aligned(patches, p.x + period * HALF)
        val endA = Vec2(p.x + period, p.y)
        val endB = Vec2(q.x + period, q.y)
        val obstacles = holes + listOf(ringA + endA, ringB + endB)
        val clear = listOf(p to q, endA to endB).none { (from, to) -> crossesAny(from, to, obstacles) }
        val across = divisions(p, q, cut)
        val shifted = across.map { Vec2(it.x + period, it.y) }
        (listOf(ringA + endA + shifted + endB + ringB.drop(1).asReversed() + q + across.asReversed()) + holes).takeIf { clear }
    }

    /** The representative of [x] within half a period of [near]. */
    private fun Rings.nearest(x: Double, near: Double) = wrapped(x, near - period / 2, period)

    /**
     * [ring] read from point [start] on, the points before it carried a period on so the ring stays continuous, all moved
     * by [shift]. No point is wrapped on its own: one a whole period from the start would land at either end by rounding.
     */
    private fun Rings.rotated(ring: List<Vec2>, start: Int, shift: Double): List<Vec2> =
        (ring.drop(start) + ring.take(start).map { Vec2(it.x + period, it.y) }).map { Vec2(it.x + shift, it.y) }

    /**
     * Points dividing the cut from [p] to [q] so that each piece of it stays within the [cut]'s tolerance of the curved
     * surface: no longer than the chart's [reach], nor end to end than the cut's longest piece, and halved until each
     * strays no more at its quarters and is no longer end to end on the surface than that piece. A cut along a spring's wire
     * runs round its coil fifteen times, and halved by its middle alone it was taken for straight at two pieces, whose
     * middles fall back on the wire a whole number of turns on (RC buggy).
     */
    private fun divisions(p: Vec2, q: Vec2, cut: Cut): List<Vec2> {
        val reached = if (reach.isFinite()) ceil(p.distanceTo(q) / reach).toInt() else 1
        val least = maxOf(1, reached, if (cut.longest.isFinite()) ceil(point(p).distanceTo(point(q)) / cut.longest).toInt() else 1)
        val pieces = generateSequence(least) { it * 2 }.first { count ->
            count >= least * MAX_CUT_PIECES ||
                (0 until count).all { strays(p, q, it, count) <= cut.tolerance && span(p, q, it, count) <= cut.longest }
        }
        return (1 until pieces).map { p + (q - p) * (it.toDouble() / pieces) }
    }

    /** How long piece [piece] of [count] of the cut from [p] to [q] is on the surface, end to end. */
    private fun span(p: Vec2, q: Vec2, piece: Int, count: Int): Double =
        point(p + (q - p) * (piece.toDouble() / count)).distanceTo(point(p + (q - p) * ((piece + 1.0) / count)))

    private fun strays(p: Vec2, q: Vec2, piece: Int, count: Int): Double {
        val from = p + (q - p) * (piece.toDouble() / count)
        val to = p + (q - p) * ((piece + 1.0) / count)
        val (start, end) = point(from) to point(to)
        return QUARTERS_OF_A_PIECE.maxOf { share -> point(from + (to - from) * share).distanceTo(start + (end - start) * share) }
    }

    /** Whether the cut from [from] to [to] meets any segment of [polylines] other than those ending where it ends. */
    private fun crossesAny(from: Vec2, to: Vec2, polylines: List<List<Vec2>>): Boolean {
        val ends = listOf(from, to)
        return polylines.any { line ->
            (line + line.first()).zipWithNext().any { (c, d) -> c !in ends && d !in ends && meet(from, to, c, d) }
        }
    }

    /** Whether two closed segments share a point, touching included. */
    private fun meet(a: Vec2, b: Vec2, c: Vec2, d: Vec2): Boolean {
        val abc = Predicates.orient2d(a, b, c)
        val abd = Predicates.orient2d(a, b, d)
        val cda = Predicates.orient2d(c, d, a)
        val cdb = Predicates.orient2d(c, d, b)
        if (abc * abd < 0 && cda * cdb < 0) return true
        val onFirst = listOf(abc to c, abd to d).any { (side, p) -> side == 0 && between(a, b, p) }
        return onFirst || listOf(cda to a, cdb to b).any { (side, p) -> side == 0 && between(c, d, p) }
    }

    /** Whether [p], collinear with the segment from [a] to [b], lies on it. */
    private fun between(a: Vec2, b: Vec2, p: Vec2): Boolean =
        p.x >= minOf(a.x, b.x) && p.x <= maxOf(a.x, b.x) && p.y >= minOf(a.y, b.y) && p.y <= maxOf(a.y, b.y)

    companion object {
        /**
         * The chart of [face]'s surface. Cylinders and cones are straight along v, so a triangle there may run far along
         * v and still keep to the surface: their charts are drawn shortened along v, which lets triangles grow long
         * along the rulings instead of being refined as if the surface curved that way too. [reach] gives the length a
         * chord may have on a surface bending so much, within [tolerance]; [rim] is the points of the face's boundary, and
         * [narrowest] the narrowest triangle a chord sagging the tolerance may run along ([shortening]). Drawn [even], a
         * chart is shortened no way, so a length in it is as long on the surface: as a mesh whose sides are bound needs.
         */
        fun of(
            face: Face,
            tolerance: Double,
            rims: List<List<Vec3>>,
            narrowest: Double,
            even: Boolean = false,
            reach: (Double) -> Double,
        ): Chart {
            val ruled = if (even) 1.0 else RULED_SHORTENING
            val shortening = { own: Double, other: Double -> if (even) 1.0 else shortening(own, other, narrowest) }
            return when (val surface = face.surface) {
                is Plane -> Chart(face, 1.0, null)
                is Cylinder -> Chart(face, surface.radius, surface.radius * surface.periodU, ruled)
                is Sphere -> Chart(face, surface.radius, surface.radius * surface.periodU, surface.radius)
                // Round its axis a torus bends least where it is widest, and round its tube as the tube: the chart is drawn
                // shortened along the way a chord may be longer, so its triangles are as long each way as the tolerance allows.
                is Torus -> {
                    // A tube that reaches its axis or passes it has no middle circle to measure the way round by: its widest is.
                    val girth = if (surface.major > surface.minor) surface.major else surface.major + surface.minor
                    val (round, across) = girth * reach(1.0 / (surface.major + surface.minor)) / (surface.major + surface.minor) to
                        reach(1.0 / surface.minor)
                    val (scaleU, scaleV) = girth * shortening(round, across) to surface.minor * shortening(across, round)
                    Chart(face, scaleU, scaleU * surface.periodU, scaleV)
                }
                // Measured at its own radius, or, where that is its apex, at the face's widest.
                is Cone -> (surface.radius.takeIf { abs(it) > 0.0 } ?: widestAbout(face, surface)).let { scale ->
                    Chart(face, scale, scale * surface.periodU, ruled)
                }
                is Ruled -> ruled(face, surface, rims)
                // A pipe bends round its balls as they do, and along its spine as the spine does on the side it turns towards.
                is Pipe -> {
                    // How fast the spine runs where the face's edges lie: an edge across the pipe runs at its own
                    // parameter's rate, a circle's as its radius, and a chart drawn by that was that many times too
                    // long along a wide ball's pipe, its triangles as many times too narrow.
                    val speed = face.edges.maxOf { edge ->
                        surface.spine.derivative(surface.spine.parameter(edge.curve.point((edge.start + edge.end) / 2))).length
                    }
                    val radii = if (!surface.varies) listOf(surface.radius) else widthsAlong(face, surface)
                    val spineBend = surface.spine.curvatureBound()
                    val along = if (spineBend * radii.max() < 1.0) spineBend / (1.0 - spineBend * radii.max()) else Double.POSITIVE_INFINITY
                    val (alongU, across) = reach(along) to reach(1.0 / radii.min())
                    val scaleU = speed * shortening(alongU, across)
                    val scaleV = surface.radius * shortening(across, alongU)
                    Chart(face, scaleU, surface.periodU?.let { it * scaleU }, scaleV, curved = true)
                }
                is BSplineSurface, is OffsetSurface -> fitted(face, tolerance, rims, even, reach)
            }
        }

        /**
         * The chart of a [face] on [surface], ruled between two curves: as long along them as they run, and as wide as
         * they stand apart across the face itself, never where u is 0. A chamfer's foot on a curved face is there only
         * near its edge, and u 0 can lie far past the face, where the curve has no point at all ([rims] are its loops).
         */
        private fun ruled(face: Face, surface: Ruled, rims: List<List<Vec3>>): Chart {
            val speed = face.edges.maxOf { edge -> edge.curve.derivative((edge.start + edge.end) / 2).length }
            val u = face.edges.firstOrNull { it.curve == surface.first }?.let { (it.start + it.end) / 2 }
                ?: rims.firstOrNull { it.isNotEmpty() }?.let { surface.parameters(it.first()).x } ?: 0.0
            val width = surface.first.point(u).distanceTo(surface.second.point(u))
            return Chart(face, speed, surface.periodU?.let { it * speed }, width, curved = true)
        }

        /**
         * The chart of a [face] on a B-spline surface or an offset of one, read from the B-spline's spread. A fillet or a
         * sweep bends across itself and hardly along, and a file's fitted surface sharply in one place and hardly in the
         * next: each gap of its spread of parameters is drawn shortened by as much as a chord may be longer along it than where the surface bends most, so its
         * triangles are as long there as that allows. Where the surface twists between the two ways the refinement,
         * which measures every triangle, cuts them. The spread is read over the face's own reach of the surface, where
         * the points of its boundary lie: a file's face can be a hundredth of its surface, which bends elsewhere as the
         * face does not. Round a surface that repeats, u is drawn whole.
         */
        private fun fitted(face: Face, tolerance: Double, rims: List<List<Vec3>>, even: Boolean, reach: (Double) -> Double): Chart {
            val surface = face.surface
            val spline = checkNotNull(surface.splineBase) { "a chart fitted to a surface not drawn over a B-spline's parameters" }
            val moved = (surface as? OffsetSurface)?.distance ?: 0.0
            val feet = rims.filter { it.isNotEmpty() }.flatMap { rim -> rim.zip(feetAlong(surface, spline, rim)) }.toMap()
            val reachU = feet.values.takeIf {
                surface.periodU == null && it.isNotEmpty()
            }?.let { at -> at.minOf { it.x }..at.maxOf { it.x } }
            val reachV = feet.values.takeIf { it.isNotEmpty() }?.let { at -> at.minOf { it.y }..at.maxOf { it.y } }
            val (stridesU, stridesV) = listOf(
                spline.strides(true, tolerance, reachU, reachV),
                spline.strides(false, tolerance, reachV, reachU),
            ).map { strides -> strides.map { offsetStride(it, moved) } }
            val tightest = (stridesU + stridesV).minOf { reach(it.bend) }
            val alongU = axis(stridesU, tightest, surface.periodU != null, even, reach)
            val alongV = axis(stridesV, tightest, false, even, reach)
            return Chart(face, alongU, surface.periodU?.let { alongU.length }, alongV, curved = true, tightest, feet)
        }

        /**
         * The parameters of each point of [rim], a loop's points in order along it, on [surface] drawn over [spline]'s
         * parameters: each searched for from where the two before it lead, as a face's own rim is from the point before
         * ([parametersFrom]), the first from the surface's whole spread. Points along an edge are about evenly spaced, so
         * the step between the last two feet, taken again, starts each search beside its answer.
         */
        private fun feetAlong(surface: Surface, spline: BSplineSurface, rim: List<Vec3>): List<Vec2> {
            val feet = ArrayList<Vec2>(rim.size)
            rim.forEach { p ->
                val guess = when (feet.size) {
                    0 -> null
                    1 -> feet[0]
                    else -> (feet[feet.size - 1] * 2.0 - feet[feet.size - 2]).let { ahead ->
                        Vec2(ahead.x.coerceIn(spline.spanU), ahead.y.coerceIn(spline.spanV))
                    }
                }
                feet += guess?.let { surface.parametersFrom(p, it) } ?: surface.parameters(p)
            }
            return feet
        }

        /**
         * A stride of a base surface as it lies on the surface [distance] off it: as much longer and as much more bent as
         * its bend round the nearer centre makes it, or bent without bound where the offset reaches that centre. The
         * refinement measures every triangle against the surface itself; this sets only the density it starts from.
         */
        private fun offsetStride(stride: BSplineSurface.Stride, distance: Double): BSplineSurface.Stride {
            if (distance == 0.0) return stride
            val reached = abs(distance) * stride.bend
            val bend = if (reached < 1.0) stride.bend / (1.0 - reached) else Double.POSITIVE_INFINITY
            return BSplineSurface.Stride(stride.from, stride.to, stride.length * (1.0 + reached), bend)
        }

        /** The axis [strides] make, each drawn as long as its chords, [tightest] where the surface bends most, are fewer. */
        private fun axis(
            strides: List<BSplineSurface.Stride>,
            tightest: Double,
            wraps: Boolean,
            even: Boolean,
            reach: (Double) -> Double,
        ): Axis {
            val places = strides.runningFold(0.0) { place, stride ->
                place + maxOf(stride.length * (if (even) 1.0 else shortening(reach(stride.bend), tightest)), LEAST_STRIDE)
            }
            return Axis(listOf(strides.first().from) + strides.map { it.to }, places, wraps)
        }

        /**
         * How much shorter a chart is drawn along the way a chord may be [own] long, the other way's chords [other] long:
         * not at all where the other way's bend has no bound, and its chords no length. A chord sagging the tolerance tilts
         * a triangle narrower than [narrowest] across it by more than the turn a piece may make, so along a way much
         * longer than the other it is shortened until its sag, which goes with its square, keeps that turn. A B-spline's
         * chart, drawn stride by stride against its tightest bend anywhere, is not: there [narrowest] is nothing.
         */
        private fun shortening(own: Double, other: Double, narrowest: Double = 0.0): Double {
            if (own <= other || other <= 0.0) return 1.0
            val longest = own * sqrt(minOf(1.0, other / narrowest))
            return if (longest <= other) 1.0 else maxOf(RULED_SHORTENING, other / longest)
        }

        /** The radii of a pipe's balls where the face's edges run, at their ends and middles. */
        private fun widthsAlong(face: Face, pipe: Pipe): List<Double> = face.edges.flatMap { edge ->
            listOf(edge.start, edge.end, (edge.start + edge.end) * HALF).map { pipe.radiusAt(pipe.spine.parameter(edge.curve.point(it))) }
        }

        /** How far from its cone's axis the face's edges reach, at their ends and middles. */
        private fun widestAbout(face: Face, cone: Cone): Double = face.edges.flatMap { edge ->
            listOf(edge.start, edge.end, (edge.start + edge.end) * HALF).map(edge.curve::point)
        }.maxOf { p -> (p - cone.frame.origin).let { (it - cone.frame.z * (it dot cone.frame.z)).length } }

        /** How much shorter a ruled surface's chart is drawn along its rulings. */
        const val RULED_SHORTENING = 1.0 / 64

        const val MAX_CUT_PIECES = 64

        /** Where a piece of a cut is held to the surface: its quarters and its middle. */
        val QUARTERS_OF_A_PIECE = listOf(0.25, 0.5, 0.75)
        const val HALF = 0.5

        /** The least length a gap of a surface's spread is drawn at: its stations stay apart where its points do not. */
        const val LEAST_STRIDE = 1e-12
    }
}

/** The fewest corners a loop has. */
private const val CORNERS = 3

/** How far [p] lies from the nearest point of the side from [a] to [b], as the vectors work it out. */
private fun nearestGap(p: Vec2, a: Vec2, b: Vec2): Double {
    val ux = b.x - a.x
    val uy = b.y - a.y
    val along = ((p.x - a.x) * ux + (p.y - a.y) * uy) / (ux * ux + uy * uy)
    val t = along.coerceIn(0.0, 1.0)
    val dx = p.x - (a.x + ux * t)
    val dy = p.y - (a.y + uy * t)
    return sqrt(dx * dx + dy * dy)
}

/** A mesh's [laid], listed to be let go at rest unless its face's body is in use ([AtRest]). */
internal class KeptLaid(laid: Laid) : Forgettable {
    @Volatile
    var laid: Laid? = laid
        private set

    /** The work of the face it lies on, which keeps it while that is kept ([Face.keepsLaid]). */
    @Volatile
    var heldBy: Forgettable? = null

    override val inUse: Boolean get() = heldBy?.inUse == true

    init {
        AtRest.list(this)
    }

    override fun forget() {
        laid = null
    }
}
