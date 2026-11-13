package dittocad.render

import de.fabmax.kool.scene.Mesh
import de.fabmax.kool.scene.MeshInstanceList
import de.fabmax.kool.scene.geometry.IndexedVertexList
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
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
            for (index in face.positions.indices) {
                val place = face.positions[index]
                val normal = face.normals[index]
                geometry.addVertex {
                    set(FaceCorner.position, place.x.toFloat(), place.y.toFloat(), place.z.toFloat())
                    set(FaceCorner.normal, normal.x.toFloat(), normal.y.toFloat(), normal.z.toFloat())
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
            for (index in 0 until edge.points.size - 1) {
                val from = edge.points[index]
                sides.a(a, bounded.normalAt(a, from))
                sides.b(b, bounded.normalAt(b, from))
                line(from, edge.points[index + 1], sides)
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
        for (t in 0 until count) {
            val p = face.positions[triangles[t * CORNERS]]
            val q = face.positions[triangles[t * CORNERS + 1]]
            val r = face.positions[triangles[t * CORNERS + 2]]
            val x = (q.y - p.y) * (r.z - p.z) - (q.z - p.z) * (r.y - p.y)
            val y = (q.z - p.z) * (r.x - p.x) - (q.x - p.x) * (r.z - p.z)
            val z = (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)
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
                    line(face.positions[from], face.positions[to], scratch.line)
                }
            }
        }
    }

    /** A line from [from] to [to], with what lies either side of it ([sides]): one instance of the strip lines are drawn as. */
    private fun MeshInstanceList<LineCorner>.line(from: Vec3, to: Vec3, sides: LineSides) {
        addInstance {
            set(LineCorner.at, from.x.toFloat(), from.y.toFloat(), from.z.toFloat())
            set(LineCorner.other, to.x.toFloat(), to.y.toFloat(), to.z.toFloat())
            set(LineCorner.faceA, sides.faceA)
            set(LineCorner.faceB, sides.faceB)
            set(LineCorner.turnA, sides.turnA[0], sides.turnA[1], sides.turnA[2])
            set(LineCorner.turnB, sides.turnB[0], sides.turnB[1], sides.turnB[2])
            set(LineCorner.slot, sides.slot)
            set(
                LineCorner.outline,
                if (sides.outline) {
                    1f
                } else if (sides.smooth) {
                    TANGENT_EDGE
                } else {
                    0f
                },
            )
        }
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

    /** The first face is number [face], its normal there [normal]; none where [face] is negative or it has no normal there. */
    fun a(face: Int, normal: Vec3?) {
        faceA = face.toFloat()
        put(turnA, normal)
    }

    /** The second face, as [a] takes the first. */
    fun b(face: Int, normal: Vec3?) {
        faceB = face.toFloat()
        put(turnB, normal)
        smooth = faceA >= 0f && face >= 0 && normal != null &&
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

    /** Face number [face]'s normal at [place], or null where it is no face or has no corner there. */
    fun normalAt(face: Int, place: Vec3): Vec3? {
        if (face < 0) return null
        val known = corners[face] ?: PlaceIndex(mesh.faces[face].positions).also { corners[face] = it }
        val corner = known.at(place)
        return if (corner < 0) null else mesh.faces[face].normals[corner]
    }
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
        for (index in places.indices) slots[slotOf(places[index])] = index
    }

    /** The index of [place], or -1 where it is none of the places. */
    fun at(place: Vec3): Int = slots[slotOf(place)]

    /** The slot [place] is in, or the empty one it would go in. */
    private fun slotOf(place: Vec3): Int {
        var slot = place.hashCode() and mask
        while (slots[slot] >= 0 && places[slots[slot]] != place) slot = (slot + 1) and mask
        return slot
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
