package dittocad.exchange.step

import dittocad.exchange.step.StepWriter.Companion.list
import dittocad.exchange.step.StepWriter.Companion.real
import dittocad.exchange.step.StepWriter.Companion.text
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.sideAlongU
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.isWhole
import kotlin.math.PI
import kotlin.math.atan

/**
 * A solid to exchange: a body under the name it is known by, in its [colour] and its faces in theirs, where it has them,
 * and the [accuracy] it was read to where it came from a file: written again, it is stated as no finer. The body is
 * [made] when the solid is written, once, and let go once it is: a solid laid out for the file alone is never held
 * beside the next.
 */
class StepSolid(
    val name: String,
    private val made: () -> Body,
    val colour: Colour? = null,
    val faceColours: Map<FaceName, Colour> = emptyMap(),
    val accuracy: Double = 0.0,
) {
    /** A solid of [body], as it is. */
    constructor(
        name: String,
        body: Body,
        colour: Colour? = null,
        faceColours: Map<FaceName, Colour> = emptyMap(),
        accuracy: Double = 0.0,
    ) : this(name, { body }, colour, faceColours, accuracy)

    /** The body, made for writing it. */
    fun body(): Body = made()
}

/**
 * A part to exchange in an assembly: its [solids] under its [name], in its own placement, used once at each of
 * [placements]; once, where it stands, by default.
 */
class StepPart(
    val name: String,
    val solids: List<StepSolid>,
    val placements: List<Frame> = listOf(Frame.WORLD),
    val material: StepMaterial? = null,
)

/**
 * A product to exchange in an assembly tree: a part of [solids] in its own coordinates, or an assembly of [uses], each
 * the use of a product under its own name where the use's placement puts it in this product's coordinates. A product
 * used more than once, as the source of linked instances is, is written once and used each time.
 */
class StepProduct(
    val name: String,
    val solids: List<StepSolid> = emptyList(),
    val uses: List<StepUse> = emptyList(),
    val material: StepMaterial? = null,
)

/** One use of [product] in an assembly, under [name], standing where [placement] puts it. */
class StepUse(val product: StepProduct, val name: String, val placement: Frame = Frame.WORLD)

/**
 * Writes solids as a STEP file of AP242 (ISO 10303-242), the managed model-based 3D engineering protocol: each solid an
 * exact B-rep in millimetres, its faces on planes, cylinders, cones, spheres, tori and B-spline surfaces, its edges on
 * lines, circles, ellipses and B-spline curves, rational ones too, each as the kernel holds it; any other curve or surface
 * as a cubic B-spline within the model's tolerance. Faces keep their names.
 */
object StepExport {
    /**
     * The error a surface STEP has no entity for may be written with, as a B-spline, in millimetres: well within what
     * any CAD system works to, and stated as the file's uncertainty whenever a surface is approximated.
     */
    const val APPROXIMATION = 1e-4

    /** The schema the file declares. */
    const val SCHEMA = "AP242_MANAGED_MODEL_BASED_3D_ENGINEERING_MIM_LF { 1 0 10303 442 1 1 4 }"

    /**
     * The file for [solids] of the part [name], stamped with [timestamp] (ISO 8601): a plain STEP file, or with [document]
     * embedded, the `.stepx` form ([EmbeddedDocument]).
     */
    fun write(
        name: String,
        solids: List<StepSolid>,
        timestamp: String,
        tolerance: Tolerance = Tolerance.DEFAULT,
        document: String? = null,
        material: StepMaterial? = null,
    ): String {
        val writer = StepWriter()
        val writing = Writing(writer, tolerance)
        val items = solids.flatMap { writing.solids(it) } + writing.placement(Frame.WORLD)
        return finished(writer, writing, name, items, timestamp, document, material)
    }

    /** The file [writer] wrote the [items] of the product [name] to. */
    private fun finished(
        writer: StepWriter,
        writing: Writing,
        name: String,
        items: List<String>,
        timestamp: String = "",
        document: String? = null,
        material: StepMaterial? = null,
    ): String {
        // The context says how accurate the geometry is: the model's tolerance, or the stated error of any surface approximated.
        val context = writing.context()
        val representation = writer.add("ADVANCED_BREP_SHAPE_REPRESENTATION", text(name), list(items), context)
        StepStyles.write(writer, writing.styled, context)
        val definition = writing.product(name, representation)
        material?.let { StepMaterials.write(writer, definition, context, it) }
        return finished(writer, name, timestamp, definition, document)
    }

    /**
     * The file that holds [solid] alone and is read back as that one solid, however many lumps it has, as the file it was
     * read from held them: what a document keeps of it. [write] parts it into a solid for each lump, as other systems want.
     */
    fun writeOne(solid: StepSolid): String {
        val writer = StepWriter()
        val writing = Writing(writer, Tolerance.DEFAULT)
        val items = writing.solids(solid, together = true) + writing.placement(Frame.WORLD)
        return finished(writer, writing, solid.name, items)
    }

    /**
     * The file for the assembly [name] of [parts], each a product of its own with its solids, used once by the assembly
     * where it stands: as other systems open a document of several parts, an assembly of them.
     */
    fun writeAssembly(
        name: String,
        parts: List<StepPart>,
        timestamp: String,
        tolerance: Tolerance = Tolerance.DEFAULT,
        document: String? = null,
    ): String {
        val uses = parts.flatMap { part ->
            val product = StepProduct(part.name, part.solids, material = part.material)
            part.placements.mapIndexed { index, at -> StepUse(product, if (index == 0) part.name else "${part.name} ${index + 1}", at) }
        }
        return writeTree(StepProduct(name, uses = uses), timestamp, tolerance, document)
    }

    /**
     * The file for the assembly [root]: each product in the tree under it written once, a part with its solids, an
     * assembly with its uses, nested as the tree nests them, so another system opens the same assemblies, and a product
     * used again as one product used twice.
     */
    fun writeTree(root: StepProduct, timestamp: String, tolerance: Tolerance = Tolerance.DEFAULT, document: String? = null): String {
        val writer = StepWriter()
        val writing = Writing(writer, tolerance)
        val products = ArrayList<StepProduct>()
        val seen = LinkedHashSet<StepProduct>()
        fun gather(product: StepProduct) {
            if (!seen.add(product)) return
            products += product
            product.uses.forEach { gather(it.product) }
        }
        gather(root)
        // Each product's solids first, so the context can state the accuracy they are written to.
        val items = products.associateWith { product ->
            val origin = writing.placement(Frame.WORLD)
            product.solids.flatMap { writing.solids(it) } + origin to origin
        }
        val context = writing.context()
        StepStyles.write(writer, writing.styled, context)
        val definitions = products.associateWith { product ->
            val (held, origin) = items.getValue(product)
            val type = if (product.solids.isEmpty()) "SHAPE_REPRESENTATION" else "ADVANCED_BREP_SHAPE_REPRESENTATION"
            val shape = writer.add(type, text(product.name), list(held), context)
            val category = if (product.uses.isEmpty()) "part" else "assembly"
            val definition = writing.product(product.name, shape, category)
            product.material?.let { StepMaterials.write(writer, definition, context, it) }
            Triple(definition, shape, origin)
        }
        products.forEach { product ->
            val (definition, shape, origin) = definitions.getValue(product)
            product.uses.forEach { use ->
                val (usedDefinition, usedShape, usedOrigin) = definitions.getValue(use.product)
                val onto = if (use.placement == Frame.WORLD) origin else writing.placement(use.placement)
                writing.use(definition to shape, usedDefinition to usedShape, use.name, usedOrigin, onto)
            }
        }
        return finished(writer, root.name, timestamp, definitions.getValue(root).first, document)
    }

    /** The file [writer] holds, with [document] embedded on the product [definition] when there is one. */
    private fun finished(writer: StepWriter, name: String, timestamp: String, definition: String, document: String?): String {
        val plain = writer.file(name, SCHEMA, timestamp)
        if (document == null) return plain
        EmbeddedDocument.write(writer, definition, EmbeddedDocument.geometryHash(StepFile.parse(plain)), document)
        return writer.file(name, SCHEMA, timestamp)
    }
}

private class Writing(private val w: StepWriter, private val tolerance: Tolerance) {
    private val vertices = LinkedHashMap<Vertex, String>()
    private val edges = LinkedHashMap<Edge, String>()

    /** Each edge's curve in space. */
    private val curves = LinkedHashMap<Edge, String>()

    /** The curves on their faces' surfaces of the edges that come to a point one closes to. */
    private val curvesOn = LinkedHashMap<Edge, List<String>>()

    /** The solids and faces written with a colour, each by its instance. */
    val styled = ArrayList<Pair<String, Colour>>()

    /** Whether any surface was written as an approximation. */
    private var approximated = false

    /** How far the edges written stray from their faces, and the vertices from their edges: a file's own, carried on. */
    private var fit = 0.0

    /** The accuracy the solids written were read to, a file's own: written again, a solid holds to no more than it did. */
    private var held = 0.0

    fun point(p: Vec3) = w.add("CARTESIAN_POINT", "''", list(listOf(real(p.x), real(p.y), real(p.z))))

    fun direction(v: Vec3) = w.add("DIRECTION", "''", list(listOf(real(v.x), real(v.y), real(v.z))))

    fun placement(frame: Frame) = w.add("AXIS2_PLACEMENT_3D", "''", point(frame.origin), direction(frame.z), direction(frame.x))

    /**
     * The units, millimetres and radians, and the tolerance edges and vertices are written to: the model's, or the error
     * of any surface approximated, or as loosely as a solid read from a file holds its edges, whose writer's stated
     * accuracy a reader would otherwise take its edges to break.
     */
    fun context(): String {
        val length = w.complex("LENGTH_UNIT()", "NAMED_UNIT(*)", "SI_UNIT(.MILLI.,.METRE.)")
        val angle = w.complex("NAMED_UNIT(*)", "PLANE_ANGLE_UNIT()", "SI_UNIT($,.RADIAN.)")
        val solidAngle = w.complex("NAMED_UNIT(*)", "SI_UNIT($,.STERADIAN.)", "SOLID_ANGLE_UNIT()")
        val uncertainty = w.add(
            "UNCERTAINTY_MEASURE_WITH_UNIT",
            "LENGTH_MEASURE(${real(
                maxOf(if (approximated) maxOf(tolerance.linear, StepExport.APPROXIMATION) else tolerance.linear, fit, held),
            )})",
            length,
            "'distance_accuracy_value'",
            "'confusion accuracy'",
        )
        return w.complex(
            "GEOMETRIC_REPRESENTATION_CONTEXT(3)",
            "GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT(($uncertainty))",
            "GLOBAL_UNIT_ASSIGNED_CONTEXT(($length,$angle,$solidAngle))",
            "REPRESENTATION_CONTEXT('Context #1','3D Context with UNIT and UNCERTAINTY')",
        )
    }

    /** The application every product of the file belongs to: the protocol, and the contexts its products are made in. */
    private val application by lazy {
        val application = w.add("APPLICATION_CONTEXT", "'managed model based 3d engineering'")
        w.add(
            "APPLICATION_PROTOCOL_DEFINITION",
            "'international standard'",
            "'ap242_managed_model_based_3d_engineering'",
            "2014",
            application,
        )
        Triple(
            application,
            w.add("PRODUCT_CONTEXT", "''", application, "'mechanical'"),
            w.add("PRODUCT_DEFINITION_CONTEXT", "'part definition'", application, "'design'"),
        )
    }

    /**
     * The product [representation] is the shape of, as every AP242 reader looks for it, of [category] (a part, or an
     * assembly); its definition, which properties attach to and assemblies use.
     */
    fun product(name: String, representation: String, category: String = "part"): String {
        val (_, productContext, definitionContext) = application
        val product = w.add("PRODUCT", text(name), text(name), "''", list(listOf(productContext)))
        w.add("PRODUCT_RELATED_PRODUCT_CATEGORY", text(category), "$", list(listOf(product)))
        val formation = w.add("PRODUCT_DEFINITION_FORMATION", "''", "''", product)
        val definition = w.add("PRODUCT_DEFINITION", "'design'", "''", formation, definitionContext)
        val shape = w.add("PRODUCT_DEFINITION_SHAPE", "''", "''", definition)
        w.add("SHAPE_DEFINITION_REPRESENTATION", shape, representation)
        return definition
    }

    /**
     * [part] used once in [assembly]: a usage of the part's definition by the assembly's, and the shape of that usage
     * relating the part's representation to the assembly's by a transformation taking the part's placement [from] onto
     * the assembly's [onto].
     */
    fun use(assembly: Pair<String, String>, part: Pair<String, String>, name: String, from: String, onto: String) {
        val (assemblyDefinition, assemblyShape) = assembly
        val (partDefinition, partShape) = part
        val usage = w.add("NEXT_ASSEMBLY_USAGE_OCCURRENCE", text(name), text(name), "''", assemblyDefinition, partDefinition, "$")
        val usageShape = w.add("PRODUCT_DEFINITION_SHAPE", "''", "''", usage)
        val placing = w.add("ITEM_DEFINED_TRANSFORMATION", "''", "''", from, onto)
        val relation = w.complex(
            "REPRESENTATION_RELATIONSHIP('','',$partShape,$assemblyShape)",
            "REPRESENTATION_RELATIONSHIP_WITH_TRANSFORMATION($placing)",
            "SHAPE_REPRESENTATION_RELATIONSHIP()",
        )
        w.add("CONTEXT_DEPENDENT_SHAPE_REPRESENTATION", relation, usageShape)
    }

    /**
     * The solid's shells, each outer shell a solid with the voids inside it. A void's faces face into it, away from the
     * material; STEP writes a void as the closed shell around it, turned round. [together], its outer shells are one.
     */
    fun solids(solid: StepSolid, together: Boolean = false): List<String> {
        val body = solid.body()
        fit = maxOf(fit, body.fit)
        held = maxOf(held, solid.accuracy)
        val parted = SolidShells.of(body, solid.name, tolerance)
        return (if (together) listOf(SolidShells.together(body, parted)) else parted).map { shells ->
            val closed = w.add("CLOSED_SHELL", "''", list(shells.outer.map { face(it, solid, turned = false) }))
            val brep = if (shells.voids.isEmpty()) {
                w.add("MANIFOLD_SOLID_BREP", text(solid.name), closed)
            } else {
                val holes = shells.voids.map { void ->
                    val around = w.add("CLOSED_SHELL", "''", list(void.map { face(it, solid, turned = true) }))
                    w.add("ORIENTED_CLOSED_SHELL", "''", "*", around, ".F.")
                }
                w.add("BREP_WITH_VOIDS", text(solid.name), closed, list(holes))
            }
            solid.colour?.let { styled += brep to it }
            brep
        }.also {
            curvesOn.forEach { (edge, on) -> onSurfaces(edge, on) }
            // No other solid shares its edges or corners: they go with it, so the body can.
            vertices.clear()
            edges.clear()
            curves.clear()
            curvesOn.clear()
        }
    }

    /**
     * The name of [face] as the file has it: a piece cut from a piece is called by the face it came from and its number
     * among such, for its own name grows with every cut and some readers read no file with a text of 16,384 characters.
     */
    private fun called(face: Face): String = face.name.value.let { name ->
        val of = name.substringBefore(PIECE)
        if (PIECE in name.removePrefix(of + PIECE)) "$of$PIECE${++shortened}]" else name
    }

    private var shortened = 0

    private fun face(face: Face, solid: StepSolid, turned: Boolean): String {
        val loops = face.loops.map { if (turned) it.reversed() else it }
        val bounds = if (face.isWhole) wholeBounds(face.surface) else seamed(face.surface, loops) ?: loops.map(::bound)
        val (surface, against) = surface(face.surface, face, solid.name)
        val sense = (face.forward != turned) != against
        return w.add("ADVANCED_FACE", text(called(face)), list(bounds), surface, flag(sense))
            .also { written -> solid.faceColours[face.name]?.let { styled += written to it } }
    }

    private fun bound(loop: Loop): String = bound(loop.coedges.map { use(edge(it.edge), it.forward) })

    /**
     * Whether [loop] on the periodic [surface] reaches the line of it at angle [u]: sampled along its edges, whether any
     * sample lies on that angle or two in a row lie either side of it (not either side of the opposite angle).
     */
    private fun crosses(surface: Surface, loop: Loop, u: Double): Boolean {
        val period = surface.periodU ?: return true
        val off = loop.coedges.flatMap { coedge ->
            val edge = coedge.edge
            (0..SEAM_SAMPLES).map { k ->
                val v = surface.parameters(edge.curve.point(edge.start + (edge.end - edge.start) * k / SEAM_SAMPLES)).x - u
                v - period * kotlin.math.round(v / period)
            }
        }
        return off.any { kotlin.math.abs(it) <= tolerance.angular } ||
            off.zipWithNext().any { (p, q) -> (p < 0) != (q < 0) && kotlin.math.abs(p - q) < period / 2 }
    }

    /** Whether [a] and [b] lie on one line of [surface]: [b] is where the line through [a], at its angle, reaches [b]'s height. */
    private fun onOneLine(surface: Surface, a: Vec3, b: Vec3): Boolean =
        a != b && surface.point(Vec2(surface.parameters(a).x, surface.parameters(b).y)).distanceTo(b) <= tolerance.linear

    private fun Edge.isRim() = isClosed && curve is Circle

    private fun bound(uses: List<String>): String = w.add("FACE_BOUND", "''", w.add("EDGE_LOOP", "''", list(uses)), ".T.")

    private fun use(edge: String, forward: Boolean) = w.add("ORIENTED_EDGE", "''", "*", "*", edge, flag(forward))

    /**
     * The bounds of a face round the whole of a cylinder or cone, between its two rims, with the seam the kernel's faces
     * never hold: a line up the surface from one rim's vertex to the other's, used once each way in one loop with both
     * rims, as readers that build pcurves expect a periodic face. Null for any
     * other face, or where the rims' vertices do not lie on one line of the surface; it is then written as it is.
     */
    private fun seamed(surface: Surface, loops: List<Loop>): List<String>? {
        val (rims, others) = loops.partition { it.coedges.singleOrNull()?.edge?.isRim() == true }
        val ends = rims.map { it.coedges.single().edge.startVertex.position }
        val fits = (surface is Cylinder || surface is Cone) && rims.size == 2 && onOneLine(surface, ends[0], ends[1]) &&
            others.none { crosses(surface, it, surface.parameters(ends[0]).x) }
        if (!fits) return null
        val (a, b) = ends
        val seam = w.add(
            "EDGE_CURVE",
            "''",
            vertex(rims[0].coedges.single().edge.startVertex),
            vertex(rims[1].coedges.single().edge.startVertex),
            w.add("LINE", "''", point(a), w.add("VECTOR", "''", direction((b - a).normalized()), real(1.0))),
            ".T.",
        )
        val (first, second) = rims.map { it.coedges.single().let { c -> use(edge(c.edge), c.forward) } }
        // Begun at the second rim, so a reader cutting the loop at its seams finds the rims in the face's own order.
        return listOf(bound(listOf(second, use(seam, false), first, use(seam, true)))) + others.map(::bound)
    }

    /**
     * The bounds of a whole face ([isWhole]), which has none of its own: its surface's seams, each used once each way in
     * one loop, as readers that build pcurves expect a ball or a ring. A sphere's seam runs
     * from pole to pole where its u starts; a torus's two, round its tube and round its axis, meet where both its u and
     * its v start; a B-spline surface's two, along u and along v, where both start.
     */
    private fun wholeBounds(surface: Surface): List<String> {
        val seams = when (surface) {
            is Sphere -> {
                val frame = surface.frame
                val (south, north) = listOf(-1.0, 1.0).map { Vertex(frame.origin + frame.z * (it * surface.radius)) }
                listOf(Edge(Circle(Frame(frame.origin, frame.x, frame.z), surface.radius), -PI / 2, PI / 2, south, north))
            }
            is Torus -> {
                val frame = surface.frame
                val at = Vertex(surface.point(Vec2(0.0, 0.0)))
                listOf(
                    Edge(Circle(Frame(frame.origin + frame.x * surface.major, frame.x, frame.z), surface.minor), 0.0, 2 * PI, at, at),
                    Edge(Circle(frame, surface.major + surface.minor), 0.0, 2 * PI, at, at),
                )
            }
            is BSplineSurface -> {
                val (alongU, alongV) = surface.sideAlongU(atStart = true) to surface.transposed().sideAlongU(atStart = true)
                val at = Vertex(alongU.point(alongU.from))
                listOf(Edge(alongU, alongU.from, alongU.to, at, at), Edge(alongV, alongV.from, alongV.to, at, at))
            }
            else -> error("a whole face on a surface that does not close every way round")
        }
        return listOf(bound(seams.map { use(edge(it), true) } + seams.map { use(edge(it), false) }))
    }

    private fun edge(edge: Edge): String = edges.getOrPut(edge) {
        // An edge running against its curve's parameter runs from its first vertex to its last the curve's other way.
        val (from, to) = vertex(edge.startVertex) to vertex(edge.endVertex)
        w.add("EDGE_CURVE", "''", from, to, curve(edge).also { curves[edge] = it }, flag(edge.start <= edge.end))
    }

    /**
     * [edge], written already, on its curve in space and its curves [on] the surfaces that close to a point it comes to: a
     * reader that works those out from the point alone takes any place across the surface there, and the face's edges cross.
     */
    private fun onSurfaces(edge: Edge, on: List<String>) {
        val curve = w.add("SURFACE_CURVE", "''", curves.getValue(edge), list(on), ".CURVE_3D.")
        val (from, to) = vertex(edge.startVertex) to vertex(edge.endVertex)
        w.replace(edges.getValue(edge), "EDGE_CURVE", "''", from, to, curve, flag(edge.start <= edge.end))
    }

    /** The parameters of a surface, as the space its curves are written in. */
    private val parameterSpace by lazy {
        w.complex("GEOMETRIC_REPRESENTATION_CONTEXT(2)", "PARAMETRIC_REPRESENTATION_CONTEXT()", "REPRESENTATION_CONTEXT('','')")
    }

    private fun onSurface(surface: String, way: List<OnSquare>): String {
        val points = way.map { w.add("CARTESIAN_POINT", "''", list(listOf(real(it.place.x), real(it.place.y)))) }
        val times = way.indices.map { if (it == 0 || it == way.lastIndex) "2" else "1" }
        val knots = way.map { real(it.at) }
        val form = ".UNSPECIFIED."
        val curve = w.add("B_SPLINE_CURVE_WITH_KNOTS", "''", "1", list(points), form, ".F.", ".F.", list(times), list(knots), form)
        return w.add("PCURVE", "''", surface, w.add("DEFINITIONAL_REPRESENTATION", "''", list(listOf(curve)), parameterSpace))
    }

    private fun vertex(vertex: Vertex): String = vertices.getOrPut(vertex) { w.add("VERTEX_POINT", "''", point(vertex.position)) }

    private fun curve(edge: Edge): String = when (val curve = edge.curve) {
        is Line -> w.add("LINE", "''", point(curve.origin), w.add("VECTOR", "''", direction(curve.direction), real(1.0)))
        is Circle -> w.add("CIRCLE", "''", placement(curve.frame), real(curve.radius))
        is Ellipse -> w.add("ELLIPSE", "''", placement(curve.frame), real(curve.major), real(curve.minor))
        is BSplineCurve -> exact(curve)
        else -> bSpline(fitted(edge))
    }

    /**
     * The curve of [edge], one STEP has no entity for, no further off than [StepExport.APPROXIMATION] however loosely the
     * solid's file held its edges: this one the kernel worked out itself. As loosely as the file only where it can be no nearer.
     */
    private fun fitted(edge: Edge): CubicFit {
        val within = maxOf(tolerance.linear, fit, held)
        val near = minOf(within, StepExport.APPROXIMATION)
        return cubicFitOrNull(edge.curve, edge.start, edge.end, near / 2) ?: cubicFit(edge.curve, edge.start, edge.end, within / 2)
    }

    private fun bSpline(fit: CubicFit): String = w.add(
        "B_SPLINE_CURVE_WITH_KNOTS",
        "''",
        "3",
        list(fit.points.map(::point)),
        ".UNSPECIFIED.",
        ".F.",
        ".F.",
        list(fit.multiplicities.map(Int::toString)),
        list(fit.knots.map(::real)),
        ".UNSPECIFIED.",
    )

    /**
     * The surface [face] lies on, and whether its natural normal runs against the kernel's: planes, cylinders, spheres,
     * tori, cones, B-spline surfaces and their offsets as themselves, any other surface as a cubic B-spline within the
     * tolerance over the face.
     */
    private fun surface(surface: Surface, face: Face, solid: String): Pair<String, Boolean> = when (surface) {
        is Plane -> w.add("PLANE", "''", placement(surface.frame)) to false
        is Cylinder -> w.add("CYLINDRICAL_SURFACE", "''", placement(surface.frame), real(surface.radius)) to false
        is Sphere -> w.add("SPHERICAL_SURFACE", "''", placement(surface.frame), real(surface.radius)) to false
        is Torus -> torus(surface) to false
        is Cone -> cone(surface) to false
        // The kernel's normal is u across v, as STEP's is.
        is BSplineSurface -> exact(surface) to false
        is OffsetSurface -> w.add("OFFSET_SURFACE", "''", exact(surface.base), real(surface.distance), ".F.") to false
        else -> {
            approximated = true
            val precision = StepExport.APPROXIMATION / 2
            val pipe = fitPipe(face, precision)
            if (pipe != null) {
                exact(pipe) to false
            } else {
                val fitted = fitFace(face, precision, "${face.name} of $solid")
                val written = bSpline(fitted.surface)
                fitted.toPoints.forEach { (edge, way) -> curvesOn[edge] = curvesOn[edge].orEmpty() + onSurface(written, way) }
                written to fitted.turned
            }
        }
    }

    private fun bSpline(surface: SplineSurface): String {
        val (sKnots, sTimes) = distinct(surface.sKnots)
        val (tKnots, tTimes) = distinct(surface.tKnots)
        return w.add(
            "B_SPLINE_SURFACE_WITH_KNOTS",
            "''",
            "3",
            "3",
            list(surface.net.map { row -> list(row.map(::point)) }),
            ".UNSPECIFIED.",
            flag(surface.closed),
            ".F.",
            ".F.",
            list(sTimes.map(Int::toString)),
            list(tTimes.map(Int::toString)),
            list(sKnots.map(::real)),
            list(tKnots.map(::real)),
            ".UNSPECIFIED.",
        )
    }

    /**
     * [curve] exactly, its own degree, points and knots: as B_SPLINE_CURVE_WITH_KNOTS, or where it has weights as the
     * complex instance of a rational one.
     */
    private fun exact(curve: BSplineCurve): String {
        val (knots, times) = distinct(curve.knots.toDoubleArray())
        val points = list(curve.points.map(::point))
        val closed = flag(curve.points.size > 1 && curve.points.first() == curve.points.last())
        val withKnots = listOf(list(times.map(Int::toString)), list(knots.map(::real)), ".UNSPECIFIED.")
        val weights = curve.weights ?: return w.add(
            "B_SPLINE_CURVE_WITH_KNOTS",
            (listOf("''", curve.degree.toString(), points, ".UNSPECIFIED.", closed, ".F.") + withKnots).joinToString(","),
        )
        return w.complex(
            "BOUNDED_CURVE()",
            "B_SPLINE_CURVE(${curve.degree},$points,.UNSPECIFIED.,$closed,.F.)",
            "B_SPLINE_CURVE_WITH_KNOTS(${withKnots.joinToString(",")})",
            "CURVE()",
            "GEOMETRIC_REPRESENTATION_ITEM()",
            "RATIONAL_B_SPLINE_CURVE(${list(weights.map(::real))})",
            "REPRESENTATION_ITEM('')",
        )
    }

    /** [surface] exactly, as [exact] writes a curve: its degrees, net, knots and, where it is rational, weights. */
    private fun exact(surface: BSplineSurface): String {
        val (uKnots, uTimes) = distinct(surface.knotsU.toDoubleArray())
        val (vKnots, vTimes) = distinct(surface.knotsV.toDoubleArray())
        val net = list(surface.net.map { row -> list(row.map(::point)) })
        val closedU = flag(surface.periodU != null)
        val closedV = flag(surface.net.all { it.size > 1 && it.first() == it.last() })
        val withKnots = listOf(
            list(uTimes.map(Int::toString)),
            list(vTimes.map(Int::toString)),
            list(uKnots.map(::real)),
            list(vKnots.map(::real)),
            ".UNSPECIFIED.",
        )
        val head = listOf(surface.degreeU.toString(), surface.degreeV.toString(), net, ".UNSPECIFIED.", closedU, closedV, ".F.")
        val weights = surface.weights ?: return w.add("B_SPLINE_SURFACE_WITH_KNOTS", (listOf("''") + head + withKnots).joinToString(","))
        return w.complex(
            "BOUNDED_SURFACE()",
            "B_SPLINE_SURFACE(${head.joinToString(",")})",
            "B_SPLINE_SURFACE_WITH_KNOTS(${withKnots.joinToString(",")})",
            "GEOMETRIC_REPRESENTATION_ITEM()",
            "RATIONAL_B_SPLINE_SURFACE(${list(weights.map { row -> list(row.map(::real)) })})",
            "REPRESENTATION_ITEM('')",
            "SURFACE()",
        )
    }

    /** A full knot vector as its distinct knots and how many times each comes. */
    private fun distinct(knots: DoubleArray): Pair<List<Double>, List<Int>> {
        val values = ArrayList<Double>()
        val times = ArrayList<Int>()
        for (knot in knots) {
            if (values.isNotEmpty() && values.last() == knot) {
                times[times.lastIndex] = times.last() + 1
            } else {
                values += knot
                times += 1
            }
        }
        return values to times
    }

    /**
     * A torus, or where its tube crosses its axis, STEP's degenerate torus: its outer part where faces lie, or its inner
     * part where the tube's centre lies across the axis from them, the kernel's torus of a negative major radius.
     */
    private fun torus(torus: Torus): String = when {
        torus.major > torus.minor -> w.add("TOROIDAL_SURFACE", "''", placement(torus.frame), real(torus.major), real(torus.minor))
        torus.major < 0.0 ->
            w.add("DEGENERATE_TOROIDAL_SURFACE", "''", placement(torus.frame), real(-torus.major), real(torus.minor), ".F.")
        else -> w.add("DEGENERATE_TOROIDAL_SURFACE", "''", placement(torus.frame), real(torus.major), real(torus.minor), ".T.")
    }

    /** STEP's cone widens along its axis by a positive semi-angle: a narrowing cone is written with its axis turned round. */
    private fun cone(cone: Cone): String {
        if (cone.slope == 0.0) return w.add("CYLINDRICAL_SURFACE", "''", placement(cone.frame), real(cone.radius))
        val frame = if (cone.slope > 0.0) cone.frame else Frame(cone.frame.origin, cone.frame.x, -cone.frame.y)
        return w.add("CONICAL_SURFACE", "''", placement(frame), real(cone.radius), real(atan(kotlin.math.abs(cone.slope))))
    }

    private fun flag(value: Boolean) = if (value) ".T." else ".F."

    private companion object {
        /** Samples along each edge of a loop, to tell whether it reaches where a seam would run. */
        const val SEAM_SAMPLES = 32

        /** What a Boolean writes between a face's name and what cut the piece from it. */
        const val PIECE = "~["
    }
}
