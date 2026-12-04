package dittocad.exchange.mesh

import dittocad.exchange.step.Colour
import dittocad.exchange.step.StepException
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.numbers
import dittocad.kernel.mesh.packed
import dittocad.kernel.mesh.pointsOf
import dittocad.kernel.topology.Body
import dittocad.numbers.Message

/**
 * A volume to print, under the name it is known by, in the [group] it is printed with (its part's name, where a file
 * holds whole parts) and its [colour], where it was given one.
 */
class MeshSolid(val name: String, val body: Body, val group: String? = null, val colour: Colour? = null)

/**
 * A volume's triangles for a printer: its faces meshed as finely as asked ([MeshFineness]), each point where faces meet
 * kept once, so the mesh is closed: every edge of it is shared by two triangles, run opposite ways. Triangles wind
 * counterclockwise about the outward normal. Its [group] and [colour] are its volume's ([MeshSolid]).
 */
class SolidMesh private constructor(
    val name: String,
    // Its points and corners where it holds them; null where they are kept on a shelf, [shelved], and read back as asked.
    private val heldPoints: List<Vec3>?,
    private val heldCorners: PackedCorners?,
    private val shelved: MeshShelf.Shelved?,
    // How many corners it has, however they are kept.
    private val cornerCount: Int,
    val group: String? = null,
    val colour: Colour? = null,
) {
    private constructor(name: String, points: List<Vec3>, corners: PackedCorners, group: String?, colour: Colour?) :
        this(name, points, corners, null, corners.count, group, colour)

    constructor(name: String, points: List<Vec3>, triangles: IntArray, group: String? = null, colour: Colour? = null) :
        this(name, points, PackedCorners.of(triangles), group, colour)

    /** Its points, each the corner of some triangles: read back anew at each ask where it is kept on a shelf. */
    val points: List<Vec3> get() = heldPoints ?: pointsOf(checkNotNull(shelved).points())

    private val corners: PackedCorners get() = heldCorners ?: PackedCorners(checkNotNull(shelved).corners(), cornerCount)

    /** How many triangles it has. */
    val triangleCount: Int get() = cornerCount / CORNERS

    /**
     * Its triangles' corners, three to a triangle, each the index of its point: made anew from how they are kept
     * ([PackedCorners]) at each call, so a writer reads them once.
     */
    fun triangles(): IntArray = corners.all()

    /** Whether its points and corners are kept on a shelf, not in it. */
    val onShelf: Boolean get() = shelved != null

    /**
     * The same mesh with its points and corners kept on [shelf] and read back whole as a writer asks: itself where they
     * are on one already, or where [shelf] cannot keep them. The meshes made ahead for Print held 38 MB of the RC
     * buggy's at rest (2026-12-03).
     */
    fun shelvedOn(shelf: MeshShelf): SolidMesh {
        val (points, corners) = (heldPoints ?: return this) to checkNotNull(heldCorners)
        val kept = shelf.keep(points.numbers(), corners.bytes) ?: return this
        return SolidMesh(name, null, null, kept, cornerCount, group, colour)
    }

    /** The volume the triangles enclose, by the divergence theorem: what a printer will fill. */
    val volume: Double get() = triangles().let { triangles ->
        val points = points
        (triangles.indices step CORNERS).sumOf { t ->
            val (a, b, c) = (0..2).map { points[triangles[t + it]] }
            (a dot (b cross c)) / SIX
        }
    }

    /**
     * The mesh moved by [placement], as its part stands in the document: its points read through the motion as they are
     * written, none copied, and its triangles the same, so a part placed many times holds its mesh once. A placement in
     * a mirror turns each triangle round as well, so they still wind about the outward normal: those corners made anew.
     */
    fun placed(placement: Transform): SolidMesh = when {
        placement == Transform.IDENTITY -> this
        placement.reflects -> SolidMesh(name, PlacedPoints(points, placement), turnedRound(triangles()), group, colour)
        else -> SolidMesh(name, PlacedPoints(points, placement), corners, group, colour)
    }

    /** The same mesh, its points and triangles shared, under [name] in [group] and [colour]: another use of the same volume. */
    fun named(name: String, group: String?, colour: Colour?): SolidMesh =
        SolidMesh(name, heldPoints, heldCorners, shelved, cornerCount, group, colour)

    companion object {
        /** How many volumes have been meshed: work, counted and never timed. */
        var meshed = 0L
            private set

        /** [solid]'s mesh as fine as [fineness], or why it cannot be meshed. */
        fun of(solid: MeshSolid, fineness: MeshFineness): SolidMesh {
            meshed++
            val tessellator = Tessellator(
                fineness.deviation,
                fineness.turn,
                longestSide = fineness.longestSide,
                normalTurn = fineness.turn,
            )
            val mesh = when (val outcome = tessellator.mesh(solid.body)) {
                is Outcome.Done -> outcome.value
                is Outcome.Failed -> throw StepException(Message.of("${solid.name} cannot be meshed: ") + outcome.failure.said)
            }
            // Neighbouring faces divide their shared edge alike, but each face's mesh places the points through its own
            // surface, so the same point can differ in its last bits: points this close are one.
            val welding = Welding(mesh.faces.sumOf { it.positions.size })
            val triangles = IntArray(mesh.faces.sumOf { it.triangles.size })
            var at = 0
            for (face in mesh.faces) for (corner in face.triangles) triangles[at++] = welding.index(face.positions[corner])
            // Kept as numbers once welded: a print's meshes are kept for the next.
            return SolidMesh(solid.name, welding.points.packed(), triangles, solid.group, solid.colour)
        }

        private const val SIX = 6.0
    }
}

/** How many corners a triangle has: what a mesh's corners are read in. */
internal const val CORNERS = 3

/** [source]'s points moved by [placement], each moved as it is read: no point copied. */
private class PlacedPoints(private val source: List<Vec3>, private val placement: Transform) :
    AbstractList<Vec3>(),
    RandomAccess {
    override val size: Int get() = source.size

    override fun get(index: Int): Vec3 = placement.point(source[index])
}

/**
 * Points kept once each, any two within [WELD] millimetres taken as one, found through a grid of cells that size: each
 * cell's points a chain in order, the cells in a table open on its own numbers. Nothing boxed or made for a point but
 * the point: a print's meshing of the RC buggy made 3.8 GB of cell keys and lists for the collector (2026-12-03).
 */
private class Welding(corners: Int) {
    val points = ArrayList<Vec3>(corners)

    // The table of cells, [cellCount] of them: each slot's cell, and its first and last point, -1 where the slot is free.
    // As many slots as twice the corners welded, to a power of two: a cell a point at most, and the table half full.
    private val slots = (corners.coerceAtLeast(1) * 2).takeHighestOneBit() shl 1
    private var xs = LongArray(slots)
    private var ys = LongArray(slots)
    private var zs = LongArray(slots)
    private var firsts = IntArray(slots) { -1 }
    private var lasts = IntArray(slots)
    private var cellCount = 0

    // The point after each in its cell's chain, -1 at its end.
    private var nexts = IntArray(corners.coerceAtLeast(1))

    private fun cell(v: Double) = kotlin.math.floor(v / WELD).toLong()

    fun index(p: Vec3): Int {
        val x = cell(p.x)
        val y = cell(p.y)
        val z = cell(p.z)
        near(x, y, z, p)?.let { return it }
        val index = points.size
        points += p
        if (index == nexts.size) nexts = nexts.copyOf(index * 2)
        nexts[index] = -1
        var slot = slotOf(x, y, z)
        if (firsts[slot] < 0) {
            if ((cellCount + 1) * 2 > firsts.size) {
                grow()
                slot = slotOf(x, y, z)
            }
            xs[slot] = x
            ys[slot] = y
            zs[slot] = z
            firsts[slot] = index
            cellCount++
        } else {
            nexts[lasts[slot]] = index
        }
        lasts[slot] = index
        return index
    }

    /** The point within [WELD] of [p], in its cell at [x], [y], [z] or one beside it; null where none is. */
    private fun near(x: Long, y: Long, z: Long, p: Vec3): Int? {
        for (i in -1L..1L) {
            for (j in -1L..1L) {
                (-1L..1L).firstNotNullOfOrNull { k -> inCell(slotOf(x + i, y + j, z + k), p) }?.let { return it }
            }
        }
        return null
    }

    /** The point within [WELD] of [p] in the cell at [slot]; null where none is. */
    private fun inCell(slot: Int, p: Vec3): Int? {
        var point = firsts[slot]
        while (point >= 0) {
            if (points[point].distanceTo(p) <= WELD) return point
            point = nexts[point]
        }
        return null
    }

    /** The slot of the cell at [x], [y], [z]: its own, or the free one it would take. */
    private fun slotOf(x: Long, y: Long, z: Long): Int {
        val mask = firsts.size - 1
        var slot = (((x * MIX_X) xor (y * MIX_Y) xor (z * MIX_Z)) ushr Int.SIZE_BITS).toInt() and mask
        while (firsts[slot] >= 0 && !isCell(slot, x, y, z)) slot = (slot + 1) and mask
        return slot
    }

    private fun isCell(slot: Int, x: Long, y: Long, z: Long) = xs[slot] == x && ys[slot] == y && zs[slot] == z

    /** The table twice as big, every cell in it again. */
    private fun grow() {
        val (oldXs, oldYs, oldZs) = Triple(xs, ys, zs)
        val (oldFirsts, oldLasts) = firsts to lasts
        val size = oldFirsts.size * 2
        xs = LongArray(size)
        ys = LongArray(size)
        zs = LongArray(size)
        firsts = IntArray(size) { -1 }
        lasts = IntArray(size)
        for (old in oldFirsts.indices) {
            if (oldFirsts[old] < 0) continue
            val slot = slotOf(oldXs[old], oldYs[old], oldZs[old])
            xs[slot] = oldXs[old]
            ys[slot] = oldYs[old]
            zs[slot] = oldZs[old]
            firsts[slot] = oldFirsts[old]
            lasts[slot] = oldLasts[old]
        }
    }

    private companion object {
        /** A millionth of a millimetre: far finer than any mesh tolerance, far coarser than a double's last bits. */
        const val WELD = 1e-6

        // What spreads a cell's numbers over the table: odd constants, the product's high bits kept.
        const val MIX_X = -0x61c8864680b583ebL
        const val MIX_Y = -0x3d4d51c2d82b14b1L
        const val MIX_Z = 0x165667b19e3779f9L
    }
}

/** [triangles] each wound the other way: its second and third corners swapped. */
private fun turnedRound(triangles: IntArray): IntArray = triangles.also {
    for (t in it.indices step CORNERS) {
        val second = it[t + 1]
        it[t + 1] = it[t + 2]
        it[t + 2] = second
    }
}
