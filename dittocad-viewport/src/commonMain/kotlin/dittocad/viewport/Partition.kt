package dittocad.viewport

import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.EdgePolyline
import dittocad.kernel.mesh.FaceMesh
import kotlin.math.abs
import kotlin.math.max

/**
 * Builds a [DepthOrder] from a scene and [sheets] to see through: every face's triangles, every edge's strokes and every
 * sheet's triangles, then the tree, one node at a time from a queue, so that no scene, however deep its tree, can
 * overflow the stack.
 */
internal class Partition(private val scene: Scene, private val sheets: List<Sheet> = emptyList()) {
    private val mesh = PaintMesh()
    private val strokes = mutableListOf<Stroke>()
    private val colors = mutableListOf(Rgb(0, 0, 0))
    private val size = sceneSize(scene)

    // Points this near a plane are on it: far below anything a mesh can show, far above the rounding of the planes.
    private val flat = size * FLAT

    // How far an edge's stroke is set off outwards from its faces: well clear of flat, and far below a pixel.
    private val nudge = size * NUDGE

    // A stroke this near a plane all along lies along it: an edge of a face in that plane, set off from it.
    private val alongside = nudge * ALONG

    fun build(): DepthOrder {
        scene.bodies.forEach(::add)
        // The sheets' faces come after every body's, one each.
        val firstSheet = colors.size
        sheets.forEach(::add)
        val tree = TreeBuilder()
        val queue = ArrayDeque<Work>()
        val root = tree.node()
        val triangles = Ints(mesh.triangleCount).also { all -> repeat(mesh.triangleCount, all::add) }
        val edges = Ints(strokes.size).also { all -> repeat(strokes.size, all::add) }
        queue.addLast(Work(root, triangles, edges))
        while (queue.isNotEmpty()) split(queue.removeLast(), tree, queue)
        return DepthOrder(mesh, strokes.toList(), colors.toList(), tree.build(), size, firstSheet)
    }

    /** A node to fill, with the triangles and strokes in its part of space. */
    private class Work(val node: Int, val triangles: Ints, val strokes: Ints)

    /** What one plane sorts: what lies on it, in front of it and behind it. */
    private class Sides {
        val on = Ints()
        val front = Ints()
        val back = Ints()
        val frontStrokes = Ints()
        val backStrokes = Ints()
    }

    private fun split(work: Work, tree: TreeBuilder, queue: ArrayDeque<Work>) {
        if (work.triangles.size == 0) {
            val own = Ints(work.strokes.size).also { codes -> for (s in 0 until work.strokes.size) codes.add(-1 - work.strokes[s]) }
            tree.fill(work.node, null, -1 to -1, own)
            return
        }
        val plane = mesh.plane(splitter(work.triangles))
        val sides = Sides()
        for (index in 0 until work.triangles.size) sortTriangle(work.triangles[index], plane, sides)
        // Strokes on the plane are painted after its triangles, over them.
        for (index in 0 until work.strokes.size) sortStroke(work.strokes[index], plane, work.node, sides)
        val front = child(sides.front, sides.frontStrokes, tree, queue)
        val back = child(sides.back, sides.backStrokes, tree, queue)
        tree.fill(work.node, plane, front to back, sides.on)
    }

    private fun child(triangles: Ints, strokes: Ints, tree: TreeBuilder, queue: ArrayDeque<Work>): Int {
        if (triangles.size == 0 && strokes.size == 0) return -1
        return tree.node().also { queue.addLast(Work(it, triangles, strokes)) }
    }

    /**
     * The triangle whose plane splits [triangles] best: few splits, many triangles on it, sides of like size. A flat
     * face's plane takes all its triangles at once, so faces are cut along their own planes first.
     */
    private fun splitter(triangles: Ints): Int {
        // A few triangles are split by any of their planes about as well: choosing costs more than it saves.
        val candidates = (triangles.size / PER_CANDIDATE).coerceIn(1, CANDIDATES)
        if (candidates == 1) return triangles[0]
        val step = max(1, triangles.size / candidates)
        var best = triangles[0]
        var bestScore = Int.MAX_VALUE
        for (index in 0 until triangles.size step step) {
            val score = score(mesh.plane(triangles[index]), triangles)
            if (score < bestScore) {
                best = triangles[index]
                bestScore = score
            }
        }
        return best
    }

    private fun score(plane: PlaneOf, triangles: Ints): Int {
        val step = max(1, triangles.size / SAMPLE)
        var front = 0
        var back = 0
        var on = 0
        var splits = 0
        for (index in 0 until triangles.size step step) {
            when (sideOf(triangles[index], plane)) {
                Side.ON -> on++
                Side.FRONT -> front++
                Side.BACK -> back++
                Side.ACROSS -> splits++
            }
        }
        return SPLIT_COST * splits - on + abs(front - back)
    }

    private enum class Side { ON, FRONT, BACK, ACROSS }

    // The distances of the triangle being sorted, written anew for each: nothing is made per triangle.
    private val corners = DoubleArray(PaintMesh.CORNERS)

    private fun distances(triangle: Int, plane: PlaneOf): DoubleArray {
        for (which in 0 until PaintMesh.CORNERS) {
            val corner = mesh.corner(triangle, which)
            val distance = plane.distance(mesh.placeAxis(corner, 0), mesh.placeAxis(corner, 1), mesh.placeAxis(corner, 2))
            corners[which] = if (abs(distance) <= flat) 0.0 else distance
        }
        return corners
    }

    private fun sideOf(triangle: Int, plane: PlaneOf): Side = sideOf(distances(triangle, plane))

    private fun sideOf(distances: DoubleArray): Side {
        var front = false
        var back = false
        for (distance in distances) {
            if (distance > 0.0) front = true
            if (distance < 0.0) back = true
        }
        return when {
            front && back -> Side.ACROSS
            front -> Side.FRONT
            back -> Side.BACK
            else -> Side.ON
        }
    }

    private fun sortTriangle(triangle: Int, plane: PlaneOf, sides: Sides) {
        val distances = distances(triangle, plane)
        when (sideOf(distances)) {
            Side.ON -> sides.on.add(triangle)
            Side.FRONT -> sides.front.add(triangle)
            Side.BACK -> sides.back.add(triangle)
            Side.ACROSS -> cut(triangle, distances, sides)
        }
    }

    /** Splits [triangle] along the plane its corners are [distances] from, into triangles on either side. */
    private fun cut(triangle: Int, distances: DoubleArray, sides: Sides) {
        val front = Ints(CUT_CORNERS)
        val back = Ints(CUT_CORNERS)
        for (which in 0 until PaintMesh.CORNERS) {
            val next = (which + 1) % PaintMesh.CORNERS
            val here = mesh.corner(triangle, which)
            val (a, b) = distances[which] to distances[next]
            if (a >= 0.0) front.add(here)
            if (a <= 0.0) back.add(here)
            // Strictly either side: a corner on the plane is on both sides already.
            if (a * b < 0.0) {
                val crossing = mesh.addBetween(here, mesh.corner(triangle, next), a / (a - b))
                front.add(crossing)
                back.add(crossing)
            }
        }
        fan(front, mesh.plane(triangle), sides.front)
        fan(back, mesh.plane(triangle), sides.back)
    }

    private fun fan(polygon: Ints, plane: PlaneOf, into: Ints) {
        for (index in 1 until polygon.size - 1) into.add(mesh.addTriangle(polygon[0], polygon[index], polygon[index + 1], plane))
    }

    /**
     * Sorts a stroke by [node]'s [plane]. One that lies along the plane, set off a hair, goes to the side it is on, and
     * a copy of it to the other side. The one on the eye's side is painted: so an edge is painted after the faces it
     * bounds, over both, even where one of them is turned away and the side it is set off to is the far one; and under
     * whatever is in front of it on the eye's side. Where the plane is seen edge-on, the line drawn along it shows on
     * both sides on the screen, and each half is painted in its own place in the order.
     */
    private fun sortStroke(index: Int, plane: PlaneOf, node: Int, sides: Sides) {
        val stroke = strokes[index]
        val a = plane.distance(stroke.from).let { if (abs(it) <= flat) 0.0 else it }
        val b = plane.distance(stroke.to).let { if (abs(it) <= flat) 0.0 else it }
        when {
            a == 0.0 && b == 0.0 -> sides.on.add(-1 - index)
            abs(a) <= alongside && abs(b) <= alongside -> {
                val front = a + b >= 0.0
                twoWays(index, stroke.along(node, front), stroke.along(node, !front), front, sides)
            }
            a >= 0.0 && b >= 0.0 -> sides.frontStrokes.add(endingOn(index, a, b, node))
            a <= 0.0 && b <= 0.0 -> sides.backStrokes.add(endingOn(index, a, b, node))
            else -> stroke.splitAt(a / (a - b)).let { (first, second) -> twoWays(index, first, second, a > 0.0, sides) }
        }
    }

    /** Puts [here] at [index] on the front, or the back where not [inFront], and [there] on the other side. */
    private fun twoWays(index: Int, here: Stroke, there: Stroke, inFront: Boolean, sides: Sides) {
        strokes[index] = here
        strokes.add(there)
        (if (inFront) sides.frontStrokes else sides.backStrokes).add(index)
        (if (inFront) sides.backStrokes else sides.frontStrokes).add(strokes.size - 1)
    }

    /** [index], its stroke marked where a squared-off end of it, [a] and [b] from [node]'s plane, is on the plane. */
    private fun endingOn(index: Int, a: Double, b: Double, node: Int): Int {
        var stroke = strokes[index]
        if (stroke.capsFrom && abs(a) <= alongside) stroke = stroke.ending(node, atFrom = true)
        if (stroke.capsTo && abs(b) <= alongside) stroke = stroke.ending(node, atFrom = false)
        strokes[index] = stroke
        return index
    }

    private fun add(body: SceneBody) {
        val outward = outwardNormals(body)
        val ids = body.mesh.faces.associate { face -> face.face to colors.size.also { colors.add(body.colorOf(face.face)) } }
        body.mesh.faces.forEach { face -> addFace(face, ids.getValue(face.face)) }
        val facesOfEdge = body.mesh.faces.flatMap { face -> face.face.edges.map { it to ids.getValue(face.face) } }
            .groupBy({ it.first }, { it.second })
        body.mesh.edges.forEach { polyline -> addEdge(polyline, facesOfEdge[polyline.edge].orEmpty().toIntArray(), outward) }
    }

    /**
     * A sheet as a face of its own, its colour from the look: each triangle twice, wound both ways, so it is seen from
     * either side; no strokes, so it has no edges.
     */
    private fun add(sheet: Sheet) {
        val id = colors.size.also { colors.add(Rgb(0, 0, 0)) }
        for (t in sheet.triangles.indices step PaintMesh.CORNERS) {
            val (a, b, c) = Triple(
                sheet.corners[sheet.triangles[t]],
                sheet.corners[sheet.triangles[t + 1]],
                sheet.corners[
                    sheet.triangles[
                        t +
                            2,
                    ],
                ],
            )
            val normal = (b - a) cross (c - a)
            if (normal.length <= flat * flat) continue
            val unit = normal.normalized()
            val corners = (0 until PaintMesh.CORNERS).map { which ->
                val at = sheet.triangles[t + which]
                mesh.addCorner(sheet.corners[at], unit, id, sheet.fades[at])
            }
            mesh.addTriangle(corners[0], corners[1], corners[2], PlaneOf(unit, unit dot a))
            mesh.addTriangle(corners[0], corners[2], corners[1], PlaneOf(-unit, -unit dot a))
        }
    }

    private fun addFace(face: FaceMesh, id: Int) {
        val first = mesh.cornerCount
        face.positions.forEachIndexed { index, place -> mesh.addCorner(place, face.normals[index], id) }
        val triangles = Ints(face.triangles.size / PaintMesh.CORNERS)
        for (t in face.triangles.indices step PaintMesh.CORNERS) {
            val (a, b, c) = Triple(first + face.triangles[t], first + face.triangles[t + 1], first + face.triangles[t + 2])
            val normal = (mesh.place(b) - mesh.place(a)) cross (mesh.place(c) - mesh.place(a))
            // A triangle with no area covers no pixel; it is left out rather than given a plane it does not have.
            if (normal.length > flat * flat) {
                val unit = normal.normalized()
                triangles.add(mesh.addTriangle(a, b, c, PlaneOf(unit, unit dot mesh.place(a))))
            }
        }
        addOutlines(triangles, id)
    }

    /** The strokes between the triangles of a curved face, each drawn where it outlines the face from the eye. */
    private fun addOutlines(triangles: Ints, face: Int) {
        val firstBySide = HashMap<Long, Int>()
        for (index in 0 until triangles.size) {
            val triangle = triangles[index]
            for (which in 0 until PaintMesh.CORNERS) {
                val a = mesh.corner(triangle, which)
                val b = mesh.corner(triangle, (which + 1) % PaintMesh.CORNERS)
                val key = minOf(a, b).toLong() shl Int.SIZE_BITS or maxOf(a, b).toLong()
                val other = firstBySide.remove(key)
                if (other == null) {
                    firstBySide[key] = triangle
                } else {
                    addOutline(a, b, mesh.plane(other).normal, mesh.plane(triangle).normal, face)
                }
            }
        }
    }

    private fun addOutline(a: Int, b: Int, one: Vec3, other: Vec3, face: Int) {
        if ((one dot other) > FLAT_TURN) return
        val from = mesh.place(a) + mesh.normal(a) * nudge
        val to = mesh.place(b) + mesh.normal(b) * nudge
        strokes.add(Stroke(from, to, capsFrom = false, capsTo = false, faces = intArrayOf(face), turning = one to other))
    }

    private fun addEdge(polyline: EdgePolyline, faces: IntArray, outward: Map<Vec3, Vec3>) {
        val points = polyline.points.map { it + (outward[it] ?: Vec3.ZERO) * nudge }
        for (index in 0 until points.size - 1) {
            strokes.add(Stroke(points[index], points[index + 1], index == 0, index == points.size - 2, faces, turning = null))
        }
    }

    private companion object {
        const val FLAT = 1e-9
        const val NUDGE = 1e-6
        const val ALONG = 2.0
        const val CANDIDATES = 8

        // How many triangles a node holds for each plane tried as its splitter, up to [CANDIDATES].
        const val PER_CANDIDATE = 64
        const val SAMPLE = 128
        const val SPLIT_COST = 6
        const val CUT_CORNERS = 4

        // Neighbouring triangles turned by less than this, as a cosine, are taken as flat: no outline between them.
        const val FLAT_TURN = 1.0 - 1e-9

        fun sceneSize(scene: Scene): Double {
            val bounds = scene.bodies.map { it.body.bounds }
            if (bounds.isEmpty()) return 1.0
            val low = Vec3(bounds.minOf { it.min.x }, bounds.minOf { it.min.y }, bounds.minOf { it.min.z })
            val high = Vec3(bounds.maxOf { it.max.x }, bounds.maxOf { it.max.y }, bounds.maxOf { it.max.z })
            return (high - low).length.coerceAtLeast(1.0)
        }

        /** Each point of [body]'s meshes with the direction out of the body there: its faces' normals, averaged. */
        fun outwardNormals(body: SceneBody): Map<Vec3, Vec3> {
            val sums = HashMap<Vec3, Vec3>()
            body.mesh.faces.forEach { face ->
                face.positions.forEachIndexed { index, place -> sums[place] = (sums[place] ?: Vec3.ZERO) + face.normals[index] }
            }
            return sums.mapValues { (_, sum) -> if (sum.length > 0.0) sum.normalized() else Vec3.ZERO }
        }
    }
}
