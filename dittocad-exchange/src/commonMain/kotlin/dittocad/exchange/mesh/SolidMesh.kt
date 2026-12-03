package dittocad.exchange.mesh

import dittocad.exchange.step.Colour
import dittocad.exchange.step.StepException
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.packed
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
    val points: List<Vec3>,
    private val corners: PackedCorners,
    val group: String? = null,
    val colour: Colour? = null,
) {
    constructor(name: String, points: List<Vec3>, triangles: IntArray, group: String? = null, colour: Colour? = null) :
        this(name, points, PackedCorners.of(triangles), group, colour)

    /** How many triangles it has. */
    val triangleCount: Int get() = corners.count / CORNERS

    /**
     * Its triangles' corners, three to a triangle, each the index of its point: made anew from how they are kept
     * ([PackedCorners]) at each call, so a writer reads them once.
     */
    fun triangles(): IntArray = corners.all()

    /** The volume the triangles enclose, by the divergence theorem: what a printer will fill. */
    val volume: Double get() = triangles().let { triangles ->
        (triangles.indices step CORNERS).sumOf { t ->
            val (a, b, c) = (0..2).map { points[triangles[t + it]] }
            (a dot (b cross c)) / SIX
        }
    }

    /**
     * The mesh moved rigidly by [placement], as its part stands in the document: its points read through the motion as
     * they are written, none copied, and its triangles the same, so a part placed many times holds its mesh once.
     */
    fun placed(placement: Transform): SolidMesh =
        if (placement == Transform.IDENTITY) this else SolidMesh(name, PlacedPoints(points, placement), corners, group, colour)

    /** The same mesh, its points and triangles shared, under [name] in [group] and [colour]: another use of the same volume. */
    fun named(name: String, group: String?, colour: Colour?): SolidMesh = SolidMesh(name, points, corners, group, colour)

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
            val welding = Welding()
            val triangles = mesh.faces.flatMap { face -> face.triangles.map { corner -> welding.index(face.positions[corner]) } }
            // Kept as numbers once welded: a print's meshes are kept for the next.
            return SolidMesh(solid.name, welding.points.packed(), triangles.toIntArray(), solid.group, solid.colour)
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

/** Points kept once each, any two within [WELD] millimetres taken as one, found through a grid of cells that size. */
private class Welding {
    val points = ArrayList<Vec3>()
    private val cells = HashMap<Triple<Long, Long, Long>, MutableList<Int>>()

    private fun cell(v: Double) = kotlin.math.floor(v / WELD).toLong()

    fun index(p: Vec3): Int {
        val (x, y, z) = Triple(cell(p.x), cell(p.y), cell(p.z))
        for ((i, j, k) in NEIGHBOURS) {
            val found = cells[Triple(x + i, y + j, z + k)]?.firstOrNull { points[it].distanceTo(p) <= WELD }
            if (found != null) return found
        }
        return points.size.also {
            points += p
            cells.getOrPut(Triple(x, y, z)) { ArrayList() } += it
        }
    }

    private companion object {
        /** A millionth of a millimetre: far finer than any mesh tolerance, far coarser than a double's last bits. */
        const val WELD = 1e-6

        /** A cell and the 26 round it, as steps from it: a point within [WELD] of another lies in one of them. */
        val NEIGHBOURS = (-1L..1L).flatMap { i -> (-1L..1L).flatMap { j -> (-1L..1L).map { k -> Triple(i, j, k) } } }
    }
}
