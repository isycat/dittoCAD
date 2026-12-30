package dittocad.exchange.dxf

import dittocad.kernel.math.Vec2
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * A curve of a drawing in its own plane, in millimetres: what a DXF file's lines, arcs and circles are, and what a sketch's
 * curves are written as. A [construction] curve guides the drawing; it bounds nothing.
 */
sealed interface DxfCurve {
    val construction: Boolean

    data class Line(val start: Vec2, val end: Vec2, override val construction: Boolean = false) : DxfCurve

    data class Circle(val centre: Vec2, val radius: Double, override val construction: Boolean = false) : DxfCurve

    /** An arc about [centre], counterclockwise from [start] to [end], both on the circle of [radius]. */
    data class Arc(val centre: Vec2, val radius: Double, val start: Vec2, val end: Vec2, override val construction: Boolean = false) :
        DxfCurve
}

/** A drawing as read: its curves in millimetres, and what the user should know of how it was read, if anything. */
class DxfDrawing(val curves: List<DxfCurve>, val notice: String?)

/**
 * DXF (the drawing exchange format), as plain text: written as R12 entities, which every program that reads DXF
 * reads, with the units said in the header; read from any version's lines, arcs, circles and polylines in the drawing's
 * own plane. A DXF point is a decimal number each way, so lines, circles and polylines' points are exact both ways; an
 * arc's ends are angles in degrees, so they are as close as a double's angle can say.
 */
object Dxf {
    /** [curves], named [name], as a DXF file in millimetres; construction curves on a layer of their own, [CONSTRUCTION]. */
    fun write(name: String, curves: List<DxfCurve>): String = buildString {
        fun group(code: Int, value: Any) = append(code).append('\n').append(value).append('\n')
        group(COMMENT, "dittoCAD $name: millimetres")
        group(0, "SECTION")
        group(2, "HEADER")
        group(VARIABLE, "\$ACADVER")
        group(1, "AC1009")
        group(VARIABLE, "\$INSUNITS")
        group(FLAGS, MILLIMETRES)
        group(VARIABLE, "\$MEASUREMENT")
        group(FLAGS, 1)
        group(0, "ENDSEC")
        group(0, "SECTION")
        group(2, "ENTITIES")
        curves.forEach { curve ->
            fun point(at: Vec2, offset: Int = 0) {
                group(X + offset, at.x)
                group(Y + offset, at.y)
                group(Z + offset, 0.0)
            }
            when (curve) {
                is DxfCurve.Line -> group(0, "LINE")
                is DxfCurve.Circle -> group(0, "CIRCLE")
                is DxfCurve.Arc -> group(0, "ARC")
            }
            group(LAYER, if (curve.construction) CONSTRUCTION else "0")
            when (curve) {
                is DxfCurve.Line -> {
                    point(curve.start)
                    point(curve.end, offset = 1)
                }
                is DxfCurve.Circle -> {
                    point(curve.centre)
                    group(RADIUS, curve.radius)
                }
                is DxfCurve.Arc -> {
                    point(curve.centre)
                    group(RADIUS, curve.radius)
                    group(START_ANGLE, degrees(curve.start - curve.centre))
                    group(END_ANGLE, degrees(curve.end - curve.centre))
                }
            }
        }
        group(0, "ENDSEC")
        group(0, "EOF")
    }

    /** The drawing [text] holds; throws IllegalArgumentException when it is not a DXF file this reads. */
    fun read(text: String): DxfDrawing {
        require(!text.startsWith("AutoCAD Binary DXF")) { "it is a binary DXF file; save it as text (ASCII) DXF" }
        val lines = text.lines().let { if (it.lastOrNull()?.isBlank() == true) it.dropLast(1) else it }
        require(lines.size % 2 == 0) { "it is not a DXF file: its lines do not pair into codes and values" }
        val groups = (lines.indices step 2).map { at ->
            val code = requireNotNull(lines[at].trim().toIntOrNull()) { "it is not a DXF file: line ${at + 1} is not a group code" }
            Group(code, lines[at + 1].trim())
        }
        val sections = sections(groups)
        val units = sections["HEADER"]?.let(::units)
        val scale = units?.let { UNITS[it] }
        val entities = sections["ENTITIES"] ?: throw IllegalArgumentException("it has no ENTITIES section: nothing is drawn in it")
        val reading = Reading(scale ?: 1.0)
        entityRecords(entities).forEach(reading::read)
        val notice = listOfNotNull(
            when {
                units == null || units == 0 -> "it does not say its units, so it was read as millimetres"
                scale == null -> "its units (code $units) are not lengths dittoCAD knows, so it was read as millimetres"
                else -> null
            },
            reading.skipped.takeIf { it.isNotEmpty() }?.let { skipped ->
                "what was not read: " + skipped.entries.joinToString { (what, count) -> "$count $what" }
            },
        ).takeIf { it.isNotEmpty() }?.joinToString("; ")?.replaceFirstChar { it.uppercase() }
        return DxfDrawing(reading.curves, notice)
    }

    private fun degrees(direction: Vec2): Double = atan2(direction.y, direction.x) * DEGREES

    private class Group(val code: Int, val value: String)

    /** Each section's groups, by its name. */
    private fun sections(groups: List<Group>): Map<String, List<Group>> {
        val sections = LinkedHashMap<String, List<Group>>()
        var at = 0
        while (at < groups.size) {
            val name = groups.getOrNull(at + 1)?.takeIf { groups[at].isMarker("SECTION") && it.code == 2 }
            if (name != null) {
                val end = (at + 2 until groups.size).firstOrNull { groups[it].isMarker("ENDSEC") } ?: groups.size
                sections[name.value] = groups.subList(at + 2, end)
                at = end
            }
            at++
        }
        return sections
    }

    private fun Group.isMarker(name: String) = code == 0 && value == name

    /** The header's \$INSUNITS, if it has one. */
    private fun units(header: List<Group>): Int? = header.indices.firstOrNull {
        header[it].code == VARIABLE && header[it].value == "\$INSUNITS"
    }?.let { header.getOrNull(it + 1)?.value?.toIntOrNull() }

    /** The entities' records, each its kind's group and the groups up to the next. */
    private fun entityRecords(groups: List<Group>): List<List<Group>> {
        val starts = groups.indices.filter { groups[it].code == 0 }
        return starts.mapIndexed { index, start -> groups.subList(start, starts.getOrNull(index + 1) ?: groups.size) }
    }

    /** An entity's groups after its kind: its values by group code, on its layer, in its own plane, scaled by [scale]. */
    private class Entity(val kind: String, val values: List<Group>, private val scale: Double) {
        fun double(code: Int, default: Double = 0.0) = values.firstOrNull { it.code == code }?.value?.toDoubleOrNull() ?: default

        fun int(code: Int) = values.firstOrNull { it.code == code }?.value?.toIntOrNull() ?: 0

        val construction = values.firstOrNull { it.code == LAYER }?.value == CONSTRUCTION

        /** Its plane, or null when it is out of the drawing's. */
        val plane = Plane.of(double(EXTRUSION_X), double(EXTRUSION_Y), double(EXTRUSION_Z, 1.0))

        val flags: Int get() = int(FLAGS)

        /** Its point of [offset] (0 for the first, 1 for the second) in millimetres, on its [plane]. */
        fun point(plane: Plane, offset: Int = 0) = plane.of(double(X + offset), double(Y + offset)) * scale

        fun length(code: Int) = double(code) * scale

        /** Its vertices, as an LWPOLYLINE lists them, each with its bulge. */
        fun vertices(plane: Plane): List<Pair<Vec2, Double>> {
            val vertices = ArrayList<Pair<Vec2, Double>>()
            values.forEach { group ->
                when (group.code) {
                    X -> vertices += Vec2(group.value.toDouble(), 0.0) to 0.0
                    Y -> vertices[vertices.lastIndex] = Vec2(vertices.last().first.x, group.value.toDouble()) to 0.0
                    BULGE -> vertices[vertices.lastIndex] = vertices.last().first to group.value.toDouble()
                }
            }
            return vertices.map { (at, bulge) -> plane.of(at.x, at.y) * scale to bulge * plane.turn }
        }
    }

    /** The curves read so far, scaled to millimetres by [scale], and the count of each kind not read. */
    private class Reading(private val scale: Double) {
        val curves = ArrayList<DxfCurve>()
        val skipped = LinkedHashMap<String, Int>()

        /** The polyline being read: its construction, closed, and its vertices with their bulges, till its SEQEND. */
        private var polyline: Polyline? = null

        private class Polyline(val construction: Boolean, val closed: Boolean, val plane: Plane?) {
            val vertices = ArrayList<Pair<Vec2, Double>>()
        }

        private fun skip(what: String) {
            skipped[what] = (skipped[what] ?: 0) + 1
        }

        fun read(record: List<Group>) {
            val entity = Entity(record.first().value, record.drop(1), scale)
            val plane = entity.plane
            when {
                entity.int(PAPER_SPACE) == 1 -> skip("entities on a layout sheet")
                entity.kind in POLYLINE_PARTS -> polylinePart(entity)
                entity.kind !in CURVES -> skip(entity.kind.lowercase().replaceFirstChar { it.uppercase() } + " entities")
                plane == null -> skip("curves out of the drawing's plane")
                else -> curve(entity, plane)
            }
        }

        private fun curve(entity: Entity, plane: Plane) {
            when (entity.kind) {
                "LINE" -> if (entity.double(Z) == entity.double(Z + 1)) {
                    curves += DxfCurve.Line(entity.point(plane), entity.point(plane, 1), entity.construction)
                } else {
                    skip("lines out of the drawing's plane")
                }
                "CIRCLE" -> curves += DxfCurve.Circle(entity.point(plane), entity.length(RADIUS), entity.construction)
                "ARC" -> {
                    val centre = entity.point(plane)
                    val radius = entity.length(RADIUS)
                    val ends = listOf(entity.double(START_ANGLE), entity.double(END_ANGLE)).map { angle ->
                        centre + plane.of(cos(angle / DEGREES), sin(angle / DEGREES)) * radius
                    }
                    // A plane seen from behind turns the arc clockwise: it runs from its end to its start.
                    val (from, to) = if (plane.flipped) ends[1] to ends[0] else ends[0] to ends[1]
                    curves += DxfCurve.Arc(centre, radius, from, to, entity.construction)
                }
                "LWPOLYLINE" -> polylineCurves(entity.vertices(plane), entity.flags and 1 != 0, entity.construction)
            }
        }

        /** An R12 polyline's parts: the POLYLINE that opens it, its VERTEX entities, and the SEQEND that closes it. */
        private fun polylinePart(entity: Entity) {
            val open = polyline
            when (entity.kind) {
                "POLYLINE" -> if (entity.flags and NOT_FLAT != 0) {
                    skip("3D polylines and meshes")
                } else {
                    polyline = Polyline(entity.construction, entity.flags and 1 != 0, entity.plane)
                }
                "VERTEX" -> open?.plane?.let { open.vertices += entity.point(it) to entity.double(BULGE) * it.turn }
                "SEQEND" -> {
                    if (open?.plane == null) {
                        open?.let { skip("curves out of the drawing's plane") }
                    } else {
                        polylineCurves(open.vertices, open.closed, open.construction)
                    }
                    polyline = null
                }
            }
        }

        /** A polyline's segments: a line between vertices with no bulge, else the arc whose bulge is the tangent of a quarter of its angle. */
        private fun polylineCurves(vertices: List<Pair<Vec2, Double>>, closed: Boolean, construction: Boolean) {
            val count = if (closed) vertices.size else vertices.size - 1
            for (i in 0 until count) {
                val (from, bulge) = vertices[i]
                val to = vertices[(i + 1) % vertices.size].first
                if (from == to) continue
                curves += if (bulge == 0.0) DxfCurve.Line(from, to, construction) else bulgeArc(from, to, bulge, construction)
            }
        }
    }

    private val CURVES = setOf("LINE", "CIRCLE", "ARC", "LWPOLYLINE")
    private val POLYLINE_PARTS = setOf("POLYLINE", "VERTEX", "SEQEND")

    /**
     * The arc from [from] to [to] with [bulge]: counterclockwise where it is positive. Its centre lies off the chord's middle,
     * to its left for a counterclockwise arc under a half turn, by half the chord times (1 - b²) / 2b.
     */
    private fun bulgeArc(from: Vec2, to: Vec2, bulge: Double, construction: Boolean): DxfCurve.Arc {
        val chord = to - from
        val half = chord.length / 2
        val left = Vec2(-chord.y, chord.x) * (1 / chord.length)
        val centre = (from + to) * 0.5 + left * (half * (1 - bulge * bulge) / (2 * bulge))
        val radius = half * (1 + bulge * bulge) / (2 * abs(bulge))
        return if (bulge > 0) DxfCurve.Arc(centre, radius, from, to, construction) else DxfCurve.Arc(centre, radius, to, from, construction)
    }

    /**
     * An entity's own plane, by its extrusion direction: the drawing's when it points up, the drawing's seen from
     * behind, x mirrored, when it points down (as the format's arbitrary-axis rule makes it); any other is out of the
     * drawing's plane.
     */
    private class Plane(val flipped: Boolean) {
        val turn: Double get() = if (flipped) -1.0 else 1.0

        fun of(x: Double, y: Double) = Vec2(if (flipped) -x else x, y)

        companion object {
            fun of(x: Double, y: Double, z: Double): Plane? = when {
                x != 0.0 || y != 0.0 -> null
                z > 0 -> Plane(flipped = false)
                z < 0 -> Plane(flipped = true)
                else -> null
            }
        }
    }

    /** The layer construction curves are written on, and read back from. */
    const val CONSTRUCTION = "Construction"

    private const val COMMENT = 999
    private const val VARIABLE = 9
    private const val LAYER = 8
    private const val X = 10
    private const val Y = 20
    private const val Z = 30
    private const val RADIUS = 40
    private const val BULGE = 42
    private const val START_ANGLE = 50
    private const val END_ANGLE = 51
    private const val PAPER_SPACE = 67
    private const val FLAGS = 70
    private const val EXTRUSION_X = 210
    private const val EXTRUSION_Y = 220
    private const val EXTRUSION_Z = 230

    /** A POLYLINE's flags for a 3D polyline, a polygon mesh or a polyface mesh: not a flat outline. */
    private const val NOT_FLAT = 8 or 16 or 64
    private const val MILLIMETRES = 4
    private const val DEGREES = 180 / PI

    /** Millimetres in each unit \$INSUNITS names: inches, feet, miles, millimetres, centimetres, metres, and on. */
    private val UNITS = mapOf(
        1 to 25.4,
        2 to 304.8,
        3 to 1_609_344.0,
        4 to 1.0,
        5 to 10.0,
        6 to 1000.0,
        7 to 1_000_000.0,
        8 to 25.4e-6,
        9 to 0.0254,
        10 to 914.4,
        11 to 1e-7,
        12 to 1e-6,
        13 to 1e-3,
        14 to 100.0,
        15 to 10_000.0,
        16 to 100_000.0,
        17 to 1e12,
    )
}
