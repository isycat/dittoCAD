package dittocad.render

import de.fabmax.kool.scene.Mesh
import de.fabmax.kool.scene.MeshInstanceList
import de.fabmax.kool.scene.geometry.IndexedVertexList
import de.fabmax.kool.util.MutableStructBufferView
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.xAt
import dittocad.kernel.mesh.yAt
import dittocad.kernel.mesh.zAt
import kotlin.math.sqrt

/** Neighbouring triangles of one face turned by less than this, as a cosine, are flat: no outline between them. */
private const val FLAT_TURN = 1.0 - 1e-9

/** Two faces whose normals at their edge are within this of one another, as a cosine (about a degree), meet smoothly there. */
private const val SMOOTH_TURN = 0.99985f

/** The lines a body's list has room for as it is made; it grows as they are added. */
private const val LINES_AT_FIRST = 1024

/** Corners of a triangle, and the numbers a direction is held in. */
private const val CORNERS = 3
private const val AXES = 3

// The kind of a line between two triangles of one face ([TurnCode]): an outline.
private const val OUTLINE_KIND = 1

/** The bits a corner's index takes in a side's key: a side is its two corners' indices, the lesser first. */
private const val INDEX_BITS = 32

/** A table of places holds this many slots for each place, so few of them collide. */
private const val SLOTS_PER_PLACE = 2

/**
 * A body's meshes as the GPU takes them, written straight into the vertex buffers: no object is made for a corner, a
 * triangle or a line, so a body of any size is built without work for the garbage collector to speak of.
 */
internal object BodyGeometry {
    /** [mesh]'s faces' triangles, each corner with its face's number within the body. */
    fun facesOf(mesh: BodyMesh, values: MeshInstanceList<BodyInstance>): Mesh<FaceCorner> =
        Mesh(IndexedVertexList(FaceCorner), values, name = "faces").apply { addFaces(geometry, mesh, 0) }

    /** Adds [mesh]'s faces' triangles to [geometry], each corner with its face's number within the body and [slot]. */
    fun addFaces(geometry: IndexedVertexList<FaceCorner>, mesh: BodyMesh, slot: Int) {
        val inSlot = slot.toFloat()
        mesh.faces.forEachIndexed { number, face ->
            val first = geometry.numVertices
            val places = face.positions
            val normals = face.normals
            for (index in places.indices) {
                geometry.addVertex {
                    set(FaceCorner.position, places.xAt(index).toFloat(), places.yAt(index).toFloat(), places.zAt(index).toFloat())
                    set(FaceCorner.normal, normals.xAt(index).toFloat(), normals.yAt(index).toFloat(), normals.zAt(index).toFloat())
                    set(FaceCorner.face, number.toFloat())
                    set(FaceCorner.slot, inSlot)
                }
            }
            for (corner in face.triangles) geometry.addIndex(first + corner)
        }
    }

    /**
     * [mesh]'s lines, each held once: each piece of its edges, tinted by the faces it bounds; and the outlines of its
     * curved faces, a line between each two neighbouring triangles of one face that turn, shown where one faces the eye
     * and the other faces away.
     */
    fun linesOf(mesh: BodyMesh, scratch: OutlineScratch = OutlineScratch()): MeshInstanceList<LineCorner> =
        MeshInstanceList(LineCorner, LINES_AT_FIRST).apply { addLines(this, mesh, scratch, 0) }

    /** Adds [mesh]'s lines, as [linesOf] has them, to [lines], each with [slot]. */
    fun addLines(lines: MeshInstanceList<LineCorner>, mesh: BodyMesh, scratch: OutlineScratch, slot: Int) {
        scratch.line.slot = slot.toFloat()
        lines.edges(mesh, scratch.line)
        mesh.faces.forEachIndexed { number, face -> lines.outlines(face, number, scratch) }
    }

    /**
     * Each piece of each of [mesh]'s edges, with the faces it bounds and their normals at its start, which stand for it;
     * but the edges between pieces of one curved surface ([seam]).
     */
    private fun MeshInstanceList<LineCorner>.edges(mesh: BodyMesh, sides: LineSides) {
        val bounded = EdgeFaces(mesh)
        sides.outline = false
        mesh.edges.forEach { edge ->
            val a = bounded.first(edge.edge)
            val b = bounded.second(edge.edge)
            // Where one curved surface is held as several faces, as a cylinder's wall in halves, the edges between
            // them are no edges of the shape: the wall is one, and shows no line down it (owner, 2026-11-13). Such an
            // edge is an outline, as the sides between the wall's triangles are: shown only where the wall turns away
            // from the eye there.
            if (a >= 0 && b >= 0 && seam(mesh.faces[a], mesh.faces[b])) {
                for (index in 0 until edge.points.size - 1) {
                    val (from, to) = edge.points[index] to edge.points[index + 1]
                    val first = bounded.triangleNormal(a, from, to) ?: continue
                    val second = bounded.triangleNormal(b, from, to) ?: continue
                    sides.between(a, first, second)
                    line(from, to, sides)
                }
                sides.outline = false
                return@forEach
            }
            // Read point by point from the numbers the edge's points are kept as, no vector made.
            val points = edge.points
            for (index in 0 until points.size - 1) {
                sides.a(a, bounded.normalsOf(a), bounded.cornerAt(a, points, index))
                sides.b(b, bounded.normalsOf(b), bounded.cornerAt(b, points, index))
                line(points, index, index + 1, sides)
            }
            sides.smooth = false
        }
    }

    /** Whether [a] and [b] are pieces of one curved surface, so the edge between them is only where it is held in pieces. */
    private fun seam(a: FaceMesh, b: FaceMesh): Boolean = a.face.surface !is Plane && a.face.surface == b.face.surface

    /**
     * A line along each side two triangles of [face] share, where they turn from one another. Triangles' normals are
     * held as numbers in [scratch], and the sides in its table, so nothing is made per triangle or per face.
     */
    private fun MeshInstanceList<LineCorner>.outlines(face: FaceMesh, number: Int, scratch: OutlineScratch) {
        val triangles = face.triangles
        val count = triangles.size / CORNERS
        scratch.room(count)
        val normals = scratch.normals
        val flat = scratch.flat
        val sides = scratch.sides
        val at = face.positions
        for (t in 0 until count) {
            val p = triangles[t * CORNERS]
            val q = triangles[t * CORNERS + 1]
            val r = triangles[t * CORNERS + 2]
            val px = at.xAt(p)
            val py = at.yAt(p)
            val pz = at.zAt(p)
            val qx = at.xAt(q) - px
            val qy = at.yAt(q) - py
            val qz = at.zAt(q) - pz
            val rx = at.xAt(r) - px
            val ry = at.yAt(r) - py
            val rz = at.zAt(r) - pz
            val x = qy * rz - qz * ry
            val y = qz * rx - qx * rz
            val z = qx * ry - qy * rx
            val length = sqrt(x * x + y * y + z * z)
            // A triangle of no area has no normal, and outlines nothing.
            flat[t] = length <= 0.0
            if (!flat[t]) {
                normals[t * AXES] = x / length
                normals[t * AXES + 1] = y / length
                normals[t * AXES + 2] = z / length
            }
        }
        sides.clear(count * CORNERS)
        for (t in 0 until count) {
            if (flat[t]) continue
            for (which in 0 until CORNERS) {
                val from = triangles[t * CORNERS + which]
                val to = triangles[t * CORNERS + (which + 1) % CORNERS]
                val other = sides.meet(minOf(from, to), maxOf(from, to), t)
                if (other < 0) continue
                val turn = normals[other * AXES] * normals[t * AXES] + normals[other * AXES + 1] * normals[t * AXES + 1] +
                    normals[other * AXES + 2] * normals[t * AXES + 2]
                if (turn <= FLAT_TURN) {
                    scratch.line.between(number, normals, other, t)
                    line(at, from, to, scratch.line)
                }
            }
        }
    }

    /** A line from [from] to [to], with what lies either side of it ([sides]): one instance of the strip lines are drawn as. */
    private fun MeshInstanceList<LineCorner>.line(from: Vec3, to: Vec3, sides: LineSides) {
        addInstance {
            set(LineCorner.at, from.x.toFloat(), from.y.toFloat(), from.z.toFloat())
            set(LineCorner.other, to.x.toFloat(), to.y.toFloat(), to.z.toFloat())
            sides(sides)
        }
    }

    /** A line from the point at [from] of [points] to that at [to], as [line] of two points writes it, no vector made. */
    private fun MeshInstanceList<LineCorner>.line(points: List<Vec3>, from: Int, to: Int, sides: LineSides) {
        addInstance {
            set(LineCorner.at, points.xAt(from).toFloat(), points.yAt(from).toFloat(), points.zAt(from).toFloat())
            set(LineCorner.other, points.xAt(to).toFloat(), points.yAt(to).toFloat(), points.zAt(to).toFloat())
            sides(sides)
        }
    }

    private fun MutableStructBufferView<LineCorner>.sides(sides: LineSides) {
        set(LineCorner.faceA, sides.faceA)
        set(LineCorner.faceB, sides.faceB)
        val kind = if (sides.outline) {
            OUTLINE_KIND
        } else if (sides.smooth) {
            TANGENT_EDGE.toInt()
        } else {
            0
        }
        set(LineCorner.turnA, TurnCode.of(sides.turnA[0], sides.turnA[1], sides.turnA[2], kind))
        set(LineCorner.turnB, TurnCode.of(sides.turnB[0], sides.turnB[1], sides.turnB[2]))
        set(LineCorner.slot, sides.slot)
    }
}

/**
 * What lies either side of a line as its ends carry it: the numbers within the body of the faces it bounds (-1 for none)
 * and their normals there, or for an outline its face and the normals of the two triangles it lies between. One is
 * filled again for every line, so none is made for a line.
 */
internal class LineSides {
    var faceA = -1f
        private set
    var faceB = -1f
        private set
    val turnA = FloatArray(AXES)
    val turnB = FloatArray(AXES)
    var outline = false

    /** The slot of the body the lines are of, in a batch. */
    var slot = 0f

    /** Whether the two faces of the edge last given meet smoothly there: their normals the same, within [SMOOTH_TURN]. */
    var smooth = false

    /**
     * The first face is number [face], its normal there that at [corner] of [normals]; none where [face] is negative or
     * [corner] is, where it has no normal there.
     */
    fun a(face: Int, normals: List<Vec3>, corner: Int) {
        faceA = face.toFloat()
        put(turnA, normals, corner)
    }

    /** The second face, as [a] takes the first. */
    fun b(face: Int, normals: List<Vec3>, corner: Int) {
        faceB = face.toFloat()
        put(turnB, normals, corner)
        smooth = faceA >= 0f && face >= 0 && corner >= 0 &&
            turnA[0] * turnB[0] + turnA[1] * turnB[1] + turnA[2] * turnB[2] >= SMOOTH_TURN
    }

    /** An outline of face number [face], between triangles [first] and [second] whose normals are in [normals]. */
    fun between(face: Int, normals: DoubleArray, first: Int, second: Int) {
        outline = true
        faceA = face.toFloat()
        faceB = -1f
        for (axis in 0 until AXES) {
            turnA[axis] = normals[first * AXES + axis].toFloat()
            turnB[axis] = normals[second * AXES + axis].toFloat()
        }
    }

    /** An outline of face number [face], between two triangles whose normals are [first] and [second]. */
    fun between(face: Int, first: Vec3, second: Vec3) {
        outline = true
        faceA = face.toFloat()
        faceB = -1f
        put(turnA, first)
        put(turnB, second)
    }

    private fun put(into: FloatArray, normals: List<Vec3>, corner: Int) {
        into[0] = if (corner < 0) 0f else normals.xAt(corner).toFloat()
        into[1] = if (corner < 0) 0f else normals.yAt(corner).toFloat()
        into[2] = if (corner < 0) 0f else normals.zAt(corner).toFloat()
    }

    private fun put(into: FloatArray, normal: Vec3?) {
        into[0] = normal?.x?.toFloat() ?: 0f
        into[1] = normal?.y?.toFloat() ?: 0f
        into[2] = normal?.z?.toFloat() ?: 0f
    }
}

/** The two faces each edge of [mesh] bounds, by number, and their normals at a place on it. */
private class EdgeFaces(private val mesh: BodyMesh) {
    // The first two faces that name an edge.
    private val firsts = HashMap<Any, Int>()
    private val seconds = HashMap<Any, Int>()

    // Each face's corners by their place, made for a face the first time one of its edges asks: an edge's points are among them.
    private val corners = arrayOfNulls<PlaceIndex>(mesh.faces.size)

    init {
        mesh.faces.forEachIndexed { number, face -> face.face.edges.forEach { edge -> name(edge, number) } }
    }

    private fun name(edge: Any, face: Int) {
        if (edge !in firsts) {
            firsts[edge] = face
        } else if (edge !in seconds) {
            seconds[edge] = face
        }
    }

    /** The number of the first face [edge] bounds, or -1. */
    fun first(edge: Any): Int = firsts[edge] ?: -1

    /** The number of the second face [edge] bounds, or -1. */
    fun second(edge: Any): Int = seconds[edge] ?: -1

    // Each face's triangles by the two corners of each of their sides, made for a face the first time a seam asks.
    private val sides = arrayOfNulls<HashMap<Long, Int>>(mesh.faces.size)

    /**
     * The normal of the triangle of face number [face] that has the side from [from] to [to], or null where it has none
     * such, or that triangle has no area.
     */
    fun triangleNormal(face: Int, from: Vec3, to: Vec3): Vec3? {
        val of = mesh.faces[face]
        val known = corners[face] ?: PlaceIndex(of.positions).also { corners[face] = it }
        val (p, q) = known.at(from) to known.at(to)
        if (p < 0 || q < 0) return null
        val bySide = sides[face] ?: HashMap<Long, Int>().also { made ->
            for (t in 0 until of.triangles.size / CORNERS) {
                for (which in 0 until CORNERS) {
                    made[sideKey(of.triangles[t * CORNERS + which], of.triangles[t * CORNERS + (which + 1) % CORNERS])] = t
                }
            }
            sides[face] = made
        }
        val t = bySide[sideKey(p, q)] ?: return null
        val a = of.positions[of.triangles[t * CORNERS]]
        val normal = (of.positions[of.triangles[t * CORNERS + 1]] - a) cross (of.positions[of.triangles[t * CORNERS + 2]] - a)
        return if (normal.length <= 0.0) null else normal.normalized()
    }

    private fun sideKey(a: Int, b: Int): Long = (minOf(a, b).toLong() shl INDEX_BITS) or maxOf(a, b).toLong()

    /**
     * Face number [face]'s corner at the point at [index] of [points], read from their numbers with no vector made, or -1
     * where it is no face or has no corner there.
     */
    fun cornerAt(face: Int, points: List<Vec3>, index: Int): Int {
        if (face < 0) return -1
        val known = corners[face] ?: PlaceIndex(mesh.faces[face].positions).also { corners[face] = it }
        return known.at(points.xAt(index), points.yAt(index), points.zAt(index))
    }

    /** Face number [face]'s normals at its corners, or none where it is no face. */
    fun normalsOf(face: Int): List<Vec3> = if (face < 0) emptyList() else mesh.faces[face].normals
}

/**
 * What finding a body's outlines works in, kept from face to face, and from body to body where one is given for them
 * all, and grown to the largest. Used by one thread at a time.
 */
internal class OutlineScratch {
    var normals = DoubleArray(0)
        private set
    var flat = BooleanArray(0)
        private set
    val sides = SideTable()

    /** What lies either side of the line being written. */
    val line = LineSides()

    /** Makes room for [triangles] triangles. */
    fun room(triangles: Int) {
        if (triangles * AXES > normals.size) normals = DoubleArray(triangles * AXES)
        if (triangles > flat.size) flat = BooleanArray(triangles)
    }
}

/**
 * The indices of [places] by place, the last of equal places: a table of numbers, with no entry or box made for a place.
 */
private class PlaceIndex(private val places: List<Vec3>) {
    private val mask: Int
    private val slots: IntArray

    init {
        var size = 1
        while (size < places.size * SLOTS_PER_PLACE) size = size shl 1
        mask = size - 1
        slots = IntArray(size) { -1 }
        for (index in places.indices) slots[slotOf(places.xAt(index), places.yAt(index), places.zAt(index))] = index
    }

    /** The index of [place], or -1 where it is none of the places. */
    fun at(place: Vec3): Int = slots[slotOf(place.x, place.y, place.z)]

    /** The index of the place at [x], [y] and [z], or -1 where it is none of the places. */
    fun at(x: Double, y: Double, z: Double): Int = slots[slotOf(x, y, z)]

    /**
     * The slot the place at [x], [y] and [z] is in, or the empty one it would go in: hashed and compared as a [Vec3] is,
     * read from the places' numbers with no vector made.
     */
    private fun slotOf(x: Double, y: Double, z: Double): Int {
        var slot = ((x.hashCode() * HASH_STEP + y.hashCode()) * HASH_STEP + z.hashCode()) and mask
        while (slots[slot] >= 0 && !placed(slots[slot], x, y, z)) slot = (slot + 1) and mask
        return slot
    }

    private fun placed(index: Int, x: Double, y: Double, z: Double): Boolean =
        places.xAt(index).compareTo(x) == 0 && places.yAt(index).compareTo(y) == 0 && places.zAt(index).compareTo(z) == 0

    private companion object {
        /** The step a data class's hash takes from one field to the next. */
        const val HASH_STEP = 31
    }
}

/**
 * The sides of a face's triangles waiting for the triangle on their other side: a side is given with its triangle, and
 * answers the triangle given with it before, if one waits. Held in arrays kept from face to face, grown to the largest.
 */
internal class SideTable {
    private var keys = LongArray(0)
    private var waiting = IntArray(0)
    private var mask = 0

    /** Empties the table, with room for [sides] sides. */
    fun clear(sides: Int) {
        // Two triangles share most sides, so half the sides given are new ones: a slot a side given leaves half empty.
        var slots = 1
        while (slots < sides) slots = slots shl 1
        if (slots > keys.size) {
            keys = LongArray(slots)
            waiting = IntArray(slots)
        }
        mask = slots - 1
        keys.fill(NO_SIDE, 0, slots)
    }

    /**
     * The triangle waiting at the side from corner [low] to corner [high], which then waits no longer; or -1 where none
     * does, and [triangle] waits there.
     */
    fun meet(low: Int, high: Int, triangle: Int): Int {
        val key = (low.toLong() shl INDEX_BITS) or high.toLong()
        var slot = (key * SPREAD ushr INDEX_BITS).toInt() and mask
        while (keys[slot] != NO_SIDE && keys[slot] != key) slot = (slot + 1) and mask
        if (keys[slot] == key && waiting[slot] >= 0) return waiting[slot].also { waiting[slot] = -1 }
        keys[slot] = key
        waiting[slot] = triangle
        return -1
    }

    private companion object {
        /** No side has this key: corners' indices are never negative. */
        const val NO_SIDE = -1L

        /** A large odd number that spreads keys over the slots. */
        const val SPREAD = -0x61c8864680b583ebL
    }
}
