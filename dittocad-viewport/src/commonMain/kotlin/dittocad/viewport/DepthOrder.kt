package dittocad.viewport

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3

/**
 * The scene as the viewport paints it: its faces' triangles and its edges' strokes, kept in a tree of the triangles'
 * planes, a binary space partition. For any eye the tree gives the order that paints them back to front, in time
 * linear in their number. Painted in that order each piece covers only what lies behind it, so the GPU draws the whole
 * view in one call and needs no depth buffer. Triangles and strokes that cross a plane are split along it, so the order
 * is exact for any arrangement, including bodies that overlap.
 */
class DepthOrder internal constructor(
    internal val mesh: PaintMesh,
    internal val strokes: List<Stroke>,
    /** Each face's colour by its id in the scene; index 0, the background's, is unused. */
    internal val colors: List<Rgb>,
    internal val tree: Tree,
    /** How far the scene reaches across, at least 1. */
    internal val size: Double,
    /** The face id of the first sheet; each sheet's is one more than the last's, after every body's. */
    private val firstSheet: Int = colors.size,
    /** The groups of bodies ordered apart, each with its own order, for the next scene to take where they are unchanged. */
    internal val pieces: List<Piece> = emptyList(),
) {
    val triangleCount: Int get() = mesh.triangleCount

    /** How many nodes the partition has. */
    internal val nodes: Int get() = tree.nodes

    /** The plane [node] splits space by, or null for a leaf. */
    internal fun plane(node: Int): PlaneOf? = tree.plane(node)

    /** Every triangle and stroke back to front from [viewer]: a triangle by its index, a stroke by -1 minus its index. */
    fun order(viewer: Viewer): IntArray = tree.order(viewer, IntArray(tree.items.size))

    /** [order] into [into], an array as long as there are triangles and strokes, kept from frame to frame. */
    internal fun order(viewer: Viewer, into: IntArray): IntArray = tree.order(viewer, into)

    /** How many triangles and strokes [order] puts in order. */
    internal val items: Int get() = tree.items.size

    /** Which sheet face id [face] is, from 0, or -1 for a body's face. */
    internal fun sheetOf(face: Int): Int = if (face >= firstSheet) face - firstSheet else -1

    /**
     * The order of this scene moved by the rigid [transform]: every triangle, stroke and plane moved, the tree as it
     * was. A partition is about where things are from one another, which a rigid motion keeps; so a group of bodies
     * moved together keeps its order, and is never partitioned again (the Wabeco group, 290k triangles).
     */
    internal fun moved(transform: Transform): DepthOrder {
        // Planes shared by triangles and the tree's nodes stay shared, each moved once.
        val planesMoved = HashMap<PlaneOf, PlaneOf>()
        val move = { plane: PlaneOf ->
            planesMoved.getOrPut(plane) {
                val normal = transform.direction(plane.normal)
                PlaneOf(normal, plane.offset + (normal dot transform.translation))
            }
        }
        val movedTree = Tree(tree.planes.map { it?.let(move) }, tree.front, tree.back, tree.starts, tree.ends, tree.items)
        return DepthOrder(PaintMesh.moved(mesh, transform, move), strokes.map { it.moved(transform) }, colors, movedTree, size, firstSheet)
    }

    companion object {
        /**
         * [scene]'s faces and edges, with [sheets] to see through, ready to paint in order from any eye. Bodies that
         * planes square to the axes keep apart are ordered apart and put together under those planes; each group of
         * them unchanged since [previous] keeps the order it had there, so a change orders again only what it changed.
         */
        fun of(scene: Scene, sheets: List<Sheet> = emptyList(), previous: DepthOrder? = null): DepthOrder =
            if (sheets.isEmpty()) Stitching(scene, previous?.pieces.orEmpty()).build() else Partition(scene, sheets).build()
    }
}

/**
 * The partition itself. Node n splits space by its plane, unless it is a leaf; [front] and [back] hold its children,
 * -1 where there is none, and items [starts] to [ends] of [items] are what lies on its plane, painted between the two
 * sides: triangles by index, then strokes as -1 minus their index. The root is node 0.
 */
internal class Tree(
    internal val planes: List<PlaneOf?>,
    internal val front: IntArray,
    internal val back: IntArray,
    internal val starts: IntArray,
    internal val ends: IntArray,
    internal val items: IntArray,
) {
    val nodes: Int get() = planes.size

    fun plane(node: Int): PlaneOf? = planes[node]

    /** Every item back to front from [viewer], into [order], as long as [items]. */
    fun order(viewer: Viewer, order: IntArray): IntArray {
        var count = 0
        val pending = Ints()
        pending.add(0)
        while (pending.size > 0) {
            val next = pending.removeLast()
            // A node is pending as itself while its sides are still to sort, and as -1 minus itself once only its
            // own items are left to paint.
            val node = if (next < 0) -1 - next else next
            val plane = planes[node]
            if (next < 0 || plane == null) {
                for (item in starts[node] until ends[node]) order[count++] = items[item]
            } else {
                val eyeInFront = viewer.over(plane) >= 0.0
                val near = if (eyeInFront) front[node] else back[node]
                val far = if (eyeInFront) back[node] else front[node]
                if (near >= 0) pending.add(near)
                pending.add(-1 - node)
                if (far >= 0) pending.add(far)
            }
        }
        return order
    }
}

/** A [Tree] being grown: each node is made empty, so its parent can name it, and filled when its turn comes. */
internal class TreeBuilder {
    private val planes = mutableListOf<PlaneOf?>()
    private val front = Ints()
    private val back = Ints()
    private val starts = Ints()
    private val ends = Ints()
    private val items = Ints()

    /** A new node, to be filled by [fill]. */
    fun node(): Int {
        planes.add(null)
        front.add(-1)
        back.add(-1)
        starts.add(0)
        ends.add(0)
        return planes.size - 1
    }

    /** Gives [node] its [plane], null for a leaf, its front and back children, -1 for none, and what lies on it. */
    fun fill(node: Int, plane: PlaneOf?, sides: Pair<Int, Int>, own: Ints) {
        planes[node] = plane
        front[node] = sides.first
        back[node] = sides.second
        starts[node] = items.size
        for (index in 0 until own.size) items.add(own[index])
        ends[node] = items.size
    }

    fun build(): Tree = Tree(planes.toList(), front.toArray(), back.toArray(), starts.toArray(), ends.toArray(), items.toArray())
}
