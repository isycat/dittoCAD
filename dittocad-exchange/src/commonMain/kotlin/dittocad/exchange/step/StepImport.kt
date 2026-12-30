package dittocad.exchange.step

import dittocad.kernel.Tasks
import dittocad.kernel.boolean.withSeamsMerged
import dittocad.kernel.boolean.withSharedEdgesSeparated
import dittocad.kernel.boolean.withSplitEdgesJoined
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.Finding
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.offsetAlongNormal
import dittocad.kernel.geometry.readTo
import dittocad.kernel.geometry.startingAt
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.closesWhole
import dittocad.kernel.topology.facingAlike
import dittocad.kernel.topology.facingIn
import dittocad.kernel.topology.facingOut
import dittocad.kernel.topology.poledClear
import dittocad.kernel.topology.transformed
import dittocad.kernel.topology.withEdgesOnTheirFaces
import dittocad.numbers.Message
import kotlin.math.abs
import kotlin.math.tan

/**
 * A solid read from a file, under its name, with what the structural check found wrong with it, if anything, and the
 * [accuracy] in millimetres its geometry was checked to: the file's own, or as far as the writer's edges stray from
 * their faces where that is within [StepImport.EDGE_FIT]. Its [colour] and its [faceColours] are those the
 * file styles it and its faces with, if any.
 */
class ImportedSolid(
    val name: String,
    val body: Body,
    val findings: List<Finding>,
    val accuracy: Double = Tolerance.DEFAULT.linear,
    val colour: Colour? = null,
    val faceColours: Map<FaceName, Colour> = emptyMap(),
    val material: StepMaterial? = null,
)

/**
 * Reads the solids of a STEP file (AP203, AP214 or AP242): every manifold B-rep, with its voids, in millimetres whatever
 * unit the file was written in. Faces on planes, cylinders, cones, spheres and tori are read as they are; an edge on a
 * line, circle, ellipse, B-spline, or the arc of a hyperbola or a parabola it runs along, too, and a B-spline between two such faces that strays from them further than
 * [LOOSEST_FIT] as the curve where their surfaces meet, the branch the B-spline follows. Geometry the kernel cannot hold yet, B-spline surfaces among it, fails with the entity
 * it is in named.
 */
object StepImport {
    /**
     * How far a writer's edge may stray from its faces and still be read as lying on them, in millimetres
     * ([LOOSEST_FIT]). Writers fit an edge where two surfaces meet as a B-spline, mostly to well under this but often
     * beyond the accuracy it states; an edge further off is named.
     */
    const val EDGE_FIT = LOOSEST_FIT

    /**
     * The solids [text] holds. A file split from one just read is taken as that read it, not parsed again; where [leave],
     * it is left for the read to come as well, as where a file's solids are looked at while it is read, before it opens.
     */
    fun read(
        text: String,
        tolerance: Tolerance = Tolerance.DEFAULT,
        tasks: Tasks = Tasks.ONE_BY_ONE,
        leave: Boolean = false,
    ): List<ImportedSolid> =
        Reading((if (leave) SplitFiles.peek(text) else SplitFiles.take(text)) ?: StepFile.parse(text), tolerance, tasks).solids()
}

/** Each solid of [file], with its representation context, and every place the file's assemblies put it. */
internal fun usesOf(file: StepFile): List<Triple<StepEntity, StepEntity, List<Instance>>> =
    Reading(file, Tolerance.DEFAULT, Tasks.ONE_BY_ONE).uses()

private class Reading(private val file: StepFile, private val tolerance: Tolerance, private val tasks: Tasks) {
    /** The context of the representation each geometric item is in, by the item's id: where its units are. */
    private val contexts: Map<Int, StepEntity> = file.ofTypes(file.types.filter { it.endsWith("REPRESENTATION") }).flatMap { entity ->
        entity.records.filterKeys {
            it.endsWith("REPRESENTATION")
        }.values.filter { it.size >= REPRESENTATION_ATTRIBUTES }.flatMap { attributes ->
            val context = (attributes[2] as? StepValue.Reference)?.let { file.entities[it.id] }
            val items = (attributes[1] as? StepValue.Items)?.values.orEmpty().filterIsInstance<StepValue.Reference>()
            if (context == null) emptyList() else items.map { it.id to context }
        }
    }.toMap()

    /** Millimetres per unit of length of the solid being read. */
    private var scale = 1.0

    /** Radians per unit of plane angle of the solid being read. */
    private var angle = 1.0

    /** The distance the solid's context says its geometry is accurate to, in millimetres: how far a B-spline edge may stray. */
    private var accuracy = 0.0
    private class ReadEdge(val edge: Edge, val first: Vertex, val sense: Boolean)

    private val vertices = LinkedHashMap<Int, Vertex>()
    private val edges = LinkedHashMap<Int, ReadEdge>()
    private val surfaces = LinkedHashMap<Int, StepSwept.Swept>()

    /** The file's solids, in the order it numbers them; a file of none says what it holds instead. */
    private fun solidEntities(): List<StepEntity> {
        val solids = file.ofTypes(SOLIDS)
        if (solids.isEmpty()) {
            val instead = when {
                file.types.any { it.startsWith("TESSELLATED_") } -> ", only tessellated shapes, which are not read yet"
                file.ofType("SHELL_BASED_SURFACE_MODEL").isNotEmpty() -> ", only surfaces, which are not read yet"
                else -> ""
            }
            throw StepException("the file holds no solid B-rep$instead")
        }
        return solids
    }

    fun solids(): List<ImportedSolid> {
        val names = LinkedHashSet<String>()
        val placed = LinkedHashSet<String>()
        return solidEntities().flatMap { solid ->
            useUnitsOf(solid)
            val attributes = solid.attributes()
            val name = attributes[0].label().ifBlank { "solid ${solid.id}" }.let { unique(it, names) }
            val outerShell = file[attributes[1]]
            // One solid's faces go by names apart, its voids' with the rest: each shell counts its faces from the first.
            val faceNames = LinkedHashSet<String>()
            // A shell written with a few faces against the rest is read with all facing alike, and out of what they bound.
            val written = shell(outerShell, name, faceNames, turned = false)
            val outer = facingAlike(written).let { if (it === written) it else facingOut(it) }
            val voids = if (solid.has("BREP_WITH_VOIDS")) {
                attributes[2].items().flatMap { void ->
                    val oriented = file[void]
                    val turned = oriented.attributes()[3].flag()
                    // Some writers write a void's shell facing into the void already and turn it all the same.
                    facingIn(facingAlike(shell(file[oriented.attributes()[2]], name, faceNames, turned = !turned)))
                }
            } else {
                emptyList()
            }
            // A writer's loose fit of an edge where two faces meet is laid on the curve they meet in;
            // a curve it wrote in pieces between the same faces, as a circle in two arcs, is read as the one curve.
            val body = Body(outer + voids).withSharedEdgesSeparated().withEdgesOnTheirFaces(tolerance).withSeamsMerged(tolerance)
                .withSplitEdgesJoined(tolerance)
            // A solid's own accuracy is known once its faces' edges are gauged, which the check does on its way.
            val worked = { read: Body ->
                Tolerance(
                    linear = maxOf(
                        tolerance.linear,
                        accuracy,
                        read.fit.takeIf { it <= StepImport.EDGE_FIT } ?: 0.0,
                    ),
                )
            }
            // A solid missing faces is open, and the check would only say so edge by edge: the faces not read say why.
            val findings = unread.remove(name)?.takeIf { it.isNotEmpty() } ?: BodyCheck.findings(body, tasks, worked)
            val checkedTo = worked(body).linear
            val faceColoured = colouredFaces(body, faceColours[name].orEmpty())
            // Each place an assembly puts it, named by the uses that put it there; a solid of no assembly stands as it is.
            instances.of(solid).map { instance ->
                val at = if (instance.placing == Transform.IDENTITY) body else body.transformed(instance.placing)
                ImportedSolid(
                    unique((instance.path + name).joinToString("/"), placed),
                    at,
                    findings,
                    checkedTo,
                    colours[solid.id] ?: colours[outerShell.id],
                    faceColoured,
                    instance.material,
                )
            }
        }
    }

    /**
     * The colours of [body]'s faces, by the name each face goes by, from [written], the colours the file gave the faces it
     * wrote: a face read from pieces the file wrote, as a hole's wall in two halves, takes its own piece's colour, or else
     * the first colour among the pieces it answers to, so no colour is kept for a name no face goes by.
     */
    private fun colouredFaces(body: Body, written: Map<FaceName, Colour>): Map<FaceName, Colour> {
        if (written.isEmpty()) return written
        return body.faces.mapNotNull { face ->
            (written[face.name] ?: face.origins.sortedBy { it.value }.firstNotNullOfOrNull { written[it] })?.let { face.name to it }
        }.toMap()
    }

    /** How far the B-spline edges of [body] stray from their faces, at their middles, where the check measures. */
    private val instances by lazy { Instances(file) { frame(it) } }

    /** Each solid, the context its units are in, and each place it stands, its placements read in those units. */
    fun uses(): List<Triple<StepEntity, StepEntity, List<Instance>>> = solidEntities().map { solid ->
        useUnitsOf(solid)
        Triple(solid, contextOf(solid), instances.of(solid))
    }

    /** The colours the file styles its items with, by the item's id. */
    private val colours: Map<Int, Colour> by lazy { StepStyles.of(file) }

    /** The colours of each solid's faces the file styles, by the solid's name. */
    private val faceColours = LinkedHashMap<String, MutableMap<FaceName, Colour>>()

    /** The faces of each solid that could not be read, by the solid's name, each with why. */
    private val unread = LinkedHashMap<String, MutableList<Finding>>()

    /**
     * The faces of [shell] that can be read: a face on geometry the kernel cannot hold yet is left out, and said, so the
     * rest of the solid, and the rest of the file, are still read.
     */
    private fun shell(shell: StepEntity, solid: String, names: MutableSet<String>, turned: Boolean): List<Face> =
        shell.attributes()[1].items().flatMapIndexed { index, reference ->
            try {
                faces(file[reference], solid, index, names, turned)
            } catch (unreadable: StepException) {
                unread.getOrPut(solid) { ArrayList() } += Finding(Message.of("a face is not read: ") + unreadable.said)
                emptyList()
            } catch (failed: IllegalArgumentException) {
                // The kernel refused what the face asked of it: the face is not read, and the kernel's words say why.
                val id = (reference as? StepValue.Reference)?.id
                unread.getOrPut(solid) { ArrayList() } += Finding("face #$id is not read: ${failed.message}")
                emptyList()
            }
        }

    /**
     * [read], or where it is a B-spline surface closed along v alone, it turned closed along u, where the kernel follows a
     * face round, and whether it was: turned so, its normal runs the other way, and the face with it.
     */
    private fun turnedRound(read: Surface): Pair<Surface, Boolean> = when {
        read is BSplineSurface && closedAlongVAlone(read) -> read.transposed() to true
        // Turned with its base, its normal runs the other way too: the same points lie the distance the other way along it.
        read is OffsetSurface && closedAlongVAlone(read.base) -> OffsetSurface(read.base.transposed(), -read.distance) to true
        else -> read to false
    }

    private fun faces(face: StepEntity, solid: String, index: Int, names: MutableSet<String>, turned: Boolean): List<Face> {
        val (nameValue, bounds, surfaceValue, sense) = face.attributes("ADVANCED_FACE")
        val read = surfaces.getOrPut(file[surfaceValue].id) { surface(file[surfaceValue]) }
        val (shared, across) = turnedRound(read.surface)
        val bounded = bounds.items().mapNotNull { reference ->
            val bound = file[reference]
            val (_, loopValue, orientation) = bound.attributes()
            val loopEntity = file[loopValue]
            if (loopEntity.has("VERTEX_LOOP")) {
                pointBound(loopEntity, shared, face)
                return@mapNotNull null
            }
            val loop = Loop(loopEntity.attributes("EDGE_LOOP")[1].items().map { coedge(file[it]) })
            if (orientation.flag() != turned) loop else loop.reversed()
        }
        val name = nameValue.label().ifBlank { "$solid.face$index" }.let { unique(it, names) }
        val forward = ((sense.flag() != turned) != across) != read.turned
        // The kernel's B-spline faces keep a seam used both ways, as the file writes it; its analytic faces hold none.
        val loops = if (shared is BSplineSurface || shared is OffsetSurface) bounded else withoutSeams(bounded)
        val colour = colours[face.id]
        return parts(shared, bounded, loops, forward).mapIndexed { half, (surface, partLoops) ->
            // The second of two halves is named after the first.
            val partName = if (half == 0) name else unique("$name.half", names)
            colour?.let { faceColours.getOrPut(solid) { LinkedHashMap() }[FaceName(partName)] = it }
            Face(surface, forward, partLoops, FaceName(partName))
        }
    }

    /**
     * The surfaces a face is held on, each with its loops: one. A whole sphere, torus or B-spline surface closed both ways
     * round, its seams or a lone point at its pole all its bounds, is one whole face with no loops ([isWhole]). A torus
     * face has its tube's seam off it ([seamed]); a sphere face its poles off its edges, and off the face where a frame
     * keeps them so ([poled], [poledClear]): it may hold one, as a dome does.
     */
    private fun parts(shared: Surface, bounded: List<Loop>, loops: List<Loop>, forward: Boolean): List<Pair<Surface, List<Loop>>> {
        val whole = (if (shared is BSplineSurface) onlySeams(bounded) else loops.isEmpty()) && closesWhole(shared)
        if (whole) return listOf(shared to emptyList())
        return when (shared) {
            is Torus -> listOf(seamed(shared, loops, forward) to loops)
            is Sphere -> listOf(poledClear(poled(shared, loops, forward), loops) to loops)
            else -> listOf(shared to loops)
        }
    }

    /**
     * A face bounded at a lone point, a VERTEX_LOOP, as a cone's apex or a sphere's pole: where the surface's parameters
     * gather to that point, the face needs no bound there, as the kernel's own faces have none. A lone point anywhere else
     * bounds nothing the kernel can hold, and is refused, named.
     */
    private fun pointBound(loop: StepEntity, surface: Surface, face: StepEntity) {
        val at = vertex(file[loop.attributes("VERTEX_LOOP")[1]]).position
        val (du, _) = surface.derivatives(surface.parameters(at))
        val onSurface = abs(surface.signedDistance(at)) <= maxOf(tolerance.linear, accuracy)
        if (!onSurface || du.length > maxOf(tolerance.linear, accuracy)) {
            throw StepException("#${face.id}: a face bounded at a lone point where its surface does not gather to one is not read")
        }
    }

    private fun coedge(use: StepEntity): Coedge {
        val attributes = use.attributes("ORIENTED_EDGE")
        val edgeEntity = file[attributes[ORIENTED_ELEMENT]]
        val read = edges.getOrPut(edgeEntity.id) { edge(edgeEntity) }
        // The kernel's edge runs up its curve; STEP's from its first vertex to its last, along or against the curve.
        val alike = if (read.edge.isClosed) read.sense else read.edge.startVertex === read.first
        return Coedge(read.edge, attributes[ORIENTED_ORIENTATION].flag() == alike)
    }

    private fun edge(entity: StepEntity): ReadEdge {
        val attributes = entity.attributes("EDGE_CURVE")
        val curve = curve(file[attributes[EDGE_GEOMETRY]], entity)
        val (first, last) = endVertices(file[attributes[EDGE_FIRST]], file[attributes[EDGE_LAST]], curve)
        val sense = attributes[EDGE_SENSE].flag()
        val (start, end) = if (sense) first to last else last to first
        val period = curve.period
        val parameterOf = endsOf(curve)
        val upFrom = { a: Vertex, b: Vertex ->
            val from = parameterOf(a)
            from to
                (
                    period?.let { p -> parameterOf(b).let { t -> generateSequence(t) { it + p }.first { it > from } } }
                        ?: parameterOf(b)
                    )
        }
        val built = when {
            period != null && start === end -> curve.parameter(start.position).let { Edge(curve, it, it + period, start, end) }
            // A closed B-spline runs once round its knots' span from its one vertex: where the knots begin, or, where a
            // writer put the vertex elsewhere on it, from there, the curve begun anew at that point.
            curve is BSplineCurve && start === end -> roundFrom(curve, start).let { Edge(it, it.from, it.to, start, end) }
            else -> upFrom(start, end).let { roundTheJoin(curve, start, end, it) }.let { (from, to) ->
                if (to >= from) Edge(curve, from, to, start, end) else Edge(curve, to, from, end, start)
            }
        }
        return ReadEdge(built, first, sense)
    }

    /**
     * The vertices an edge on [curve] runs from and to: one where the file writes the two apart in one place and the
     * curve comes round to it, as a writer leaves a rim whose seam it took out. Read as two, the rim closed no loop. It
     * is the one read already, where one was: the edges beside the rim end there. Ends further apart are an arc's own,
     * however loosely the file keeps its edges.
     */
    private fun endVertices(first: StepEntity, last: StepEntity, curve: Curve): Pair<Vertex, Vertex> {
        val firstRead = first.id in vertices
        val (from, to) = vertex(first) to vertex(last)
        val near = tolerance.linear
        val meetsItself = { spline: BSplineCurve -> spline.point(spline.from).distanceTo(spline.point(spline.to)) <= near }
        val comesRound = curve.period != null || (curve is BSplineCurve && meetsItself(curve))
        if (from === to || !comesRound || from.position.distanceTo(to.position) > near) return from to to
        val both = if (firstRead) from else to
        vertices[first.id] = both
        vertices[last.id] = both
        return both to both
    }

    /**
     * The parameter of a vertex on [curve]: where the curve is a B-spline that does not close and the vertex lies at
     * one of its ends, as a file's edges almost all start and end, that end's, read off its knots; elsewhere searched for
     * ([Curve.parameter]). A search for the nearest point of a spline was a sixth of reading a file's faces.
     */
    private fun endsOf(curve: Curve): (Vertex) -> Double {
        val search = { vertex: Vertex -> curve.parameter(vertex.position) }
        if (curve !is BSplineCurve) return search
        // As near as a search itself takes a point to lie on the curve: any nearer an end is that end.
        val near = Tolerance.DEFAULT.linear
        val (first, last) = curve.point(curve.from) to curve.point(curve.to)
        if (first.distanceTo(last) <= 2 * near) return search
        return { vertex ->
            when {
                vertex.position.distanceTo(first) <= near -> curve.from
                vertex.position.distanceTo(last) <= near -> curve.to
                else -> search(vertex)
            }
        }
    }

    /**
     * [found], the parameters of [start] and [end] on [curve], with a vertex where a B-spline ends where it starts read
     * at the end the edge's sense says: the curve's start for the edge's first vertex, its end for the last. The point is
     * at both, and the nearer parameter is either: an edge up the last eighth of a hole's rim to that point, read as
     * coming down from it, ran the other seven eighths, the wrong way round the hole.
     */
    private fun roundTheJoin(curve: Curve, start: Vertex, end: Vertex, found: Pair<Double, Double>): Pair<Double, Double> {
        val (from, to) = found
        if (curve !is BSplineCurve || to >= from) return found
        val near = maxOf(tolerance.linear, accuracy)
        val join = curve.point(curve.from)
        return when {
            join.distanceTo(curve.point(curve.to)) > near -> found
            end.position.distanceTo(join) <= near -> from to curve.to
            start.position.distanceTo(join) <= near -> curve.from to to
            else -> found
        }
    }

    /** [curve], closed, begun at [vertex] where that lies on it away from its join: the same curve, once round from there. */
    private fun roundFrom(curve: BSplineCurve, vertex: Vertex): BSplineCurve {
        val near = maxOf(tolerance.linear, accuracy)
        val join = curve.point(curve.from)
        if (vertex.position.distanceTo(join) <= near || join.distanceTo(curve.point(curve.to)) > near) return curve
        return curve.startingAt(curve.parameter(vertex.position))
    }

    private fun vertex(entity: StepEntity): Vertex = vertices.getOrPut(entity.id) {
        Vertex(point(file[entity.attributes("VERTEX_POINT")[1]]))
    }

    private fun curve(entity: StepEntity, edge: StepEntity): Curve = when {
        entity.has("LINE") -> {
            val (_, origin, vector) = entity.attributes("LINE")
            Line(point(file[origin]), direction(file[file[vector].attributes("VECTOR")[1]]))
        }
        entity.has("CIRCLE") -> entity.attributes("CIRCLE").let { Circle(frame(file[it[1]]), length(it[2])) }
        entity.has("ELLIPSE") -> entity.attributes("ELLIPSE").let { (_, placement, major, minor) ->
            Ellipse(frame(file[placement]), length(major), length(minor))
        }
        entity.has("SURFACE_CURVE") || entity.has("SEAM_CURVE") -> curve(file[entity.attributes(entity.types.first())[1]], edge)
        StepSplines.isCurve(entity) -> StepSplines.curve(entity, file, scale)
        entity.has("HYPERBOLA") -> entity.attributes("HYPERBOLA").let { (_, placement, a, b) ->
            arcEnds(entity, edge).let { (from, to) -> StepConics.hyperbolaArc(frame(file[placement]), length(a), length(b), from, to) }
        }
        entity.has("PARABOLA") -> entity.attributes("PARABOLA").let { (_, placement, focal) ->
            arcEnds(entity, edge).let { (from, to) -> StepConics.parabolaArc(frame(file[placement]), length(focal), from, to) }
        }
        else -> throw StepException("#${entity.id}: an edge on a ${described(entity)} is not read yet")
    }

    /** Where [edge] starts and ends on the conic [entity]: a conic is read as the arc an edge uses, and only for one. */
    private fun arcEnds(entity: StepEntity, edge: StepEntity): Pair<Vec3, Vec3> {
        if (!edge.has("EDGE_CURVE")) throw StepException("#${entity.id}: a ${entity.type.lowercase()} that bounds no edge is not read yet")
        val attributes = edge.attributes("EDGE_CURVE")
        return vertex(file[attributes[EDGE_FIRST]]).position to vertex(file[attributes[EDGE_LAST]]).position
    }

    /** The surface [entity] is, with whether its normal runs against the one the file defines ([StepSwept.Swept]). */
    private fun surface(entity: StepEntity): StepSwept.Swept = when (entity.type) {
        "SURFACE_OF_LINEAR_EXTRUSION" -> sweptAttributes(entity).let { (_, profile, vector) ->
            val (_, orientation, magnitude) = file[vector].attributes("VECTOR")
            StepSwept.extrusion(curve(file[profile], entity), direction(file[orientation]) * length(magnitude), reach)
        }
        "SURFACE_OF_REVOLUTION" -> sweptAttributes(entity).let { (_, profile, axis) ->
            val (_, location, along) = file[axis].attributes("AXIS1_PLACEMENT")
            val direction = along.takeUnless { it == StepValue.Unset }?.let { direction(file[it]) } ?: Vec3.Z
            StepSwept.revolution(curve(file[profile], entity), point(file[location]), direction, reach)
        }
        "OFFSET_SURFACE" -> entity.attributes().let { (_, basis, distance) ->
            val read = surface(file[basis])
            // Read with its normal turned, the base has the offset's points the distance the other way along it.
            val along = length(distance) * if (read.turned) -1.0 else 1.0
            val offset = read.surface.offsetAlongNormal(along)
                ?: throw StepException("#${entity.id}: a face on an offset of a ${described(file[basis])} to a line or point is not read")
            StepSwept.Swept(offset, read.turned)
        }
        else -> StepSwept.Swept(elementary(entity), false)
    }

    /** A swept surface's name, the curve it sweeps and how: refused, named, where the file writes fewer. */
    private fun sweptAttributes(entity: StepEntity): List<StepValue> = entity.attributes().also {
        if (it.size < SWEPT_ATTRIBUTES) {
            throw StepException("#${entity.id}: a ${entity.type.lowercase()} with ${it.size} attributes, not $SWEPT_ATTRIBUTES")
        }
    }

    /**
     * How far the file's solids reach along a line: between the parameters of the line where its vertices lie, and as
     * far again each way, at least a millimetre: no face passes that, however its edges bulge between its vertices.
     */
    private val reach = StepSwept.Reach { origin, direction ->
        val unit = direction dot direction
        var low = Double.POSITIVE_INFINITY
        var high = Double.NEGATIVE_INFINITY
        for (p in vertexPoints) {
            val t = ((p - origin) dot direction) / unit
            if (t < low) low = t
            if (t > high) high = t
        }
        val (minT, maxT) = if (vertexPoints.isEmpty()) 0.0 to 0.0 else low to high
        val margin = maxOf((maxT - minT) / 2, 1.0 / kotlin.math.sqrt(unit))
        (minT - margin)..(maxT + margin)
    }

    /** Every vertex the file places, in the units of the solid being read. */
    private val vertexPoints: List<Vec3> by lazy { file.ofType("VERTEX_POINT").map { point(file[it.attributes("VERTEX_POINT")[1]]) } }

    private fun elementary(entity: StepEntity): Surface {
        // Its edges lie off it by up to the accuracy the file states, and a point beside the last along one is trusted that near.
        if (StepSplines.isSurface(entity)) return StepSplines.surface(entity, file, scale).readTo(accuracy)
        if (entity.types.size > 1) throw StepException("#${entity.id}: a face on a ${described(entity)} is not read yet")
        val attributes = entity.attributes()
        val frame = { frame(file[attributes[1]]) }
        return when (entity.type) {
            "PLANE" -> Plane(frame())
            "CYLINDRICAL_SURFACE" -> Cylinder(frame(), length(attributes[SIZE]))
            "SPHERICAL_SURFACE" -> Sphere(frame(), length(attributes[SIZE]))
            "TOROIDAL_SURFACE" -> Torus(frame(), length(attributes[SIZE]), length(attributes[SECOND_SIZE]))
            // A torus whose tube crosses its axis, as a fillet round a narrow hole is, is the same torus to the kernel; its
            // inner part, as a round larger than the shaft it runs round is, is the kernel's torus of a negative major radius.
            "DEGENERATE_TOROIDAL_SURFACE" -> {
                val outer = attributes.getOrNull(SECOND_SIZE + 1)?.flag() ?: true
                Torus(frame(), length(attributes[SIZE]) * (if (outer) 1.0 else -1.0), length(attributes[SECOND_SIZE]))
            }
            "CONICAL_SURFACE" -> Cone(frame(), length(attributes[SIZE]), tan(attributes[SECOND_SIZE].number() * angle))
            else -> throw StepException("#${entity.id}: a face on a ${entity.type.lowercase()} is not read yet")
        }
    }

    private fun frame(placement: StepEntity): Frame {
        val attributes = placement.attributes("AXIS2_PLACEMENT_3D")
        val origin = point(file[attributes[1]])
        val z = attributes[2].takeUnless { it == StepValue.Unset }?.let { direction(file[it]) } ?: Vec3.Z
        val x = attributes[3].takeUnless { it == StepValue.Unset }?.let { direction(file[it]) } ?: z.anyPerpendicular()
        return Frame.fromZ(origin, z, x)
    }

    private fun point(entity: StepEntity): Vec3 = entity.readTriple("CARTESIAN_POINT", scale)

    private fun direction(entity: StepEntity): Vec3 = entity.readTriple("DIRECTION").normalized()

    private fun length(value: StepValue): Double = value.number() * scale

    /** The representation context [solid] is in: the one its representation names, or the file's only one. */
    private fun contextOf(solid: StepEntity): StepEntity = contexts[solid.id] ?: file.ofType("GLOBAL_UNIT_ASSIGNED_CONTEXT").singleOrNull()
        ?: throw StepException("#${solid.id}: no representation context gives this solid's units")

    private fun useUnitsOf(solid: StepEntity) {
        val context = contextOf(solid)
        val units = context.attributes("GLOBAL_UNIT_ASSIGNED_CONTEXT")[0].items().map { file[it] }
        scale =
            units.firstOrNull { it.has("LENGTH_UNIT") }?.let(::unitScale)
                ?: throw StepException("#${context.id}: a context without a unit of length")
        angle = units.firstOrNull { it.has("PLANE_ANGLE_UNIT") }?.let(::angleScale) ?: 1.0
        accuracy = if (context.has("GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT")) {
            context.attributes("GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT")[0].items().map { file[it] }
                .filter { file[it.attributes()[1]].has("LENGTH_UNIT") }
                .maxOfOrNull { it.attributes()[0].number() * unitScale(file[it.attributes()[1]]) } ?: 0.0
        } else {
            0.0
        }
    }

    /** Millimetres per [unit] of length. */
    private fun unitScale(unit: StepEntity): Double = when {
        unit.has("SI_UNIT") -> when (val prefix = unit.attributes("SI_UNIT")[0]) {
            is StepValue.Enumeration ->
                METRE_IN_MM *
                    (PREFIXES[prefix.value] ?: throw StepException("#${unit.id}: unit prefix ${prefix.value}"))
            else -> METRE_IN_MM
        }
        unit.has("CONVERSION_BASED_UNIT") -> {
            val measure = file[unit.attributes("CONVERSION_BASED_UNIT")[1]]
            val (amount, base) = measure.attributes(measure.types.first { it.endsWith("MEASURE_WITH_UNIT") })
            amount.number() * unitScale(file[base])
        }
        else -> throw StepException("#${unit.id}: a unit of length dittoCAD does not know")
    }

    /** Radians per [unit] of plane angle. */
    private fun angleScale(unit: StepEntity): Double = when {
        unit.has("SI_UNIT") -> 1.0
        unit.has("CONVERSION_BASED_UNIT") -> {
            val measure = file[unit.attributes("CONVERSION_BASED_UNIT")[1]]
            val (amount, base) = measure.attributes(measure.types.first { it.endsWith("MEASURE_WITH_UNIT") })
            amount.number() * angleScale(file[base])
        }
        else -> throw StepException("#${unit.id}: a unit of angle dittoCAD does not know")
    }

    private fun unique(name: String, taken: MutableSet<String>): String =
        generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name#$it" }.first { taken.add(it) }
}

/** What an instance is, its generic supertypes left out: `rational_b_spline_surface b_spline_surface_with_knots`, not seven names. */
private fun described(entity: StepEntity): String =
    entity.types.filterNot { it in GENERIC_TYPES }.sortedDescending().joinToString(" ").lowercase()

private val GENERIC_TYPES =
    setOf(
        "REPRESENTATION_ITEM",
        "GEOMETRIC_REPRESENTATION_ITEM",
        "SURFACE",
        "BOUNDED_SURFACE",
        "CURVE",
        "BOUNDED_CURVE",
        "B_SPLINE_SURFACE",
        "B_SPLINE_CURVE",
    )

internal fun StepValue.items(): List<StepValue> = (this as? StepValue.Items)?.values ?: throw StepException("expected a list, found $this")

internal fun StepValue.text(): String = (this as? StepValue.Text)?.value ?: ""

/** A name as a file gives it: blank where it gives none, and where it writes "NONE", as some writers do for every name. */
internal fun StepValue.label(): String = text().takeUnless { it == NO_NAME }.orEmpty()

private const val NO_NAME = "NONE"

internal fun StepValue.flag(): Boolean = when ((this as? StepValue.Enumeration)?.value) {
    "T" -> true
    "F" -> false
    else -> throw StepException("expected .T. or .F., found $this")
}

internal fun StepValue.number(): Double = when (this) {
    is StepValue.Number -> value
    is StepValue.Integer -> value.toDouble()
    is StepValue.Typed -> value.number()
    else -> throw StepException("expected a number, found $this")
}

internal fun StepValue.reference(): Int = (this as? StepValue.Reference)?.id ?: throw StepException("expected a reference, found $this")

private const val METRE_IN_MM = 1000.0

/** EDGE_CURVE's attributes after its name: its first and last vertices, its curve, and whether it runs along the curve. */
private const val EDGE_FIRST = 1
private const val EDGE_LAST = 2
private const val EDGE_GEOMETRY = 3
private const val EDGE_SENSE = 4

/** ORIENTED_EDGE's edge and whether it is used along it. */
private const val ORIENTED_ELEMENT = 3
private const val ORIENTED_ORIENTATION = 4

/** An elementary surface's size after its name and placement (a radius), and its second (a minor radius, a cone's angle). */
private const val SIZE = 2
private const val SECOND_SIZE = 3

/** A swept surface's name, its curve and its vector or axis. */
private const val SWEPT_ATTRIBUTES = 3

/** A representation's name, items and context. */
private const val REPRESENTATION_ATTRIBUTES = 3

/** The records a solid B-rep is written as. */
internal val SOLIDS = listOf("MANIFOLD_SOLID_BREP", "BREP_WITH_VOIDS")
internal val PREFIXES = mapOf("MILLI" to 1e-3, "CENTI" to 1e-2, "DECI" to 1e-1, "KILO" to 1e3, "MICRO" to 1e-6, "NANO" to 1e-9)
