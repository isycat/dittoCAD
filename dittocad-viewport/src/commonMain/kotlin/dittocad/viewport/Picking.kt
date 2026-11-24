package dittocad.viewport

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.nextUp

/**
 * Finds the face under the pointer: the nearest place a ray meets the display meshes, which is the face the viewport
 * shows there. A ray tests only the faces whose bounding boxes it passes through.
 */
class Picking(scene: Scene, previous: Picking? = null) {
    /** The mesh corners bounded, and the boxes and triangles rays were tested against. */
    val work = Work()

    // Each mesh's faces, bounded where they lie in it, taken from [previous]: a moved mesh's are its source's, searched
    // with the ray moved back. A part placed anew, as every other part is when a part is opened from the whole, bounds
    // nothing again (the RC buggy's 643 parts' faces bounded on the window's thread, 33 MB, 2026-11-19); and a mesh's
    // faces are bounded the first time a ray comes to it or [warm] does, off the window's thread, never as the picking
    // is made (the RC buggy's first result, 13 MB in one frame).
    //
    // A mesh new to the scene, as an edit's result is, keeps the faces of the meshes it replaces that it shares with
    // them, their boxes and their triangles' trees: an edit of one face of a large part bounds that face again, not the
    // part's every face as the first ray of each step of a drag looked (MiniSB's chamfer, 7 MB a step, 2026-11-24).
    private val bounded: Map<BodyMesh, BodyFaces> = HashMap<BodyMesh, BodyFaces>().also { made ->
        val sources = scene.bodies.mapTo(HashSet()) { it.mesh.motion?.source ?: it.mesh }
        val replaced = previous?.bounded?.filterKeys { it !in sources }?.values.orEmpty()
        val donated = if (replaced.isEmpty()) null else Donated(replaced.toList())
        for (body in scene.bodies) {
            val source = body.mesh.motion?.source ?: body.mesh
            if (source !in made) made[source] = previous?.bounded?.get(source) ?: BodyFaces(source, donated)
        }
    }

    /** A face's box and its triangles' tree, where made, as a mesh no longer drawn had them. */
    private class FaceBounds(val positions: List<Vec3>, val bounds: Aabb, val triangles: BoxTree?)

    /**
     * The faces of the meshes a picking's new meshes replace, each by its triangles, the array a face's mesh shares
     * with the mesh it is kept from ([dittocad.kernel.mesh.Tessellator.mesh]): found once, as the first new mesh is
     * bounded, for all of them.
     */
    private class Donated(private var from: List<BodyFaces>?) {
        val faces: Map<IntArray, FaceBounds> by lazy {
            HashMap<IntArray, FaceBounds>().also { into -> checkNotNull(from).forEach { it.donate(into) } }.also { from = null }
        }

        /** [mesh]'s box and tree as a replaced mesh had them, where it shares that mesh's points and triangles. */
        fun of(mesh: FaceMesh): FaceBounds? = faces[mesh.triangles]?.takeIf { it.positions === mesh.positions }
    }

    // Each body's faces once, in the scene's order, where it is drawn: a face found at the same distance as one before it
    // gives way to it. A body drawn as it was, by the same mesh, is the one [previous] placed, its box found once.
    // Looked for where it stood before first, as the scene keeps its order, and among them all only where it moved.
    private val bodies: List<Placed> = run {
        val before = previous?.bodies.orEmpty()
        val byId by lazy { before.associateBy { it.body.id } }
        scene.bodies.distinctBy { it.id }.mapIndexed { at, body ->
            val motion = body.mesh.motion
            val was = before.getOrNull(at)?.takeIf { it.body.id == body.id } ?: if (before.isEmpty()) null else byId[body.id]
            was?.takeIf { it.body.mesh === body.mesh } ?: Placed(body, bounded.getValue(motion?.source ?: body.mesh), motion?.transform)
        }
    }

    // Where each body's faces start in the scene's order, and the bodies with faces in a tree of their boxes: a ray asks
    // after the bodies it passes through, not after every body there is. Made as the first ray comes, never as the
    // picking is made: each step of a drag draws anew, and nothing is picked meanwhile (the RC buggy's thousands of
    // volumes, half a megabyte a step on the window's thread, 2026-11-19).
    private val starts: IntArray by lazy { bodies.runningFold(0) { at, body -> at + body.faces.count }.toIntArray() }
    private val drawn: IntArray by lazy { bodies.indices.filter { bodies[it].bounds != null }.toIntArray() }

    // The tree of the bodies' boxes [previous] searched, kept for the bodies drawn as they were: an edit of one part makes
    // a tree of its own bodies alone, never one of every part's again (the RC buggy's 642, a third of a megabyte each
    // step of a chamfer's drag as its sizes looked for what they stood over, 2026-11-20). Made again whole once those
    // gone from it and those beside it are more than a [CHANGED_SHARE]th of it.
    private val inherited: Grove? = previous?.let { it.groveMade ?: it.inherited }
    private var groveMade: Grove? = null

    /** How many bodies' boxes this picking has put in trees of its own, the first ray made them for. */
    var bodiesTreed = 0
        private set
    private val trees by lazy { treesOf(inherited).also { groveMade = it.kept } }

    /** Bodies in a tree of their boxes, each by its place in the tree's list. */
    private class Grove(val placed: List<Placed>, val tree: BoxTree)

    /** The bodies with faces in trees: [kept], each of its bodies where it is in this scene, or -1; and the rest's own. */
    private class Trees(val kept: Grove, val keptAt: IntArray, val rest: BoxTree?, val restAt: IntArray)

    private fun treesOf(grove: Grove?): Trees {
        if (grove != null) {
            // Each body drawn marked with where it is drawn here, as no map of them is made: a body shared with a picking
            // before is marked anew, that picking's trees made as its first ray came.
            val token = Any()
            drawn.forEach { bodies[it].mark(token, it) }
            val keptAt = IntArray(grove.placed.size) { grove.placed[it].at(token) }
            val inGrove = BooleanArray(bodies.size).also { inIt -> keptAt.forEach { if (it >= 0) inIt[it] = true } }
            val restAt = drawn.filter { !inGrove[it] }.toIntArray()
            if (keptAt.count { it < 0 } + restAt.size <= grove.placed.size / CHANGED_SHARE) {
                bodiesTreed = restAt.size
                val rest = restAt.takeIf { it.isNotEmpty() }?.let { BoxTree(it.map { body -> checkNotNull(bodies[body].bounds) }) }
                return Trees(grove, keptAt, rest, restAt)
            }
        }
        val placed = drawn.map { bodies[it] }
        bodiesTreed = placed.size
        return Trees(Grove(placed, BoxTree(placed.map { checkNotNull(it.bounds) })), drawn, null, IntArray(0))
    }

    /**
     * A mesh's faces, each by its place in the mesh, bounded, in a tree a ray finds those it passes through by: bounded
     * the first time they are asked for, the mesh's own box about them all known before.
     */
    private class BodyFaces(private val mesh: BodyMesh, private var donated: Donated? = null) {
        /** How many faces it has with any points. */
        val count = mesh.faces.count { it.positions.isNotEmpty() }

        // About all its faces, as the mesh's own box is; null for a mesh with none.
        val bounds: Aabb? get() = mesh.box

        // Made by whichever thread asks first; two at once make the same, and either is kept.
        private var made: Made? = null

        /**
         * Its faces bounded, bounded now where they were not and no mesh it replaced had them, the points bounded
         * added to [work].
         */
        fun made(work: Work): Made = made ?: run {
            val kept = donated
            val faces = mesh.faces.mapIndexedNotNull { index, face ->
                if (face.positions.isEmpty()) return@mapIndexedNotNull null
                val was = kept?.of(face)
                if (was == null) work.add(face.positions.size)
                Triple(index, face, was?.bounds ?: boundsOf(face.positions))
            }
            Made(faces) { kept?.of(it)?.triangles }.also {
                made = it
                donated = null
            }
        }

        /** Its faces' boxes and the trees of their triangles made so far, each by its triangles, into [into]. */
        fun donate(into: MutableMap<IntArray, FaceBounds>) {
            val made = made ?: return
            made.faces.forEachIndexed { index, (_, face, bounds) ->
                into[face.triangles] = FaceBounds(face.positions, bounds, made.treeMade(index))
            }
        }

        class Made(val faces: List<Triple<Int, FaceMesh, Aabb>>, kept: (FaceMesh) -> BoxTree?) {
            val tree = BoxTree(faces.map { it.third })

            // A large face's triangles in a tree of their own, made the first time a ray reaches the face, or kept from
            // the mesh it replaces.
            private val triangleTrees = Array(faces.size) { kept(faces[it].second) }

            /** The tree of face [index]'s triangles, where it has been made. */
            fun treeMade(index: Int): BoxTree? = triangleTrees[index]

            /** The tree of face [index]'s triangles, or null where it has too few for one to help. */
            fun trianglesOf(index: Int, work: Work): BoxTree? {
                val mesh = faces[index].second
                if (mesh.triangles.size / CORNERS <= FEW) return null
                triangleTrees[index]?.let { return it }
                // Each triangle's box written straight into the tree's numbers: a box and a list of its corners for each
                // were most of what bounding an edit's faces made (2026-11-24).
                val count = mesh.triangles.size / CORNERS
                val lows = DoubleArray(count * BoxTree.AXES) { Double.POSITIVE_INFINITY }
                val highs = DoubleArray(count * BoxTree.AXES) { Double.NEGATIVE_INFINITY }
                for (t in 0 until count) {
                    for (corner in 0 until CORNERS) {
                        widen(lows, highs, t * BoxTree.AXES, mesh.positions[mesh.triangles[t * CORNERS + corner]])
                    }
                }
                // Its triangles bounded, counted as the work it is.
                work.add(count)
                return BoxTree(lows, highs).also { triangleTrees[index] = it }
            }
        }
    }

    /**
     * Scene body [body], whose faces are [faces] moved rigidly by [moved] where it is drawn, or where they are with none: a
     * ray is moved back to search them, which keeps every distance along it.
     */
    private class Placed(val body: SceneBody, val faces: BodyFaces, private val moved: Transform?) {
        // Found the first time a ray comes to it: a picking made for a large file's every part found each part's.
        private var back: Transform? = null

        // Where it is drawn in the picking that last marked it, as that picking's trees are made.
        // The marking picking's token, never the picking itself, which would keep a picking long gone and all it held.
        private var markedBy: Any? = null
        private var markedAt = -1

        fun mark(by: Any, at: Int) {
            markedBy = by
            markedAt = at
        }

        /** Where it is drawn as marked by [picking]'s token, or -1 where that marking does not draw it. */
        fun at(picking: Any) = if (markedBy === picking) markedAt else -1

        // Bounded the first time a ray comes, as the tree of the bodies is made: a picking is made for each drawing, and
        // each placed part's box was made with it, nothing picked meanwhile (the RC buggy's, 4 MB over a chamfer edited).
        private var boundsFound = false
        private var boundsMade: Aabb? = null

        val bounds: Aabb?
            get() {
                if (!boundsFound) {
                    boundsMade = faces.bounds?.let { box -> moved?.let { movedBox(box, it) } ?: box }
                    boundsFound = true
                }
                return boundsMade
            }

        /** [ray] as it passes the faces where they lie in the mesh they were bounded in. */
        fun rayFor(ray: Ray): Ray {
            val move = moved ?: return ray
            val back = back ?: move.inverse().also { back = it }
            return Ray(back.point(ray.origin), back.direction(ray.direction), ray.from)
        }

        /** The key of its face [index] of [faces]: the body's own face there. */
        fun keyOf(index: Int, made: BodyFaces.Made) = FaceKey(body.id, body.mesh.faces[made.faces[index].first].face)
    }

    /**
     * Makes the trees of every large face's triangles ahead of the pointer, face by face while [going] says to: the first
     * ray to reach a large face finds its tree made, rather than making it on the window's thread mid-hover. A body
     * kept from the scene before keeps its trees.
     */
    fun warm(going: () -> Boolean) {
        // Every mesh's faces bounded first, then their triangles.
        for (body in bounded.values) {
            if (!going()) return
            body.made(work)
        }
        for (body in bounded.values) {
            val made = body.made(work)
            for (index in made.faces.indices) {
                if (!going()) return
                made.trianglesOf(index, work)
            }
        }
    }

    /** The face [ray] meets first, or null where it meets none. */
    fun faceAt(ray: Ray): FaceKey? = hitAt(ray)?.first

    /** The face [ray] meets first and how far along the ray it meets it, or null where it meets none. */
    fun hitAt(ray: Ray): Pair<FaceKey, Double>? {
        val search = FaceSearch(ray)
        work.add(BodySearch(search).run(ray))
        return search.found?.let { it to search.nearest }
    }

    /**
     * Whether [ray] meets any face before [limit] along it: whether something hides what lies there. Stops at the first
     * it finds, and never looks past [limit].
     */
    fun meetsBefore(ray: Ray, limit: Double): Boolean {
        val search = MeetSearch(ray, limit)
        work.add(BodySearch(search).run(ray))
        return search.met
    }

    /** Every face [ray] meets, each once where it first meets it and how far along the ray that is, nearest first. */
    fun hitsAlong(ray: Ray): List<Pair<FaceKey, Double>> = bodies.flatMap { body ->
        val along = body.rayFor(ray)
        val made = body.faces.made(work)
        made.faces.also { work.add(it.size) }.mapIndexedNotNull { index, (_, mesh, bounds) ->
            val met = if (entry(along, bounds).isInfinite()) Double.POSITIVE_INFINITY else nearestHit(along, mesh)
            met.takeIf { it.isFinite() }?.let { body.keyOf(index, made) to it }
        }
    }.sortedBy { it.second }

    // A ray's search is one object, its limit and what it finds kept in fields, each tree's stack kept with it: as
    // lambdas, every body and every face a ray reached made closures and boxes of their own, a frame's garbage.

    /** A search through the bodies a ray passes, each body reached handed to [visit]. */
    private interface BodyVisits {
        /** How far the search of bodies may still go. */
        fun reach(): Double

        /** Searches the faces of body [at] in the scene's order. */
        fun visit(at: Int)
    }

    /** The bodies a ray passes through, searched in the tree of their boxes, each handed to [visits] as it is reached. */
    private inner class BodySearch(private val visits: BodyVisits) :
        BoxTree.Within,
        BoxTree.Found {
        private var at = IntArray(0)

        fun run(ray: Ray): Int {
            val trees = trees
            val stack = IntArray(maxOf(trees.kept.tree.stackDepth, trees.rest?.stackDepth ?: 0))
            at = trees.keptAt
            var work = trees.kept.tree.entered(ray, this, this, stack)
            trees.rest?.let { rest ->
                at = trees.restAt
                work += rest.entered(ray, this, this, stack)
            }
            return work
        }

        override fun now() = visits.reach()

        // A body gone from the scene, kept in the tree till it is made again, is passed.
        override fun item(index: Int) {
            val body = at[index]
            if (body >= 0) visits.visit(body)
        }
    }

    /**
     * The nearest face a ray meets: the trees are searched no further than the nearest met so far, and a box entered
     * at just that distance is looked into, as it may hold a face earlier in the scene met as near.
     */
    private inner class FaceSearch(private val ray: Ray) :
        BoxTree.Within,
        BoxTree.Found,
        BodyVisits {
        private var stack = IntArray(STACK)
        private val triangles = TriangleSearch()
        private lateinit var placed: Placed
        private lateinit var body: BodyFaces.Made
        private var along = ray
        var nearest = Double.POSITIVE_INFINITY
        var found: FaceKey? = null

        // The scene's order of the face found, so that of two met at the same distance the earlier is, as it always was.
        var foundAt = Int.MAX_VALUE
        private var start = 0

        override fun now() = nearest.nextUp()

        override fun reach() = now()

        override fun visit(at: Int) {
            placed = bodies[at]
            body = placed.faces.made(work)
            along = placed.rayFor(ray)
            start = starts[at]
            stack = stackOf(stack, body.tree)
            work.add(body.tree.entered(along, this, this, stack))
        }

        override fun item(index: Int) {
            val distance = triangles.nearest(along, body.faces[index].second, body.trianglesOf(index, work))
            val tieBefore = distance == nearest && start + index < foundAt
            if (distance < nearest || (tieBefore && distance.isFinite())) {
                nearest = distance
                found = placed.keyOf(index, body)
                foundAt = start + index
            }
        }
    }

    /** Whether a ray meets any face before [limit]: once one is met, the search stops. */
    private inner class MeetSearch(private val ray: Ray, private val limit: Double) :
        BoxTree.Within,
        BoxTree.Found,
        BodyVisits {
        private var stack = IntArray(STACK)
        private val triangles = TriangleSearch()
        private lateinit var body: BodyFaces.Made
        private var along = ray
        var met = false

        override fun now() = if (met) Double.NEGATIVE_INFINITY else limit

        override fun reach() = now()

        override fun visit(at: Int) {
            body = bodies[at].faces.made(work)
            along = bodies[at].rayFor(ray)
            stack = stackOf(stack, body.tree)
            work.add(body.tree.entered(along, this, this, stack))
        }

        override fun item(index: Int) {
            if (!met && triangles.nearest(along, body.faces[index].second, body.trianglesOf(index, work), limit) < limit) met = true
        }
    }

    /** How far along a ray it first meets a face's mesh, searched in the face's triangle tree where it has one. */
    private inner class TriangleSearch :
        BoxTree.Within,
        BoxTree.Found {
        private var ray = Ray(Vec3.ZERO, Vec3.Z)
        private var stack = IntArray(STACK)
        private var mesh: FaceMesh? = null
        private var enough = Double.NEGATIVE_INFINITY
        private var nearest = Double.POSITIVE_INFINITY

        /** How far along the ray it first meets [mesh], or infinity; any distance below [enough] is answered at once. */
        fun nearest(ray: Ray, mesh: FaceMesh, tree: BoxTree?, enough: Double = Double.NEGATIVE_INFINITY): Double {
            if (tree == null) return nearestHit(ray, mesh, enough)
            this.ray = ray
            this.mesh = mesh
            this.enough = enough
            nearest = Double.POSITIVE_INFINITY
            stack = stackOf(stack, tree)
            work.add(tree.entered(ray, this, this, stack))
            return nearest
        }

        override fun now() = if (nearest < enough) Double.NEGATIVE_INFINITY else nearest

        override fun item(index: Int) {
            val on = checkNotNull(mesh)
            val t = index * CORNERS
            nearest =
                min(nearest, hit(ray, on.positions[on.triangles[t]], on.positions[on.triangles[t + 1]], on.positions[on.triangles[t + 2]]))
        }
    }

    /** How far along [ray] it first meets [mesh], each of its triangles tried, or infinity; any below [enough] at once. */
    private fun nearestHit(ray: Ray, mesh: FaceMesh, enough: Double = Double.NEGATIVE_INFINITY): Double {
        var nearest = Double.POSITIVE_INFINITY

        // Read one by one: a triple of them would box each, for every triangle of every face a ray passes.
        fun at(t: Int) = mesh.positions[mesh.triangles[t]]
        work.add(mesh.triangles.size / CORNERS)
        for (t in mesh.triangles.indices step CORNERS) {
            nearest = min(nearest, hit(ray, at(t), at(t + 1), at(t + 2)))
            if (nearest < enough) return nearest
        }
        return nearest
    }

    private companion object {
        // The share of a kept tree that may be gone from the scene or drawn beside it before it is made again whole.
        const val CHANGED_SHARE = 4

        // A search's stack to start with: deep enough for a tree of a few hundred thousand boxes, made deeper where one is.
        const val STACK = 24

        /** [stack], or a deeper one where [tree] needs it. */
        fun stackOf(stack: IntArray, tree: BoxTree) = if (stack.size >= tree.stackDepth) stack else IntArray(tree.stackDepth)

        // Rays parallel to a triangle's plane, to within this, miss it.
        const val PARALLEL = 1e-12

        /** [box] with its eight corners moved by [move], bounded again: what the box's contents moved lie within. */
        fun movedBox(box: Aabb, move: Transform): Aabb {
            // About the moved centre, each axis as far as the box's half-widths reach along the moved row: the box about
            // the moved corners, with no corner made (each face of each placed part bounded so, as a large file opens).
            val centre = move.point((box.min + box.max) * HALF)
            val half = (box.max - box.min) * HALF
            val reach = { row: Vec3 -> abs(row.x) * half.x + abs(row.y) * half.y + abs(row.z) * half.z }
            val out = Vec3(reach(move.row0), reach(move.row1), reach(move.row2))
            return Aabb(centre - out, centre + out)
        }

        /** Box [at] of [lows] and [highs], three numbers each, widened to hold [point]. */
        fun widen(lows: DoubleArray, highs: DoubleArray, at: Int, point: Vec3) {
            lows[at] = min(lows[at], point.x)
            lows[at + 1] = min(lows[at + 1], point.y)
            lows[at + 2] = min(lows[at + 2], point.z)
            highs[at] = max(highs[at], point.x)
            highs[at + 1] = max(highs[at + 1], point.y)
            highs[at + 2] = max(highs[at + 2], point.z)
        }

        /** The box about [points], found in one pass over them rather than one for each side. */
        fun boundsOf(points: List<Vec3>): Aabb {
            // Plain numbers: a triple of them boxed each, for every face an edit bounds.
            var lowX = Double.POSITIVE_INFINITY
            var lowY = Double.POSITIVE_INFINITY
            var lowZ = Double.POSITIVE_INFINITY
            var highX = Double.NEGATIVE_INFINITY
            var highY = Double.NEGATIVE_INFINITY
            var highZ = Double.NEGATIVE_INFINITY
            require(points.isNotEmpty()) { "no points to bound" }
            for (point in points) {
                lowX = minOf(lowX, point.x)
                lowY = minOf(lowY, point.y)
                lowZ = minOf(lowZ, point.z)
                highX = maxOf(highX, point.x)
                highY = maxOf(highY, point.y)
                highZ = maxOf(highZ, point.z)
            }
            return Aabb(Vec3(lowX, lowY, lowZ), Vec3(highX, highY, highZ))
        }

        /** How far along [ray] it enters [box], or infinity where it misses. */
        fun entry(ray: Ray, box: Aabb): Double {
            var near = ray.from
            var far = Double.POSITIVE_INFINITY
            for (axis in 0 until AXES) {
                val origin = ray.origin.axis(axis)
                val direction = ray.direction.axis(axis)
                val (low, high) = box.min.axis(axis) to box.max.axis(axis)
                if (abs(direction) < PARALLEL) {
                    if (origin < low || origin > high) return Double.POSITIVE_INFINITY
                } else {
                    val (a, b) = (low - origin) / direction to (high - origin) / direction
                    near = max(near, min(a, b))
                    far = min(far, max(a, b))
                    if (near > far) return Double.POSITIVE_INFINITY
                }
            }
            return near
        }

        /**
         * How far along [ray] it meets triangle [a], [b], [c], from either side, or infinity where it misses. Worked in
         * plain numbers, the same arithmetic as with vectors, which made five objects a triangle tried: the JIT did not
         * always do away with them, and every ray tries dozens (MiniSB's chamfer edited while turning, 6 MB in 60 frames).
         */
        fun hit(ray: Ray, a: Vec3, b: Vec3, c: Vec3): Double {
            val dx = ray.direction.x
            val dy = ray.direction.y
            val dz = ray.direction.z
            val abX = b.x - a.x
            val abY = b.y - a.y
            val abZ = b.z - a.z
            val acX = c.x - a.x
            val acY = c.y - a.y
            val acZ = c.z - a.z
            val pX = dy * acZ - dz * acY
            val pY = dz * acX - dx * acZ
            val pZ = dx * acY - dy * acX
            val determinant = abX * pX + abY * pY + abZ * pZ
            if (abs(determinant) < PARALLEL) return Double.POSITIVE_INFINITY
            val oX = ray.origin.x - a.x
            val oY = ray.origin.y - a.y
            val oZ = ray.origin.z - a.z
            val u = (oX * pX + oY * pY + oZ * pZ) / determinant
            val qX = oY * abZ - oZ * abY
            val qY = oZ * abX - oX * abZ
            val qZ = oX * abY - oY * abX
            val v = (dx * qX + dy * qY + dz * qZ) / determinant
            val distance = (acX * qX + acY * qY + acZ * qZ) / determinant
            val inside = u >= 0.0 && v >= 0.0 && u + v <= 1.0
            return if (inside && distance > ray.from) distance else Double.POSITIVE_INFINITY
        }

        fun Vec3.axis(axis: Int): Double = when (axis) {
            0 -> x
            1 -> y
            else -> z
        }
    }
}

/** Corners of a triangle, and axes of space. */
private const val CORNERS = 3

// Faces of no more triangles than this are tested triangle by triangle: a tree would cost more than it saves.
private const val FEW = 32
private const val AXES = 3

// Half of a box's width, from its centre.
private const val HALF = 0.5
