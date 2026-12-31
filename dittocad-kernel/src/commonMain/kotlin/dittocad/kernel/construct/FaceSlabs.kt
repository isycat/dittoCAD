package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.facesCalledAll
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The slab under a face: every point a straight line along the face's normal, in from a point of the face, reaches
 * within [thickness]. It is bounded by the face, by its surface moved in by [thickness], and along each edge by the
 * normals swept along the edge, a ruled side. A shell's walls are the slabs of the faces that stay, so its hollow is
 * the body less all of them.
 */
internal class FaceSlabs(private val thickness: Double, private val tolerance: Tolerance) {
    /** [kept] gathered into runs of faces that meet smoothly, each run's slab one solid with no side between them. */
    private fun regions(body: Body, kept: List<Face>): List<List<Face>> {
        val index = kept.withIndex().associate { (i, f) -> f to i }
        val parent = IntArray(kept.size) { it }
        fun root(i: Int): Int = if (parent[i] == i) i else root(parent[i]).also { parent[i] = it }
        kept.flatMap { a -> a.edges.flatMap { e -> body.facesOn(e).filter { it !== a }.mapNotNull { index[it] }.map { Triple(a, e, it) } } }
            .filter { (a, e, j) -> smooth(a, kept[j], e) }
            .forEach { (a, _, j) -> parent[root(index.getValue(a))] = root(j) }
        return kept.indices.groupBy(::root).values.map { group -> group.map { kept[it] } }
    }

    /**
     * Whether [a] and [b] meet smoothly along [e] for their slabs: the edge moved in along either face's normal is the
     * same within the tolerance all along it, so the two slabs share their side there and are one. Faces a file meets
     * a few nanoradians off smooth have slabs whose sides lie a nanometre apart, which no trace tells apart.
     */
    private fun smooth(a: Face, b: Face, e: Edge): Boolean = edgeSamples(e).all { t ->
        val p = e.curve.point(t)
        val (na, nb) = a.normalAt(p) to b.normalAt(p)
        (na dot nb) > 0.0 && level(na, nb)
    }

    /** Whether two normals of faces meeting at a point move it in to the same point within the tolerance. */
    private fun level(n: Vec3, m: Vec3): Boolean = (n - m).length * thickness <= tolerance.linear

    private fun edgeSamples(e: Edge): List<Double> =
        List(OffsetMove.EDGE_SAMPLES + 1) { e.start + (e.end - e.start) * it / OffsetMove.EDGE_SAMPLES }

    /**
     * The slab under the faces of [region], which meet each other smoothly: their surfaces moved in meet along their
     * edges moved in, so only the edges round the run have sides.
     */
    private fun spread(region: List<Face>, name: String): Body {
        val rims = Rims(region.associateWith { f -> f.surface.offset(-thickness * (if (f.forward) 1.0 else -1.0)) })
        val uses = region.flatMap { f -> f.loops.flatMap { loop -> loop.coedges.map { f to it } } }
        val count = uses.groupingBy { it.second.edge }.eachCount()
        val faces = region.flatMapIndexed { k, f ->
            listOf(
                Face(
                    f.surface,
                    f.forward,
                    f.loops.map { loop ->
                        Loop(loop.coedges.map { Coedge(rims.topOf(it.edge), it.forward) })
                    },
                    FaceName("$name.top$k"),
                ),
                Face(
                    rims.inner.getValue(f),
                    !f.forward,
                    f.loops.map { loop -> Loop(loop.coedges.map { Coedge(rims.bottomOf(it.edge, f), it.forward) }).reversed() },
                    FaceName("$name.bottom$k"),
                ),
            )
        } + uses.filter { count.getValue(it.second.edge) == 1 }.mapIndexed { c, (f, use) -> side(f, use, "$name.side$c", rims) }
        return Body(faces)
    }

    /**
     * The edges round a slab: each edge of its faces on top, the same edge moved in below, and the uprights between
     * them at its corners, each made once for all the faces that share it.
     */
    private inner class Rims(val inner: Map<Face, dittocad.kernel.geometry.Surface>) {
        private val normals = mutableMapOf<Vertex, Vec3>()
        private val kept = mutableMapOf<Vertex, Vertex>()
        private val below = mutableMapOf<Vertex, Vertex>()
        private val upright = mutableMapOf<Vertex, Edge>()
        private val tops = mutableMapOf<Edge, Edge>()
        private val bottoms = mutableMapOf<Edge, Edge>()

        /** The normal at [v], the same for every face of the run that meets there. */
        private fun normal(v: Vertex, f: Face): Vec3 {
            val n = f.normalAt(v.position)
            val first = normals.getOrPut(v) { n }
            if (!level(first, n)) {
                fail(FailureKind.UNSUPPORTED_GEOMETRY, "faces that meet smoothly turn apart at a corner", faces = listOf(f.name))
            }
            return first
        }

        private fun top(v: Vertex) = kept.getOrPut(v) { Vertex(v.position) }

        private fun bottom(v: Vertex, f: Face) = below.getOrPut(v) { Vertex(v.position - normal(v, f) * thickness) }

        fun rise(v: Vertex, f: Face) = upright.getOrPut(v) { Edge(Line(v.position, -normal(v, f)), 0.0, thickness, top(v), bottom(v, f)) }

        fun topOf(e: Edge) = tops.getOrPut(e) { Edge(e.curve, e.start, e.end, top(e.startVertex), top(e.endVertex)) }

        fun bottomOf(e: Edge, f: Face) = bottoms.getOrPut(e) {
            val curve = offsetCurve(f, e, inner.getValue(f))
            // An imported edge lies off its face by as much as the file let it, and its offset can lie no truer than that.
            val off = List(OffsetMove.EDGE_SAMPLES + 1) { e.start + (e.end - e.start) * it / OffsetMove.EDGE_SAMPLES }.maxOf { t ->
                val p = e.curve.point(t)
                curve.point(t).distanceTo(p - f.normalAt(p) * thickness) - p.distanceTo(f.surface.point(f.surface.parameters(p)))
            }
            if (off > tolerance.linear) {
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "the offset of an edge of ${f.name} strays from its face's offset",
                    faces = listOf(f.name),
                )
            }
            Edge(curve, e.start, e.end, bottom(e.startVertex, f), bottom(e.endVertex, f))
        }
    }

    /** The side of a slab along [use], an edge of [face] round it, between its edge and the edge moved in. */
    private fun side(face: Face, use: Coedge, name: String, rims: Rims): Face {
        val e = use.edge
        val bottom = rims.bottomOf(e, face)
        val surface = swept(face, e) ?: Ruled(e.curve, bottom.curve, e.start..e.end)
        val loops = if (e.isClosed) {
            listOf(Loop(listOf(Coedge(rims.topOf(e), !use.forward))), Loop(listOf(Coedge(bottom, use.forward))))
        } else {
            listOf(
                Loop(
                    listOf(
                        Coedge(rims.topOf(e), !use.forward),
                        Coedge(rims.rise(use.startVertex, face), true),
                        Coedge(bottom, use.forward),
                        Coedge(rims.rise(use.endVertex, face), false),
                    ),
                ),
            )
        }
        val t = (e.start + e.end) / 2
        val p = e.curve.point(t)
        val along = e.curve.derivative(t) * (if (use.forward) 1.0 else -1.0)
        val out = along cross face.normalAt(p)
        return Face(surface, (surface.normal(surface.parameters(p)) dot out) > 0.0, loops, FaceName(name))
    }

    /**
     * The surface the normals of [face] sweep along [e], where it is a plane or a cone: along a line the face's normal
     * keeps, or round a circle about whose axis the normal keeps its slant. Null where it is neither.
     */
    private fun swept(face: Face, e: Edge): dittocad.kernel.geometry.Surface? {
        val ts = List(OffsetMove.EDGE_SAMPLES + 1) { e.start + (e.end - e.start) * it / OffsetMove.EDGE_SAMPLES }
        val start = e.curve.point(e.start)
        val n = face.normalAt(start)
        return when (val curve = e.curve) {
            is Line -> {
                val along = curve.direction.normalized()
                val steady = ts.all { t -> (face.normalAt(curve.point(t)) cross n).length <= tolerance.angular }
                if (steady) Plane(Frame(start, along, n)) else null
            }
            is Circle -> {
                val axis = curve.frame.z
                val radial = (start - curve.frame.origin).normalized()
                val across = n dot radial
                val up = n dot axis
                val steady = ts.all { t ->
                    val p = curve.point(t)
                    val m = face.normalAt(p)
                    val r = (p - curve.frame.origin).normalized()
                    abs((m dot r) - across) <= tolerance.angular && abs((m dot axis) - up) <= tolerance.angular
                }
                when {
                    !steady -> null
                    abs(up) <= tolerance.angular -> Plane(Frame(curve.frame.origin, curve.frame.x, curve.frame.y))
                    abs(across) <= tolerance.angular -> Cylinder(curve.frame, curve.radius)
                    else -> Cone(curve.frame, curve.radius, across / up)
                }
            }
            else -> null
        }
    }

    /** The slab under [face], its faces named after [name]. */
    fun of(face: Face, name: String): Body {
        if (face.surface is Plane) return Prisms.of(face, -thickness, name, tolerance).orFail()
        val trimmed = boundaryOf(face)
        return turned(trimmed, name) ?: spread(listOf(trimmed), name)
    }

    // Both banks of a seam sweep the same side in opposite directions, leaving only the rings and holes to carry.
    private fun boundaryOf(face: Face): Face {
        val uses = face.loops.flatMap { it.coedges }.groupBy { it.edge }.values
        if (uses.all { it.size == 1 }) return face
        val paired = uses.all { it.size == 1 || (it.size == 2 && it.first().forward != it.last().forward) }
        val rim = uses.mapNotNull { it.singleOrNull() }
        if (paired && rim.isNotEmpty()) {
            chainedLoops(rim, emptyList())?.let { return face.withLoops(it) }
        }
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the edges beside the seam of ${face.name} do not form separate closed rims",
            faces = listOf(face.name),
        )
    }

    /**
     * [e], an edge of [face], moved in along the face's normal: a line or a circle moved whole where the normal keeps
     * its slant along it, as along a straight or a round of a flat or turned face, else the edge's foot on [inner].
     */
    private fun offsetCurve(face: Face, e: Edge, inner: dittocad.kernel.geometry.Surface): dittocad.kernel.geometry.Curve {
        val ts = List(OffsetMove.EDGE_SAMPLES + 1) { e.start + (e.end - e.start) * it / OffsetMove.EDGE_SAMPLES }
        val moved = { t: Double -> e.curve.point(t).let { it - face.normalAt(it) * thickness } }
        val made = when (val curve = e.curve) {
            is Line -> Line(curve.origin - face.normalAt(e.curve.point(e.start)) * thickness, curve.direction)
            is Circle -> {
                val n = face.normalAt(curve.point(e.start))
                val radial = (curve.point(e.start) - curve.frame.origin).normalized()
                val axial = curve.frame.z * (n dot curve.frame.z)
                Circle(curve.copy().frame.copy(origin = curve.frame.origin - axial * thickness), curve.radius - (n dot radial) * thickness)
            }
            else -> null
        }
        val direct = made?.takeIf { m -> ts.all { t -> m.point(t).distanceTo(moved(t)) <= tolerance.linear } }
        if (direct != null) return direct
        val from = minOf(e.start, e.end)
        val to = maxOf(e.start, e.end)
        val span = to - from
        if (span > tolerance.linear) {
            val step = span * sqrt(tolerance.linear / maxOf(span, 1.0)).coerceIn(1e-6, 1e-3)
            val deriv = { t: Double ->
                val a = maxOf(from, t - step)
                val b = minOf(to, t + step)
                (moved(b) - moved(a)) / (b - a)
            }
            val fitMargin = tolerance.linear * 4.0
            val fitted = outcomeOf { hermiteThrough(moved, deriv, from, to, tolerance.linear) }.orNull()
            if (fitted != null && ts.all { t -> abs(inner.signedDistance(fitted.point(t))) <= fitMargin }) {
                return fitted
            }
        }
        return ContactCurve(e.curve, inner)
    }

    /**
     * The slab under [face], a whole turn of a cylinder or cone between circles about its axis: the turn of what its
     * line through the axis sweeps along its normal, folded onto one side of the axis where the normals pass it.
     */
    private fun turned(face: Face, name: String): Body? {
        val (frame, radius, slope) = when (val surface = face.surface) {
            is Cylinder -> Triple(surface.frame, surface.radius, 0.0)
            is Cone -> Triple(surface.frame, surface.radius, surface.slope)
            else -> null
        } ?: return null
        val heights = ringHeights(face, frame) ?: return null
        val outward = if (face.forward) 1.0 else -1.0
        val normal = Vec2(1.0, -slope) * (outward / sqrt(1.0 + slope * slope))
        val ends = heights.sorted().map { h -> Vec2(radius + slope * h, h) }
        val corners = ends + ends.reversed().map { it - normal * thickness }
        val folded = Folds(corners).outline()
        val plane = Frame(frame.origin, frame.x, frame.z)
        return Solids.revolve(Profile(ccw(folded)), plane, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, name, tolerance).orFail()
    }

    /** Where [face]'s two loops, each one whole circle about [frame]'s axis, lie along it; null where they are not. */
    private fun ringHeights(face: Face, frame: Frame): List<Double>? {
        val circles = face.loops.mapNotNull { loop -> loop.coedges.singleOrNull()?.edge?.curve as? Circle }.takeIf {
            it.size == 2 &&
                face.loops.size == 2
        }
        return circles?.takeIf { all ->
            all.all { circle ->
                val off = circle.frame.origin - frame.origin
                (off - frame.z * (off dot frame.z)).length <= tolerance.linear && (circle.frame.z cross frame.z).length <= tolerance.angular
            }
        }?.map { (it.frame.origin - frame.origin) dot frame.z }
    }

    /**
     * The convex quadrilateral [corners], points of (distance from an axis, height along it), folded onto the axis's
     * positive side: at each height, from the nearer to the further of the distances its stretch reaches either side.
     */
    private class Folds(private val corners: List<Vec2>) {
        private val sides = corners.indices.map { corners[it] to corners[(it + 1) % corners.size] }

        /** Where the quadrilateral crosses the level [h]: its least and greatest distance there. */
        private fun across(h: Double): Pair<Double, Double> {
            val xs = sides.mapNotNull { (a, b) ->
                when {
                    a.y == b.y -> if (a.y == h) listOf(a.x, b.x) else null
                    (h - a.y) * (h - b.y) <= 0.0 -> listOf(a.x + (b.x - a.x) * (h - a.y) / (b.y - a.y))
                    else -> null
                }
            }.flatten()
            return xs.min() to xs.max()
        }

        private fun near(h: Double): Double = across(h).let { (a, b) ->
            if (a >= 0.0) {
                a
            } else if (b <= 0.0) {
                -b
            } else {
                0.0
            }
        }

        private fun far(h: Double): Double = across(h).let { (a, b) -> maxOf(abs(a), abs(b)) }

        /** The folded region's outline: up its far side, down its near side. */
        fun outline(): List<Vec2> {
            val levels = corners.map { it.y }.distinct().sorted()
            // Between two corners' levels both distances run straight, so each turns only where one reaches the axis or
            // the two are as far from it.
            val turns = levels.zipWithNext().flatMap { (low, high) ->
                val (a0, b0) = across(low)
                val (a1, b1) = across(high)
                listOf(a0 to a1, b0 to b1, (a0 + b0) to (a1 + b1)).mapNotNull { (from, to) ->
                    if (from * to < 0.0) low + (high - low) * from / (from - to) else null
                }
            }
            val all = (levels + turns).distinct().sorted()
            val up = all.map { Vec2(far(it), it) }
            val down = all.reversed().map { Vec2(near(it), it) }
            return (up + down).fold(emptyList<Vec2>()) { kept, p -> if (kept.lastOrNull() == p) kept else kept + p }
                .let { if (it.first() == it.last()) it.dropLast(1) else it }
        }
    }

    /**
     * What a shell of [body] with walls this thick takes away: the body less the slab under every face but those in
     * [open], so the hollow opens through those.
     */
    fun hollow(body: Body, open: Set<FaceName>): Body {
        // Each piece and each cavity's walls meet the others' only where the pieces touch: not built yet.
        if (body.shells.size >
            1
        ) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, "the walls of a solid in several pieces, or with a cavity inside, are not built yet")
        }
        // A round narrower than the walls leaves no room for its slab: the walls are those of the sharp edge it rounds.
        // An opened round so narrow goes with them: the hollow ends on the sharp edge, and opens there no more.
        val narrow = body.faces.filter(::narrower).map { it.name }.toSet()
        val sharp = if (narrow.isEmpty()) body else Heals.deleteFaces(body, narrow, tolerance).orFail()
        val (wall, corners) = walls(sharp, open - narrow)
        val cut = Booleans.intersect(body, wall, tolerance).orFail()
        val made = if (sharp === body) WallCorners(thickness, tolerance).filled(cut, corners) else cut
        val slot = open.singleOrNull()?.let { body.facesCalled(it).singleOrNull() }
        return if (slot == null) made else PocketRim(tolerance).attached(slot, made)
    }

    /**
     * Whether the walls of a shell of [body] leave nothing of it to take away: every point of it lies within them
     * ([WallCover]), or, where they only just meet, the slabs its hollow lies clear of cover it. A slab that cannot be
     * built or taken away is left out, which can only leave more of the body, so a body said to be filled is. Slabs are
     * asked only of a body with no B-spline face: taking them from any other is long work for no answer. One all of
     * narrow rounds that meet smoothly, as a sealing ring, holds no ball larger than they are, so the walls fill it.
     */
    fun fill(body: Body, open: Set<FaceName>): Boolean {
        if (open.isEmpty() && body.faces.all(::narrower) && body.edges.all { meetsSmoothly(body, it) }) return true
        return outcomeOf { WallCover(body, thickness, open, tolerance).fills }.orNull()
            ?: (body.faces.none { it.surface is BSplineSurface } && !hasRoom(body, open) && filledBySlabs(body, open))
    }

    private fun filledBySlabs(body: Body, open: Set<FaceName>): Boolean {
        val narrow = body.faces.filter(::narrower).map { it.name }.toSet()
        val healed = if (narrow.isEmpty()) null else outcomeOf { Heals.deleteFaces(body, narrow, tolerance).orFail() }.orNull()
        val (sharp, opened) = healed?.let { it to open - narrow } ?: (body to open)
        return slabsOf(sharp, opened).runningFold(body) { left, slab ->
            outcomeOf { Booleans.subtract(left, slab, tolerance).orFail() }.orNull() ?: left
        }.any { it.isEmpty }
    }

    /** Whether a point straight in from a face of [body], just past its wall, lies past the walls of all faces but those in [open]. */
    private fun hasRoom(body: Body, open: Set<FaceName>): Boolean {
        val past = thickness + tolerance.linear * 2
        return body.faces.asSequence().flatMap { face -> face.interiorPoints().map { it - face.normalAt(it) * past } }.any { p ->
            body.facesMeeting(Aabb(p, p), thickness).none { near ->
                near.name !in open && near.surface.point(near.surface.parameters(p)).distanceTo(p) <= thickness
            } && body.locate(p, tolerance) == Containment.INSIDE
        }
    }

    /** The slabs of the faces of [body] but those in [open], and what fills between and past them, those that can be built. */
    private fun slabsOf(body: Body, open: Set<FaceName>): Sequence<Body> {
        val kept = body.faces.filter { it.name !in open }
        val regions = regions(body, kept).sortedByDescending { region -> region.maxOf { it.bounds.size.length } }
        return regions.asSequence().flatMapIndexed { i, region ->
            region.takeIf { it.size > 1 }?.let { outcomeOf { spread(it, "slab$i") }.orNull() }?.let(::listOf)
                ?: region.mapIndexedNotNull { k, face -> outcomeOf { of(face, "slab$i.$k") }.orNull() }
        } + sequence {
            yieldAll(outcomeOf { fills(body, kept) }.orNull().orEmpty().map { it.solid })
            yieldAll(outcomeOf { runOns(body, open) }.orNull().orEmpty())
        }
    }

    private fun meetsSmoothly(body: Body, edge: Edge): Boolean = body.facesOn(edge).let { on ->
        on.size == 1 || (on.size == 2 && smooth(on[0], on[1], edge))
    }

    /** Whether [face] is a round bulging out of the body, narrower than the walls are thick. */
    private fun narrower(face: Face): Boolean {
        val radius = when (val surface = face.surface) {
            is Cylinder -> surface.radius
            is Sphere -> surface.radius
            is dittocad.kernel.geometry.Torus -> surface.minor
            else -> return false
        }
        return face.forward && radius < thickness + tolerance.linear
    }

    /** The slabs under the faces of [body] but those in [open], and the fills at its inside corners, joined. */
    private fun walls(body: Body, open: Set<FaceName>): Pair<Body, List<Vertex>> {
        val kept = body.faces.filter { it.name !in open }
        // Every piece is built before any is joined: a piece that cannot be is refused at once, not after the joins of
        // all those before it.
        val regions = regions(body, kept).mapIndexed { i, region ->
            region.singleOrNull()?.let { listOf(of(it, "slab$i")) }
                ?: (outcomeOf { spread(region, "slab$i") } as? Outcome.Done)?.value?.let { listOf(it) }
                ?: region.mapIndexed { k, face -> of(face, "slab$i.$k") }
        }
        val fills = fills(body, kept)
        val ends = fills.flatMap { listOf(it.edge.startVertex, it.edge.endVertex) }
        val corners = ends.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.toList()
        val others = fills.map { it.solid } + runOns(body, open)
        return joined(regions.map(::joined) + others) to corners
    }

    /**
     * Each slab run on past its edges with an opened face, as far as the body reaches: a wall beside an opening goes on
     * to where the hollow meets the opened face, so the hollow opens only where it reaches that face.
     */
    private fun runOns(body: Body, open: Set<FaceName>): List<Body> {
        val besideOpen = body.facesCalledAll(open)
            .flatMapTo(LinkedHashSet()) { opened -> opened.edges.flatMap(body::facesOn) }
            .filter { it.name !in open }
            .sortedWith(body.inBodyOrder)
        return besideOpen.flatMapIndexed { index, a ->
            a.loops.flatMap { it.coedges }.mapNotNull { use ->
                val o = body.facesOn(use.edge).firstOrNull { it.name in open } ?: return@mapNotNull null
                // Beside a face it runs smoothly into, the wall ends square to its face, where the hollow reaches the opening.
                val m = use.edge.midpoint
                if ((a.normalAt(m) cross o.normalAt(m)).length <= tolerance.angular ||
                    outside(a, use, o)
                ) {
                    null
                } else {
                    runOn(a, use, o, "past.${a.name.value}.$index")
                }
            }
        }
    }

    /**
     * Whether the slab under [a] run on past its edge [use] lies all on the outer side of [o], a flat opened face, so
     * leaves nothing of the body to keep: its run-on goes along the opened face or away from it, its depth not below it.
     */
    private fun outside(a: Face, use: Coedge, o: Face): Boolean {
        if (o.surface !is Plane) return false
        val e = use.edge
        val ts = List(OffsetMove.EDGE_SAMPLES + 1) { e.start + (e.end - e.start) * it / OffsetMove.EDGE_SAMPLES }
        return ts.all { t ->
            val p = e.curve.point(t)
            val n = a.normalAt(p)
            val no = o.normalAt(p)
            val away = -(n cross (e.curve.derivative(t) * (if (use.forward) 1.0 else -1.0))).normalized()
            (away dot no) >= -tolerance.angular && (n dot no) <= tolerance.angular
        }
    }

    /**
     * The fills at the edges where two faces of [kept] meet inside a corner of the body: what lies between the two
     * slabs and the corner their inner faces, run on, make. Without them the slabs only touch along the edge.
     */
    private fun fills(body: Body, keptFaces: List<Face>): List<EdgeFill> {
        val kept = keptFaces.mapTo(LinkedHashSet()) { it.name }
        return keptFaces.flatMap { a ->
            a.loops.flatMap { it.coedges }.mapNotNull { use ->
                val b = body.facesOn(use.edge).singleOrNull { it !== a && it.name in kept } ?: return@mapNotNull null
                if (a.name > b.name) return@mapNotNull null
                val e = use.edge
                val t = (e.start + e.end) / 2
                val m = e.curve.point(t)
                val na = a.normalAt(m)
                val nb = b.normalAt(m)
                val bUse = b.loops.flatMap { it.coedges }.first { it.edge === e }
                val intoB = nb cross (e.curve.derivative(t) * (if (bUse.forward) 1.0 else -1.0))
                if ((na dot intoB.normalized()) <= tolerance.angular) return@mapNotNull null
                // Faces that meet within the tolerance of smoothly leave a wedge between their slabs no wider than it.
                val reach = List(OffsetMove.EDGE_SAMPLES + 1) { e.start + (e.end - e.start) * it / OffsetMove.EDGE_SAMPLES }.maxOf { s ->
                    val p = e.curve.point(s)
                    val c = a.normalAt(p) dot b.normalAt(p)
                    thickness * sqrt(2.0 / (1.0 + c)) - thickness
                }
                if (reach <= tolerance.linear) return@mapNotNull null
                EdgeFill(e, fill(use, a, b, "fill.${a.name.value}.${b.name.value}"))
            }
        }
    }

    private class EdgeFill(val edge: Edge, val solid: Body)

    /** A face's surface, moved along its normal, where a plane across the edge cuts it: a line, or a circle about [centre]. */
    private class Cut(val point: Vec2, val direction: Vec2, val centre: Vec2?)

    /**
     * Where a plane across [e] cuts what lies about it: square to a straight edge, swept along it; or through the axis
     * of a circle that faces turned about that axis meet along, turned about it. Null where the edge is neither.
     */
    private inner class Section(private val e: Edge, faces: List<Face>) {
        val at: Vec3 = e.curve.point(e.start)
        private val line = e.curve as? Line
        private val circle = e.curve as? Circle
        private val axis = faces.firstNotNullOfOrNull { axisOf(it.surface) }?.takeIf { a -> circle != null && coaxial(circle.frame, a) }
        val turned: Boolean get() = line == null
        private val frame: Frame? = when {
            line != null -> faces.first().normalAt(at).let { n -> Frame(at, n, line.direction.normalized() cross n) }
            axis != null -> Frame(axis.origin, (at - axis.origin).let { it - axis.z * (it dot axis.z) }.normalized(), axis.z)
            else -> null
        }
        val known: Boolean get() = frame != null

        fun flat(q: Vec3): Vec2 = frame!!.let { f -> Vec2((q - f.origin) dot f.x, (q - f.origin) dot f.y) }

        fun direction(v: Vec3): Vec2 = frame!!.let { f -> Vec2(v dot f.x, v dot f.y) }

        /** [face]'s surface moved [by] along its outward normal, where the plane cuts it; null where it is no line or circle there. */
        fun cut(face: Face, by: Double): Cut? {
            val n = face.normalAt(at)
            val point = flat(at + n * by)
            val normal = direction(n)
            val turn = Vec2(-normal.y, normal.x)
            fun round(centre: Vec3) = Cut(point, turn, flat(centre))
            return when (val surface = face.surface) {
                is Plane -> Cut(point, turn, null)
                is Cylinder -> when {
                    line != null && (surface.frame.z cross line.direction.normalized()).length <= tolerance.angular -> round(
                        surface.frame.origin,
                    )
                    axis != null && coaxial(surface.frame, axis) -> Cut(point, turn, null)
                    else -> null
                }
                is Cone -> if (axis != null && coaxial(surface.frame, axis)) Cut(point, turn, null) else null
                is Sphere -> if (axis != null && coaxial(surface.frame, axis)) round(surface.frame.origin) else null
                is dittocad.kernel.geometry.Torus -> if (axis != null && coaxial(surface.frame, axis)) {
                    // The tube's centre in this plane: the major radius out from the axis, on the side the plane holds.
                    round(surface.frame.origin + frame!!.x * surface.major)
                } else {
                    null
                }
                else -> null
            }
        }

        /** The solid [pieces] bound, swept along the edge or turned about the axis, as far as the edge goes. */
        fun swept(pieces: List<Pair<Vec2, Vec2?>>, name: String): Body? {
            val profile = Profile(loopOf(pieces))
            return if (line != null) {
                Solids.extrude(profile, frame!!, line.direction.length * (e.end - e.start), name, tolerance).orFail()
            } else {
                if (pieces.any { it.first.x < -tolerance.linear }) return null
                val angle = if (e.isClosed) TWO_PI else e.end - e.start
                Solids.revolve(profile, frame!!, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), angle, name, tolerance).orFail()
            }
        }
    }

    private fun Body.holds(point: Vec3): Boolean = locate(point, tolerance) == Containment.INSIDE

    fun joins(local: List<Face>, open: Set<FaceName>, hollow: Body, body: Body): List<Body>? {
        val curved = SplineCorners(thickness, tolerance, body::facesOn).joins(local, open, hollow, this) ?: return null
        val flat = PlaneCorners(thickness, tolerance, body).joins(local, open, this, { hollow.holds(it) }) { edge ->
            hollow.edgesMeeting(edge.bounds, thickness + tolerance.linear).filter { rim -> hollow.facesOn(rim).all { it.surface is Plane } }
        } ?: return null
        val turned = CircularCorners(thickness, tolerance, body).joins(local, open) { edge ->
            hollow.edgesMeeting(edge.bounds, thickness + tolerance.linear)
        } ?: return null
        val steps = CylindricalSteps(thickness, tolerance, body).joins(local, open) { edge ->
            hollow.edgesMeeting(edge.bounds, thickness + tolerance.linear)
        } ?: return null
        val tapered = TaperedFlats(thickness, tolerance, body::facesOn).joins(local, open) { edge ->
            hollow.edgesMeeting(edge.bounds, tolerance.linear).any { it.distanceTo(edge.midpoint) <= tolerance.linear }
        } ?: return null

        fun exposed(vertex: Vertex): Boolean {
            val at = vertex.position
            return hollow.edgesMeeting(Aabb(at, at), tolerance.linear).any { it.distanceTo(at) <= tolerance.linear }
        }

        val ends = RoundedEnds(thickness, tolerance, body).joins(local, open, ::exposed) ?: return null
        val pairs = RoundIntersections(thickness, tolerance, body).joins(local, open, ::exposed) ?: return null
        return curved + flat + turned + tapered + ends + pairs + steps
    }

    // A finite seam contributes a circular arc of radius thickness between the two normal offsets.
    private fun seamWall(edge: Edge, a: Face, b: Face): Body? {
        val section = Section(edge, listOf(a, b))
        val first = section.direction(a.normalAt(section.at)) * -thickness
        val second = section.direction(b.normalAt(section.at)) * -thickness
        val half = 0.5
        val past = (first + second) * -half
        val loop = listOf(past to null, first to null, second to Vec2(0.0, 0.0))
        return section.swept(loop, "join.${a.name.value}.${b.name.value}")
    }

    fun splineJoin(edge: Edge, a: Face, b: Face): Body? = if (edge.curve is Line) {
        seamWall(edge, b, a)
    } else {
        CornerFills(thickness, tolerance).sweptFill(edge, inward(a, edge), inward(b, edge), "join.${a.name.value}.${b.name.value}")
    }

    fun stepEdges(wall: Face, incident: (Vertex) -> List<Edge>): List<Edge> {
        if (!wall.forward || wall.surface !is Cylinder) return emptyList()
        val ends = wall.edges.filter { !it.isClosed && it.curve is Ellipse }.flatMap { listOf(it.startVertex, it.endVertex) }
        return ends.groupingBy { it }.eachCount().mapNotNull { (vertex, count) ->
            val corner = if (count == 2) incident(vertex) else emptyList()
            if (corner.size == count + 1) corner.singleOrNull { it.curve is Line } else null
        }
    }

    fun stepJoin(edge: Edge, uses: List<Pair<Face, Coedge>>, open: Set<FaceName>): Body? =
        stepSides(edge, uses, open)?.let { stepWall(edge, it) }

    fun stepSides(edge: Edge, uses: List<Pair<Face, Coedge>>, open: Set<FaceName>): Pair<Face, Face>? {
        val line = edge.curve as? Line ?: return null
        if (uses.size != 2 || uses.any { it.first.surface !is Plane || it.first.name in open }) return null
        val (a, use) = uses.first()
        val b = uses.last().first
        val along = if (use.forward) -line.direction else line.direction
        val at = edge.midpoint
        return (a to b).takeIf { insideCorner(a.normalAt(at), b.normalAt(at), along) }
    }

    fun stepWall(edge: Edge, sides: Pair<Face, Face>): Body? {
        val (a, b) = sides
        return sectionFill(edge, a, b, "join.${a.name.value}.${b.name.value}")
    }

    fun cylinderJoins(wall: Face, across: (Edge) -> Face?): List<Body> {
        val surface = wall.surface as? Cylinder ?: return emptyList()
        if (!wall.forward || surface.radius <= thickness + tolerance.linear) return emptyList()
        return wall.loops.flatMap { loop ->
            loop.coedges.mapNotNull { use ->
                val edge = use.edge
                val line = edge.curve as? Line ?: return@mapNotNull null
                if ((line.direction cross surface.frame.z).length > tolerance.angular) return@mapNotNull null
                val plane = across(edge)?.takeIf { it.surface is Plane } ?: return@mapNotNull null
                val along = if (use.forward) -line.direction else line.direction
                val at = edge.midpoint
                if (insideCorner(wall.normalAt(at), plane.normalAt(at), along)) {
                    FillEnds(wall, plane, edge, tolerance).ended(across) {
                        sectionFill(it, wall, plane, "join.${wall.name.value}.${plane.name.value}")
                    }
                } else {
                    null
                }
            }
        }
    }

    private fun insideCorner(normal: Vec3, side: Vec3, along: Vec3): Boolean {
        if ((normal dot (side cross along)) <= tolerance.angular * along.length) return false
        val reach = thickness * sqrt(2.0 / (1.0 + (normal dot side))) - thickness
        return reach > tolerance.linear
    }

    /**
     * The fill at concave edge [e] between [a] and [b], drawn where a plane across the edge cuts it and swept along the
     * edge or turned about its axis. It runs from past the edge, where neither face's slab reaches, to where the two
     * faces' surfaces moved in meet.
     */
    private fun fill(aUse: Coedge, a: Face, b: Face, name: String): Body = sectionFill(aUse.edge, a, b, name)
        ?: CornerFills(thickness, tolerance).fill(aUse.edge, inward(a, aUse.edge), inward(b, aUse.edge), name)
        ?: unbuilt(a, b)

    /** [fill] drawn across the edge, or null where the edge has no known section or a face's surface moved in none across it. */
    private fun sectionFill(e: Edge, a: Face, b: Face, name: String): Body? {
        val section = Section(e, listOf(a, b)).takeIf { it.known } ?: return null
        val p = section.at
        val na = a.normalAt(p)
        val nb = b.normalAt(p)
        val first = section.cut(a, -thickness) ?: return null
        val second = section.cut(b, -thickness) ?: return null
        val edge = section.flat(p)
        val guess = section.flat(p - (na + nb) * (thickness / (1.0 + (na dot nb))))
        val meet = meeting(first, second, guess) ?: unbuilt(a, b)
        val past = edge * 2.0 - meet
        return section.swept(listOf(past to null, first.point to null, meet to first.centre, second.point to second.centre), name)
            ?: unbuilt(a, b)
    }

    /**
     * The slab under [a] run on past its edge [use] with the opened face [o], to where its surface moved in meets the
     * surface the hollow ends on there: [o]'s own where it is flat, [o]'s moved out where it is curved, as the hollow
     * reaches through a curved opened face. Drawn across the edge and swept along it or turned about its axis.
     */
    private fun runOn(a: Face, use: Coedge, o: Face, name: String): Body? {
        val drawn = sectionRunOn(a, use, o, name) ?: return tracedRunOn(a, use, o, name)
        return drawn.body
    }

    /** A run-on, or none where the slab already reaches the surface the hollow ends on. */
    private class RunOn(val body: Body?)

    /** [runOn] drawn across the edge, or null where the edge has no known section or a surface none across it. */
    private fun sectionRunOn(a: Face, use: Coedge, o: Face, name: String): RunOn? {
        val e = use.edge
        val section = Section(e, listOf(a, o)).takeIf { it.known } ?: return null
        val p = section.at
        val n = a.normalAt(p)
        val away = -(n cross (e.curve.derivative(e.start) * (if (use.forward) 1.0 else -1.0))).normalized()
        val cuts = listOf(section.cut(a, -thickness), section.cut(a, 0.0), section.cut(o, if (o.surface is Plane) 0.0 else thickness))
        val (inner, outer, end) = cuts.filterNotNull().takeIf { it.size == cuts.size } ?: return null
        return RunOn(drawnRunOn(section, listOf(inner, outer, end), away, a to o, name))
    }

    /**
     * The run-on drawn across the edge from [cuts], the slab's inner and outer surfaces' and the end's, or none where the
     * slab already reaches the end; [faces] are the slab's and the opened face.
     */
    private fun drawnRunOn(section: Section, cuts: List<Cut>, away: Vec3, faces: Pair<Face, Face>, name: String): Body? {
        val (inner, outer, end) = cuts
        val (a, o) = faces
        val edge = section.flat(section.at)
        val ahead = section.direction(away)
        val crossings = crossingsOf(inner, end).ifEmpty { unbuilt(a, o) }
        // Where the hollow meets the surface it ends on before the slab's own side, the slab already reaches it.
        return crossings.filter {
            ((it - inner.point) dot ahead) > tolerance.linear
        }.minByOrNull { it.distanceTo(inner.point) }?.let { meet ->
            val top = inner.centre?.let { c -> c + (meet - c) * (edge.distanceTo(c) / meet.distanceTo(c)) } ?: (meet + (edge - inner.point))
            section.swept(listOf(edge to null, top to outer.centre, meet to null, inner.point to inner.centre), name) ?: unbuilt(a, o)
        }
    }

    /** [runOn] built from the slab's surface and the surface the hollow ends on, with no section across the edge. */
    private fun tracedRunOn(a: Face, use: Coedge, o: Face, name: String): Body? {
        val e = use.edge
        val fills = CornerFills(thickness, tolerance)
        val under = inward(a, e)
        // The hollow ends on the opened face where it is flat, and on that face moved out where it is curved, as it
        // reaches through it.
        val over = if (o.surface is Plane) CornerFills.Side(o, o.surface, null, 0.0, 1.0) else outward(o, e)
        val t = (e.start + e.end) / 2
        val ahead = -(a.normalAt(e.curve.point(t)) cross (e.curve.derivative(t) * (if (use.forward) 1.0 else -1.0)))
        // Where the opened face runs on smoothly, or the hollow meets the surface it ends on before the slab's own
        // side, the slab already reaches it.
        val below = under.bottom?.point(t) ?: e.curve.point(t)
        return fills.guess(e, under, over, t)?.takeIf { ((it - below) dot ahead.normalized()) > tolerance.linear }?.let {
            fills.fill(e, under, over, name) ?: unbuilt(a, o)
        }
    }

    private fun axisOf(surface: dittocad.kernel.geometry.Surface): Frame? = when (surface) {
        is dittocad.kernel.geometry.Torus -> surface.frame
        is Cylinder -> surface.frame
        is Cone -> surface.frame
        is Sphere -> surface.frame
        else -> null
    }

    private fun coaxial(frame: Frame, axis: Frame): Boolean {
        val off = frame.origin - axis.origin
        return (off - axis.z * (off dot axis.z)).length <= tolerance.linear && (frame.z cross axis.z).length <= tolerance.angular
    }

    /** [f]'s surface moved in under it and [e] moved square onto that. */
    private fun inward(f: Face, e: Edge): CornerFills.Side {
        val inner = f.surface.offset(-thickness * (if (f.forward) 1.0 else -1.0))
        return CornerFills.Side(f, inner, offsetCurve(f, e, inner), -thickness, -1.0)
    }

    /** [f]'s surface moved out over it and [e] moved square onto that. */
    private fun outward(f: Face, e: Edge): CornerFills.Side {
        val outer = f.surface.offset(thickness * (if (f.forward) 1.0 else -1.0))
        return CornerFills.Side(f, outer, ContactCurve(e.curve, outer), thickness, 1.0)
    }

    private fun unbuilt(a: Face, b: Face): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "the corner a shell's walls make at the edge of ${a.name} and ${b.name} is not built yet",
        faces = listOf(a.name, b.name),
    )

    /** Where [first] and [second] cross nearest [guess]. */
    private fun meeting(first: Cut, second: Cut, guess: Vec2): Vec2? = crossingsOf(first, second).minByOrNull { it.distanceTo(guess) }

    /** Where [first] and [second] cross. */
    private fun crossingsOf(first: Cut, second: Cut): List<Vec2> {
        val lineCut = { c: Cut, o: Cut -> o.centre!!.let { centre -> crossings(c.point, c.direction, centre, o.point.distanceTo(centre)) } }
        val found = when {
            first.centre == null && second.centre == null -> {
                val det = first.direction.x * second.direction.y - first.direction.y * second.direction.x
                if (abs(det) <= tolerance.angular) {
                    emptyList()
                } else {
                    val d = second.point - first.point
                    val s = (d.x * second.direction.y - d.y * second.direction.x) / det
                    listOf(first.point + first.direction * s)
                }
            }
            first.centre == null -> lineCut(first, second)
            second.centre == null -> lineCut(second, first)
            else -> circles(first.centre, first.point.distanceTo(first.centre), second.centre, second.point.distanceTo(second.centre))
        }
        return found
    }

    /** Where the circles about [c0] of [r0] and about [c1] of [r1] cross. */
    private fun circles(c0: Vec2, r0: Double, c1: Vec2, r1: Double): List<Vec2> {
        val d = c0.distanceTo(c1)
        if (d <= tolerance.linear || d > r0 + r1 || d < abs(r0 - r1)) return emptyList()
        val along = (d * d + r0 * r0 - r1 * r1) / (2 * d)
        val h = sqrt(maxOf(0.0, r0 * r0 - along * along))
        val u = (c1 - c0) * (1.0 / d)
        val mid = c0 + u * along
        val side = Vec2(-u.y, u.x) * h
        return listOf(mid + side, mid - side)
    }

    /** Where the line through [point] along [direction] crosses the circle about [centre] of [radius]. */
    private fun crossings(point: Vec2, direction: Vec2, centre: Vec2, radius: Double): List<Vec2> {
        val d = direction * (1.0 / sqrt(direction dot direction))
        val f = point - centre
        val b = f.x * d.x + f.y * d.y
        val c = f.x * f.x + f.y * f.y - radius * radius
        val disc = b * b - c
        if (disc < 0.0) return emptyList()
        val root = sqrt(disc)
        return listOf(-b - root, -b + root).map { point + d * it }
    }

    /** A loop through [pieces], each reached along a line or, with a centre, the shorter arc about it. */
    private fun loopOf(pieces: List<Pair<Vec2, Vec2?>>): ProfileLoop.Path {
        fun segments(order: List<Pair<Vec2, Vec2?>>, centres: List<Vec2?>): List<Segment> = order.indices.map { k ->
            val from = order[k].first
            val to = order[(k + 1) % order.size].first
            val centre = centres[k]
            if (centre == null) Segment.LineTo(to) else Segment.ArcTo(to, centre, ((from - centre) cross (to - centre)) > 0.0)
        }
        // The arc into each point is drawn from the point before it.
        val centres = pieces.indices.map { pieces[(it + 1) % pieces.size].second }
        val path = ProfileLoop.Path(pieces.first().first, segments(pieces, centres))
        if (path.isCounterclockwise) return path
        val back = pieces.reversed()
        val backCentres = back.indices.map { back[it].second }
        return ProfileLoop.Path(back.first().first, segments(back, backCentres))
    }

    /** The closed path through [points], turning counterclockwise. */
    private fun ccw(points: List<Vec2>): ProfileLoop.Path {
        val path = ProfileLoop.Path(points.first(), points.drop(1).map { Segment.LineTo(it) } + Segment.LineTo(points.first()))
        return if (path.isCounterclockwise) path else ProfileLoop.Path(points.first(), points.reversed().map { Segment.LineTo(it) })
    }

    private fun joined(bodies: List<Body>): Body = combined(bodies).solid

    /**
     * [bodies] joined, split in two halves across the way they spread furthest, each half joined first: each join meets
     * bodies that lie together, so what one half adds is near the other only along where they meet.
     */
    private fun combined(bodies: List<Body>): WallJoin {
        if (bodies.size == 1) return WallJoin(bodies.single())
        // Where a piece lies is read off its corners: its exact bounds would trace every curved edge it has.
        val centres = bodies.map { b ->
            b.vertices.map { it.position }.takeIf { it.isNotEmpty() }?.let { ps -> ps.reduce(Vec3::plus) / ps.size.toDouble() }
                ?: b.bounds.let { box -> (box.min + box.max) / 2.0 }
        }
        val ways = listOf<(Vec3) -> Double>({ it.x }, { it.y }, { it.z })
        val way = ways.maxBy { w -> centres.maxOf(w) - centres.minOf(w) }
        val order = bodies.indices.sortedBy { way(centres[it]) }.map { bodies[it] }
        val half = order.size / 2
        return combined(order.take(half)).joined(combined(order.drop(half)), tolerance)
    }
}
