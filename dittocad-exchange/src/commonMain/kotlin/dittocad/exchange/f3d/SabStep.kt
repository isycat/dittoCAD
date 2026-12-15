package dittocad.exchange.f3d

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepWriter
import dittocad.exchange.step.StepWriter.Companion.list
import dittocad.exchange.step.StepWriter.Companion.real
import dittocad.exchange.step.StepWriter.Companion.text
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.atan

/** One solid body of a SAB file, as a STEP file of its own that the STEP reader opens: its [name] and its [step]. */
class SabSolid(val name: String, val step: String)

/**
 * The solid bodies of a SAB file as STEP files, and what was left out: [sheets] (open or double-sided bodies, which are
 * surfaces, not volumes), and [losses], each said plainly.
 */
class SabSolids(val solids: List<SabSolid>, val sheets: Int, val losses: List<String>)

/**
 * ShapeManager's B-rep written as STEP AP242, entity for entity: lumps as solids, shells, faces, loops, coedges, edges
 * and vertices as STEP's; planes, cones, spheres and tori as their STEP surfaces; lines and ellipses as theirs; B-spline
 * curves and surfaces as B-splines, exact where ShapeManager holds them exactly, and where it holds a procedural surface
 * (a blend, an offset) or an intersection curve, the B-spline it stores with it, which is within its fit tolerance.
 * Lengths are in [unit] millimetres to ShapeManager's one: Fusion models in centimetres.
 */
object SabStep {
    /** Fusion's modelling unit, in millimetres. */
    const val CENTIMETRE = 10.0

    /** The solids of [file], each named [name] and its number where there are several. */
    fun solids(file: SabFile, name: String, unit: Double = CENTIMETRE): SabSolids {
        val bodies = file.records.filter { it.isA("body") && it.pointer(LUMP) >= 0 }
        val losses = ArrayList<String>()
        var sheets = 0
        val solids = bodies.mapIndexedNotNull { n, body ->
            val label = if (bodies.size == 1) name else "$name ${n + 1}"
            val writing = BodyWriting(file, unit, Placement.of(file[body.pointer(TRANSFORM)]))
            try {
                writing.body(body, label).also { if (it == null) sheets++ }
            } catch (unreadable: SabException) {
                losses += "$label: ${unreadable.message}"
                null
            }?.let { SabSolid(label, it) }
        }
        return SabSolids(solids, sheets, losses)
    }

    private const val LUMP = 2
    private const val TRANSFORM = 4
}

/** A body that cannot be written as a solid, saying why. */
class SabException(message: String) : Exception(message)

/** ShapeManager's transform of a body: rows of a rotation, a move and a scale; points as rows times the rotation. */
private class Placement(val rows: List<Vec3>, val move: Vec3, val scale: Double) {
    fun point(p: Vec3): Vec3 = direction(p) * scale + move

    fun direction(v: Vec3): Vec3 = rows[0] * v.x + rows[1] * v.y + rows[2] * v.z

    companion object {
        private val IDENTITY = Placement(listOf(Vec3.X, Vec3.Y, Vec3.Z), Vec3.ZERO, 1.0)
        private const val ROWS = 3

        fun of(record: SabRecord?): Placement {
            if (record == null || !record.isA("transform")) return IDENTITY
            val vectors = record.values.filterIsInstance<SabValue.Vector>().map { it.value }
            val scale = record.values.filterIsInstance<SabValue.Real>().firstOrNull()?.value ?: 1.0
            if (vectors.size <= ROWS) return IDENTITY
            return Placement(vectors.take(ROWS), vectors[ROWS], scale)
        }
    }
}

/** The values of a record or a subtype after the ones every record starts with, read in order. */
private class Cursor(private val values: List<SabValue>, private var at: Int = 0) {
    /** Where the next value is. */
    val position: Int get() = at

    fun position(): Vec3 = (next() as? SabValue.Position)?.value ?: miss("a position")

    fun vector(): Vec3 = (next() as? SabValue.Vector)?.value ?: miss("a vector")

    fun real(): Double = (next() as? SabValue.Real)?.value ?: miss("a number")

    fun logical(): Boolean = (next() as? SabValue.Logical)?.value ?: miss("a flag")

    /** An interval's two ends, each a flag saying whether a number follows. */
    fun interval() = repeat(2) { if (logical()) real() }

    fun next(): SabValue = values.getOrNull(at++) ?: miss("a value")

    /** Past every enumerated word in a row. */
    fun skipWords() {
        while (values.getOrNull(at) is SabValue.Enumeration || values.getOrNull(at) is SabValue.Word) at++
    }

    private fun miss(what: String): Nothing = unread("$what was expected and not found")
}

/** One body written: every record it refers to, each once, into a STEP file of its own. */
private class BodyWriting(private val file: SabFile, private val unit: Double, private val placement: Placement) {
    private val w = StepWriter()
    private val written = LinkedHashMap<Int, String>()
    private var tolerance = 0.0

    private fun record(index: Int): SabRecord = file[index] ?: unread("record $index is referred to and missing")

    /** The body's solids as one STEP file, or null where it is a sheet, not a volume. */
    fun body(body: SabRecord, name: String): String? {
        val lumps = chain(body.pointer(LUMP), NEXT_LUMP)
        val shells = lumps.map { lump -> chain(record(lump).pointer(SHELL), NEXT_SHELL) }
        val faces = shells.flatten().flatMap { chain(record(it).pointer(FACE), NEXT_FACE) }
        if (faces.isEmpty() || faces.any { record(it).values.filterIsInstance<SabValue.Logical>().getOrNull(1)?.value == true }) return null
        val solids = shells.map { lumpShells ->
            val closed = lumpShells.map { shell ->
                w.add("CLOSED_SHELL", "''", list(chain(record(shell).pointer(FACE), NEXT_FACE).map(::face)))
            }
            if (closed.size == 1) {
                w.add("MANIFOLD_SOLID_BREP", text(name), closed.single())
            } else {
                // ShapeManager keeps a lump's voids among its shells; which is outside is the one that holds the others.
                w.add(
                    "BREP_WITH_VOIDS",
                    text(name),
                    closed.first(),
                    list(
                        closed.drop(1).map {
                            w.add("ORIENTED_CLOSED_SHELL", "''", "*", it, ".T.")
                        },
                    ),
                )
            }
        }
        val context = context()
        w.add("ADVANCED_BREP_SHAPE_REPRESENTATION", text(name), list(solids + placement()), context)
        return w.file(name, StepExport.SCHEMA, "")
    }

    /**
     * The records a chain of next-pointers runs through, from [first]: [next] is which pointer leads on. A chain ends
     * where it points nowhere or back to a record it has passed, as a loop's coedges run round to the first.
     */
    private fun chain(first: Int, next: Int): List<Int> {
        val seen = LinkedHashSet<Int>()
        var at = first
        while (at >= 0 && seen.add(at)) at = record(at).pointer(next)
        return seen.toList()
    }

    private fun face(index: Int): String = written.getOrPut(index) {
        val face = record(index)
        val reversed = face.values.filterIsInstance<SabValue.Logical>().first().value
        val (surface, inward) = surface(record(face.pointer(SURFACE)))
        val bounds = chain(face.pointer(LOOP), NEXT_LOOP).mapNotNull(::bound)
        w.add("ADVANCED_FACE", "''", list(bounds), surface, flag(reversed == inward))
    }

    private fun bound(index: Int): String? {
        val uses = chain(record(index).pointer(COEDGE), NEXT_COEDGE).mapNotNull { coedge ->
            val c = record(coedge)
            val edge = edge(c.pointer(EDGE)) ?: return@mapNotNull null
            w.add("ORIENTED_EDGE", "''", "*", "*", edge, flag(!c.values.filterIsInstance<SabValue.Logical>().first().value))
        }
        if (uses.isEmpty()) return null
        return w.add("FACE_BOUND", "''", w.add("EDGE_LOOP", "''", list(uses)), ".T.")
    }

    /** An edge, or null where it has no curve: a point, as at a cone's apex, which STEP bounds nothing with. */
    private fun edge(index: Int): String? {
        written[index]?.let { return it }
        val edge = record(index)
        if (edge.type ==
            "tedge-edge"
        ) {
            edge.values.filterIsInstance<SabValue.Real>().getOrNull(2)?.let { tolerance = maxOf(tolerance, it.value) }
        }
        val curveIndex = edge.pointer(CURVE)
        if (curveIndex < 0) return null
        val (curve, backwards) = curve(record(curveIndex))
        val reversed = edge.values.filterIsInstance<SabValue.Logical>().first().value
        val start = vertex(edge.pointer(START))
        val end = vertex(edge.pointer(END))
        return w.add("EDGE_CURVE", "''", start, end, curve, flag(reversed == backwards)).also { written[index] = it }
    }

    private fun vertex(index: Int): String = written.getOrPut(index) {
        val vertex = record(index)
        if (vertex.type ==
            "tvertex-vertex"
        ) {
            vertex.values.filterIsInstance<SabValue.Real>().lastOrNull()?.let { tolerance = maxOf(tolerance, it.value) }
        }
        val position = Cursor(record(vertex.pointer(POINT)).values, HEAD).position()
        w.add("VERTEX_POINT", "''", point(position))
    }

    private fun point(p: Vec3): String {
        val q = placement.point(p) * unit
        return w.add("CARTESIAN_POINT", "''", list(listOf(real(q.x), real(q.y), real(q.z))))
    }

    private fun direction(v: Vec3): String =
        placement.direction(v).normalized().let { d -> w.add("DIRECTION", "''", list(listOf(real(d.x), real(d.y), real(d.z)))) }

    private fun axes(origin: Vec3, z: Vec3, x: Vec3): String {
        val zd = z.normalized()
        val xd = (x - zd * (x dot zd)).normalized()
        return w.add("AXIS2_PLACEMENT_3D", "''", point(origin), direction(zd), direction(xd))
    }

    private fun placement() = w.add(
        "AXIS2_PLACEMENT_3D",
        "''",
        w.add("CARTESIAN_POINT", "''", "(0.,0.,0.)"),
        w.add("DIRECTION", "''", "(0.,0.,1.)"),
        w.add("DIRECTION", "''", "(1.,0.,0.)"),
    )

    private fun length(l: Double) = real(abs(l) * placement.scale * unit)

    /** The STEP surface [surface] is, and whether ShapeManager's normal on it points the other way from STEP's. */
    private fun surface(surface: SabRecord): Pair<String, Boolean> {
        val c = Cursor(surface.values, HEAD)
        return when (surface.type) {
            "plane-surface" -> {
                val (root, normal, u) = Triple(c.position(), c.vector(), c.vector())
                w.add("PLANE", "''", axes(root, normal, u)) to false
            }
            "cone-surface" -> cone(c)
            "sphere-surface" -> {
                val (centre, radius) = c.position() to c.real()
                val (origin, pole) = c.vector() to c.vector()
                w.add("SPHERICAL_SURFACE", "''", axes(centre, pole, origin), length(radius)) to (radius < 0)
            }
            "torus-surface" -> {
                val (centre, normal) = c.position() to c.vector()
                val (major, minor) = c.real() to c.real()
                val origin = c.vector()
                val placed = axes(centre, normal, origin)
                // A tube that crosses the axis, as a fillet round a narrow hole has, is STEP's degenerate torus.
                val torus = if (abs(major) > abs(minor)) {
                    w.add("TOROIDAL_SURFACE", "''", placed, length(major), length(minor))
                } else {
                    w.add("DEGENERATE_TOROIDAL_SURFACE", "''", placed, length(major), length(minor), ".T.")
                }
                torus to (minor < 0)
            }
            "spline-surface" -> {
                val reversed = c.logical()
                val subtype = file.resolve(c.next()) ?: unread("a spline surface without its definition")
                spline(subtype) to reversed
            }
            else -> unread("a ${surface.type.substringBefore('-')} surface is not read yet")
        }
    }

    /** ShapeManager's cone: a base ellipse, the sine and cosine of its half angle, negative cosine for an inward normal. */
    private fun cone(c: Cursor): Pair<String, Boolean> {
        val (centre, axis, major) = Triple(c.position(), c.vector(), c.vector())
        val ratio = c.real()
        c.interval()
        val (sine, cosine) = c.real() to c.real()
        if (abs(ratio - 1.0) > RATIO) unread("an elliptic cylinder or cone is not read yet")
        val radius = major.length
        if (abs(sine) <= SINE) return w.add("CYLINDRICAL_SURFACE", "''", axes(centre, axis, major), length(radius)) to (cosine < 0)
        // STEP's cone widens along its axis: one that narrows along ShapeManager's is written with the axis turned round.
        val widens = sine / cosine > 0
        val cone = w.add(
            "CONICAL_SURFACE",
            "''",
            axes(centre, if (widens) axis else -axis, major),
            length(radius),
            real(atan(abs(sine / cosine))),
        )
        return cone to (cosine < 0)
    }

    /** The STEP curve [curve] is, and whether it runs against ShapeManager's. */
    private fun curve(curve: SabRecord): Pair<String, Boolean> {
        val c = Cursor(curve.values, HEAD)
        return when (curve.type) {
            "straight-curve" -> {
                val (root, along) = c.position() to c.vector()
                w.add("LINE", "''", point(root), w.add("VECTOR", "''", direction(along), real(1.0))) to false
            }
            "ellipse-curve" -> {
                val (centre, normal, major) = Triple(c.position(), c.vector(), c.vector())
                val ratio = c.real()
                val placed = axes(centre, normal, major)
                val written = if (abs(ratio - 1.0) <= RATIO) {
                    w.add("CIRCLE", "''", placed, length(major.length))
                } else {
                    w.add("ELLIPSE", "''", placed, length(major.length), length(major.length * ratio))
                }
                written to false
            }
            "intcurve-curve" -> {
                val reversed = c.logical()
                val subtype = file.resolve(c.next()) ?: unread("an intersection curve without its definition")
                val spline = Bs3.find(subtype.values, surface = false) ?: unread("a ${subtype.kind} curve without its B-spline")
                tolerance = maxOf(tolerance, spline.fit)
                splineCurve(spline) to reversed
            }
            else -> unread("a ${curve.type.substringBefore('-')} curve is not read yet")
        }
    }

    private fun spline(subtype: SabValue.Subtype): String {
        val spline = Bs3.find(subtype.values, surface = true) ?: unread("a ${subtype.kind} surface without its B-spline")
        val net = list(spline.points.map { row -> list(row.map(::point)) })
        val (uKnots, uTimes) = spline.knots[0]
        val (vKnots, vTimes) = spline.knots[1]
        val withKnots =
            listOf(list(uTimes.map(Int::toString)), list(vTimes.map(Int::toString)), list(uKnots.map(::real)), list(vKnots.map(::real)))
        val head = listOf(spline.degrees[0].toString(), spline.degrees[1].toString(), net, ".UNSPECIFIED.", ".F.", ".F.", ".F.")
        val weights =
            spline.weights
                ?: return w.add("B_SPLINE_SURFACE_WITH_KNOTS", (listOf("''") + head + withKnots + ".UNSPECIFIED.").joinToString(","))
        return w.complex(
            "BOUNDED_SURFACE()",
            "B_SPLINE_SURFACE(${head.joinToString(",")})",
            "B_SPLINE_SURFACE_WITH_KNOTS(${(withKnots + ".UNSPECIFIED.").joinToString(",")})",
            "GEOMETRIC_REPRESENTATION_ITEM()",
            "RATIONAL_B_SPLINE_SURFACE(${list(weights.map { row -> list(row.map(::real)) })})",
            "REPRESENTATION_ITEM('')",
            "SURFACE()",
        )
    }

    private fun splineCurve(spline: Bs3): String {
        val points = list(spline.points.single().map(::point))
        val (knots, times) = spline.knots.single()
        val withKnots = listOf(list(times.map(Int::toString)), list(knots.map(::real)), ".UNSPECIFIED.")
        val weights = spline.weights?.single() ?: return w.add(
            "B_SPLINE_CURVE_WITH_KNOTS",
            (listOf("''", spline.degrees.single().toString(), points, ".UNSPECIFIED.", ".F.", ".F.") + withKnots).joinToString(","),
        )
        return w.complex(
            "BOUNDED_CURVE()",
            "B_SPLINE_CURVE(${spline.degrees.single()},$points,.UNSPECIFIED.,.F.,.F.)",
            "B_SPLINE_CURVE_WITH_KNOTS(${withKnots.joinToString(",")})",
            "CURVE()",
            "GEOMETRIC_REPRESENTATION_ITEM()",
            "RATIONAL_B_SPLINE_CURVE(${list(weights.map(::real))})",
            "REPRESENTATION_ITEM('')",
        )
    }

    /** Millimetres and radians, and the accuracy of the body: ShapeManager's own, or its tolerant edges' and vertices'. */
    private fun context(): String {
        val length = w.complex("LENGTH_UNIT()", "NAMED_UNIT(*)", "SI_UNIT(.MILLI.,.METRE.)")
        val angle = w.complex("NAMED_UNIT(*)", "PLANE_ANGLE_UNIT()", "SI_UNIT($,.RADIAN.)")
        val solidAngle = w.complex("NAMED_UNIT(*)", "SI_UNIT($,.STERADIAN.)", "SOLID_ANGLE_UNIT()")
        val accuracy = maxOf(RESABS, tolerance) * unit
        val uncertainty = w.add(
            "UNCERTAINTY_MEASURE_WITH_UNIT",
            "LENGTH_MEASURE(${real(accuracy)})",
            length,
            "'distance_accuracy_value'",
            "''",
        )
        return w.complex(
            "GEOMETRIC_REPRESENTATION_CONTEXT(3)",
            "GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT(($uncertainty))",
            "GLOBAL_UNIT_ASSIGNED_CONTEXT(($length,$angle,$solidAngle))",
            "REPRESENTATION_CONTEXT('','')",
        )
    }

    private fun flag(value: Boolean) = if (value) ".T." else ".F."

    private companion object {
        /** Where each record's own values start: after its attributes, its history and its pattern. */
        const val HEAD = 3

        /** Pointers, counted among a record's pointers only. */
        const val LUMP = 2
        const val NEXT_LUMP = 2
        const val SHELL = 3
        const val NEXT_SHELL = 2
        const val FACE = 4
        const val NEXT_FACE = 2
        const val LOOP = 3
        const val SURFACE = 6
        const val NEXT_LOOP = 2
        const val COEDGE = 3
        const val NEXT_COEDGE = 2
        const val EDGE = 5
        const val START = 2
        const val END = 3
        const val CURVE = 5
        const val POINT = 3

        /** ShapeManager's own accuracy, in its units: a micron of a centimetre. */
        const val RESABS = 1e-6
        const val RATIO = 1e-12
        const val SINE = 1e-15
    }
}

/**
 * A B-spline as ShapeManager writes it: `nubs` or `nurbs` (with weights), its degree or two, closure and singularity
 * words, then knots as values with multiplicities, the ends counted a degree's times where a full knot vector counts them
 * once more, then control points, rows along u, each running along v.
 */
private class Bs3(
    val degrees: List<Int>,
    val knots: List<Pair<List<Double>, List<Int>>>,
    val points: List<List<Vec3>>,
    val weights: List<List<Double>>?,
    /** How far a curve's B-spline may stray from the curve it stands for, where ShapeManager says; 0 where it is exact. */
    val fit: Double,
) {
    companion object {
        /** The first B-spline among [values] at their own level, of a surface or a curve, or null where there is none. */
        fun find(values: List<SabValue>, surface: Boolean): Bs3? {
            val starts = values.indices.filter { (values[it] as? SabValue.Word)?.value in KINDS }
            for (at in starts) {
                val isSurface = values.getOrNull(at + 2) is SabValue.Integer
                if (isSurface == surface) return read(values, at, surface)
            }
            return null
        }

        private fun read(values: List<SabValue>, at: Int, surface: Boolean): Bs3 {
            val rational = (values[at] as SabValue.Word).value == NURBS
            val c = Cursor(values, at + 1)
            val directions = if (surface) 2 else 1
            val degrees = List(directions) { (c.next() as SabValue.Integer).value.toInt() }
            // Closure and singularity words, as many as this version writes, up to the knot counts.
            c.skipWords()
            val counts = List(directions) { (c.next() as SabValue.Integer).value.toInt() }
            val knots = counts.map { n ->
                val pairs = List(n) { c.real() to (c.next() as SabValue.Integer).value.toInt() }
                // A full knot vector repeats each end once more than ShapeManager writes it.
                val times = pairs.mapIndexed { k, (_, m) -> if (k == 0 || k == pairs.lastIndex) m + 1 else m }
                pairs.map { it.first } to times
            }
            val sizes = knots.zip(degrees) { (_, times), degree -> times.sum() - degree - 1 }
            val alongU = sizes[0]
            val alongV = if (surface) sizes[1] else 1
            // Listed along u first, then v: the net's rows along u are read across the list.
            val listed = List(alongU * alongV) {
                Vec3(c.real(), c.real(), c.real()) to (if (rational) c.real() else 1.0)
            }
            val points = List(alongU) { i -> List(alongV) { j -> listed[j * alongU + i].first } }
            val weights = List(alongU) { i -> List(alongV) { j -> listed[j * alongU + i].second } }
            val fit = if (surface) 0.0 else (values.getOrNull(c.position) as? SabValue.Real)?.value ?: 0.0
            return if (surface) {
                Bs3(degrees, knots, points, weights.takeIf { rational }, fit)
            } else {
                Bs3(degrees, knots, listOf(points.map { it.single() }), listOf(weights.map { it.single() }).takeIf { rational }, fit)
            }
        }

        private const val NURBS = "nurbs"
        private val KINDS = setOf("nubs", NURBS)
    }
}

/** Gives up on a body, saying why. */
private fun unread(message: String): Nothing = throw SabException(message)
