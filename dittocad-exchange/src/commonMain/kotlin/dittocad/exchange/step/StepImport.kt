package dittocad.exchange.step

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.Finding
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.transformed
import dittocad.numbers.Message
import kotlin.math.abs
import kotlin.math.tan

/** A solid read from a file, under its name, with what the structural check found wrong with it, if anything. */
class ImportedSolid(val name: String, val body: Body, val findings: List<Finding>)

/**
 * Reads the solids of a STEP file (AP203, AP214 or AP242): every manifold B-rep, with its voids, in millimetres whatever
 * unit the file was written in. Faces on planes, cylinders, cones, spheres and tori are read as they are; an edge on a
 * line, circle or ellipse too, and an edge on a B-spline between two such faces as the curve where their surfaces meet,
 * the branch the B-spline follows. Geometry the kernel cannot hold yet, B-spline surfaces among it, fails with the entity
 * it is in named.
 */
object StepImport {
    fun read(text: String, tolerance: Tolerance = Tolerance.DEFAULT): List<ImportedSolid> =
        Reading(StepFile.parse(text), tolerance).solids()
}

private class Reading(private val file: StepFile, private val tolerance: Tolerance) {
    /** The context of the representation each geometric item is in, by the item's id: where its units are. */
    private val contexts: Map<Int, StepEntity> = file.entities.values.flatMap { entity ->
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
    private val vertices = HashMap<Int, Vertex>()
    private val edges = HashMap<Int, Edge>()
    private val surfaces = HashMap<Int, Surface>()

    /** The surfaces of the faces each edge bounds, by the edge's id: what a B-spline edge is rebuilt from. */
    private val facesOfEdge: Map<Int, List<Int>> = file.ofType("ADVANCED_FACE").flatMap { face ->
        face.attributes("ADVANCED_FACE")[1].items().flatMap { bound -> loopEdges(file[file[bound].attributes()[1]]) }.map { it to face.id }
    }.groupBy({ it.first }, { it.second })

    fun solids(): List<ImportedSolid> {
        val names = HashSet<String>()
        val solids = (file.ofType("MANIFOLD_SOLID_BREP") + file.ofType("BREP_WITH_VOIDS")).sortedBy { it.id }
        if (solids.isEmpty()) {
            val instead = when {
                file.entities.values.any { entity ->
                    entity.records.keys.any { it.startsWith("TESSELLATED_") }
                } -> ", only tessellated shapes, which are not read yet"
                file.ofType("SHELL_BASED_SURFACE_MODEL").isNotEmpty() -> ", only surfaces, which are not read yet"
                else -> ""
            }
            throw StepException("the file holds no solid B-rep$instead")
        }
        val placed = HashSet<String>()
        return solids.flatMap { solid ->
            useUnitsOf(solid)
            val attributes = solid.attributes()
            val name = attributes[0].text().ifBlank { "solid ${solid.id}" }.let { unique(it, names) }
            val outer = shell(file[attributes[1]], name, turned = false)
            val voids = if (solid.has("BREP_WITH_VOIDS")) {
                attributes[2].items().flatMap { void ->
                    val oriented = file[void]
                    val turned = oriented.attributes()[3].flag()
                    shell(file[oriented.attributes()[2]], name, turned = !turned)
                }
            } else {
                emptyList()
            }
            val body = Body(outer + voids)
            val findings = BodyCheck.findings(body, tolerance)
            // Each place an assembly puts it, named by the uses that put it there; a solid of no assembly stands as it is.
            instances.of(solid).map { instance ->
                val at = if (instance.placing == Transform.IDENTITY) body else body.transformed(instance.placing)
                ImportedSolid(unique((instance.path + name).joinToString("/"), placed), at, findings)
            }
        }
    }

    private val instances by lazy { Instances(file) { frame(it) } }

    private fun shell(shell: StepEntity, solid: String, turned: Boolean): List<Face> {
        val names = HashSet<String>()
        return shell.attributes()[1].items().mapIndexed { index, reference -> face(file[reference], solid, index, names, turned) }
    }

    private fun face(face: StepEntity, solid: String, index: Int, names: MutableSet<String>, turned: Boolean): Face {
        val (nameValue, bounds, surfaceValue, sense) = face.attributes("ADVANCED_FACE")
        val shared = surfaces.getOrPut(file[surfaceValue].id) { surface(file[surfaceValue]) }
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
        val name = nameValue.text().ifBlank { "$solid.face$index" }.let { unique(it, names) }
        val forward = sense.flag() != turned
        val loops = withoutSeams(bounded)
        val surface = when (shared) {
            is Torus -> seamed(shared, loops, forward, "$name of $solid")
            is Sphere -> poled(shared, loops, forward)
            else -> shared
        }
        return Face(surface, forward, loops, FaceName(name))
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
        val curveEdge = edgeEntity.attributes("EDGE_CURVE")
        val edge = edges.getOrPut(edgeEntity.id) { edge(edgeEntity) }
        // The kernel's edge runs up its curve; STEP's from its first vertex to its last, along or against the curve.
        val alike = if (edge.isClosed) curveEdge[EDGE_SENSE].flag() else edge.startVertex === vertex(file[curveEdge[EDGE_FIRST]])
        return Coedge(edge, attributes[ORIENTED_ORIENTATION].flag() == alike)
    }

    private fun edge(entity: StepEntity): Edge {
        val attributes = entity.attributes("EDGE_CURVE")
        val (first, last) = vertex(file[attributes[EDGE_FIRST]]) to vertex(file[attributes[EDGE_LAST]])
        val curve = curve(file[attributes[EDGE_GEOMETRY]], entity)
        val (start, end) = if (attributes[EDGE_SENSE].flag()) first to last else last to first
        val period = curve.period
        val upFrom = { a: Vertex, b: Vertex ->
            val from = curve.parameter(a.position)
            from to
                (
                    period?.let { p -> curve.parameter(b.position).let { t -> generateSequence(t) { it + p }.first { it > from } } }
                        ?: curve.parameter(b.position)
                    )
        }
        val middle = middles[entity.id]
        return when {
            period != null && start === end -> curve.parameter(start.position).let { Edge(curve, it, it + period, start, end) }
            // A curve rebuilt from a B-spline runs its own way, which the edge's sense does not speak of: of the two arcs
            // of a closed one between the vertices, the edge is the one through the B-spline's middle.
            period != null && middle != null -> {
                val (one, other) = upFrom(start, end) to upFrom(end, start)
                val off = { (a, b): Pair<Double, Double> -> curve.point((a + b) / 2).distanceTo(middle) }
                if (off(one) <=
                    off(other)
                ) {
                    Edge(curve, one.first, one.second, start, end)
                } else {
                    Edge(curve, other.first, other.second, end, start)
                }
            }
            else -> upFrom(start, end).let { (from, to) ->
                if (to >=
                    from
                ) {
                    Edge(curve, from, to, start, end)
                } else {
                    Edge(curve, to, from, end, start)
                }
            }
        }
    }

    /** The middle of each B-spline edge, by the edge's id: which arc of a closed curve rebuilt from it the edge is. */
    private val middles = HashMap<Int, Vec3>()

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
        entity.has("SURFACE_CURVE") || entity.has("SEAM_CURVE") -> curve(file[entity.attributes(entity.records.keys.first())[1]], edge)
        entity.has("B_SPLINE_CURVE") || entity.has("B_SPLINE_CURVE_WITH_KNOTS") -> between(entity, edge)
        else -> throw StepException("#${entity.id}: an edge on a ${described(entity)} is not read yet")
    }

    /** The curve where the surfaces of the two faces a B-spline edge bounds meet, the branch nearest the B-spline. */
    private fun between(spline: StepEntity, edge: StepEntity): Curve {
        val faces = facesOfEdge[edge.id].orEmpty().distinct()
        if (faces.size != 2) throw StepException("#${edge.id}: a B-spline edge bounds ${faces.size} face(s), not two")
        val (a, b) = faces.map { file.entities.getValue(it) }.map { face ->
            val surface = face.attributes("ADVANCED_FACE")[2]
            surfaces.getOrPut(file[surface].id) { surface(file[surface]) }
        }
        val samples = BSpline.of(spline, file, scale).samples(SPLINE_SAMPLES)
        middles[edge.id] = samples[samples.size / 2]
        val box = Aabb.of(samples)
        val margin = Vec3(1.0, 1.0, 1.0) * (box.size.length * REGION_MARGIN + 1.0)
        val meeting = intersect(a, b, tolerance, Aabb(box.min - margin, box.max + margin))
        val candidates = (meeting as? SurfaceIntersection.Curves)?.curves.orEmpty()
        val stray = { curve: Curve -> samples.maxOf { curve.point(curve.parameter(it)).distanceTo(it) } }
        val nearest = candidates.minByOrNull(stray)
        val off = nearest?.let(stray) ?: Double.POSITIVE_INFINITY
        return nearest?.takeIf { off <= maxOf(SPLINE_FOLLOWS * (1.0 + box.size.length), accuracy) } ?: throw StepException(
            if (nearest == null) {
                Message.of("#${spline.id}: a B-spline edge where its faces' surfaces do not meet in a curve")
            } else {
                Message.say("#${spline.id}: a B-spline edge strays {} from where its faces' surfaces meet", Message.Size.Length(off))
            },
        )
    }

    private fun surface(entity: StepEntity): Surface {
        if (entity.records.size > 1) throw StepException("#${entity.id}: a face on a ${described(entity)} is not read yet")
        val attributes = entity.attributes()
        val frame = { frame(file[attributes[1]]) }
        return when (entity.type) {
            "PLANE" -> Plane(frame())
            "CYLINDRICAL_SURFACE" -> Cylinder(frame(), length(attributes[SIZE]))
            "SPHERICAL_SURFACE" -> Sphere(frame(), length(attributes[SIZE]))
            "TOROIDAL_SURFACE" -> Torus(frame(), length(attributes[SIZE]), length(attributes[SECOND_SIZE]))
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

    private fun point(entity: StepEntity): Vec3 =
        entity.attributes("CARTESIAN_POINT")[1].items().map { it.number() * scale }.let { Vec3(it[0], it[1], it.getOrElse(2) { 0.0 }) }

    private fun direction(entity: StepEntity): Vec3 =
        entity.attributes("DIRECTION")[1].items().map { it.number() }.let { Vec3(it[0], it[1], it.getOrElse(2) { 0.0 }).normalized() }

    private fun length(value: StepValue): Double = value.number() * scale

    /**
     * Takes the units of the context [solid] is represented in: its length and plane angle units, and its uncertainty.
     * A file with one context and the solid in no representation uses that context.
     */
    private fun useUnitsOf(solid: StepEntity) {
        val context = contexts[solid.id] ?: file.ofType("GLOBAL_UNIT_ASSIGNED_CONTEXT").singleOrNull()
            ?: throw StepException("#${solid.id}: no representation context gives this solid's units")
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
            val (amount, base) = measure.attributes(measure.records.keys.first { it.endsWith("MEASURE_WITH_UNIT") })
            amount.number() * unitScale(file[base])
        }
        else -> throw StepException("#${unit.id}: a unit of length dittoCAD does not know")
    }

    /** Radians per [unit] of plane angle. */
    private fun angleScale(unit: StepEntity): Double = when {
        unit.has("SI_UNIT") -> 1.0
        unit.has("CONVERSION_BASED_UNIT") -> {
            val measure = file[unit.attributes("CONVERSION_BASED_UNIT")[1]]
            val (amount, base) = measure.attributes(measure.records.keys.first { it.endsWith("MEASURE_WITH_UNIT") })
            amount.number() * angleScale(file[base])
        }
        else -> throw StepException("#${unit.id}: a unit of angle dittoCAD does not know")
    }

    /** The edge ids an edge loop runs through. */
    private fun loopEdges(loop: StepEntity): List<Int> = if (loop.has("EDGE_LOOP")) {
        loop.attributes("EDGE_LOOP")[1].items().map {
            file[file[it].attributes("ORIENTED_EDGE")[ORIENTED_ELEMENT]].id
        }
    } else {
        emptyList()
    }

    private fun unique(name: String, taken: MutableSet<String>): String =
        generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name#$it" }.first { taken.add(it) }
}

/** What an instance is, its generic supertypes left out: `rational_b_spline_surface b_spline_surface_with_knots`, not seven names. */
private fun described(entity: StepEntity): String =
    entity.records.keys.filterNot { it in GENERIC_TYPES }.sortedDescending().joinToString(" ").lowercase()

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

/** A representation's name, items and context. */
private const val REPRESENTATION_ATTRIBUTES = 3
private val PREFIXES = mapOf("MILLI" to 1e-3, "CENTI" to 1e-2, "DECI" to 1e-1, "KILO" to 1e3, "MICRO" to 1e-6, "NANO" to 1e-9)
private const val SPLINE_SAMPLES = 16
private const val REGION_MARGIN = 0.25

/** How far a B-spline edge may stray from the curve it is read as, relative to its size: what a writer's fit allows. */
private const val SPLINE_FOLLOWS = 1e-5
