@file:OptIn(ExperimentalAtomicApi::class)

package dittocad.viewport

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.least
import dittocad.kernel.math.most
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.xAt
import dittocad.kernel.mesh.yAt
import dittocad.kernel.mesh.zAt
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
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

    /** The rays searched: what a step of the view asks of the picking, counted however far each goes. */
    val rays = Work()

    /**
     * The faces of meshes no longer drawn listed by their triangles, for the meshes replacing them to find theirs among:
     * each list made once and kept with the faces it lists, so an edit step lists the faces it changed, not every face of
     * the meshes it replaced again.
     */
    val listed = Work()

    /** The faces' boxes put in trees: an edit step trees the faces it changed, the rest kept in the trees they were in. */
    val treed = Work()

    // Count of warmOnly lookups that met a cold body or face, and of face triangle trees built by this picking.
    private val cold = AtomicInt(0)
    private val triangleTrees = AtomicInt(0)

    /** How many times a [warmOnly] lookup met a body or face whose tree was not yet built. */
    val coldHits: Int get() = cold.load()

    /** How many face triangle trees are currently built across every bounded mesh in this picking. */
    internal val totalTriangleTrees: Int
        get() = listOfNotNull(base, come, tail)
            .flatMap { it.bounded.values }
            .mapNotNull { it.madeSoFar }
            .distinct()
            .sumOf { it.triangleTreesBuilt }

    // Each mesh's faces, bounded where they lie in it, taken from [previous]: a moved mesh's are its source's, searched
    // with the ray moved back. A part placed anew, as every other part is when a part is opened from the whole, bounds
    // nothing again (the RC buggy's 643 parts' faces bounded on the window's thread, 33 MB, 2026-11-19); and a mesh's
    // faces are bounded the first time a ray comes to it or [warm] does, off the window's thread, never as the picking
    // is made (the RC buggy's first result, 13 MB in one frame).
    //
    // A mesh new to the scene, as an edit's result is, keeps the faces of the meshes it replaces that it shares with
    // them, their boxes and their triangles' trees: an edit of one face of a large part bounds that face again, not the
    // part's every face as the first ray of each step of a drag looked (MiniSB's chamfer, 7 MB a step, 2026-11-24).
    //
    // The scene's own bodies are two sections, as they are found ([SceneLayers]): [base], found before an edit and the
    // picking before's at every step of it, and [come], the few the step drew in place of some of those or after them.
    // The bodies it draws after its own ([Scene.after]) are another, [tail]: the picking before's while the scene draws
    // the same after its own. So a step walks the bodies it drew anew alone, however many others the part has and
    // however many other parts there are.
    private val base: Section
    private val come: Section?
    private val tail: Section?

    // Whether [base] and [tail] are this picking's own, not the picking before's.
    private val baseMade: Boolean
    private val tailMade: Boolean

    // Whether none of [base]'s bodies is known to be drawn after the scene's own too.
    private val baseApart: Boolean

    // The places among [base]'s bodies of those drawn anew in [come], passed by.
    private val gone: Places

    init {
        val after = scene.after
        val layers = scene.found.layers
        val keptBase = previous?.base?.takeIf { it.from === layers.base }
        val keptTail = previous?.tail?.takeIf { it.from === after }
        val knownApart = keptBase != null && keptTail != null && checkNotNull(previous).baseApart
        val ownApart = after.bodies.isEmpty() || (if (knownApart) layers.come else scene.own).none { it.id in after }
        // Bodies after the scene's own standing elsewhere than its own are drawn are a section of their own, whatever their ids.
        val apart = ownApart || scene.afterSeen != null
        val before = listOfNotNull(previous?.base, previous?.come, previous?.tail)
        baseApart = knownApart || ownApart
        if (apart) {
            gone = layers.gone
            // The bodies after the scene's own drawn as before, or none before or now: their meshes are asked after no more.
            val sameAfter = keptTail === previous?.tail && (keptTail != null || after.bodies.isEmpty())
            val donated = when {
                keptBase != null && sameAfter -> donatedAtStep(previous, layers, keptBase, keptTail)
                keptTail != null -> scene.own.mapTo(HashSet()) { sourceOf(it) }.let { drawn ->
                    donatedOf(listOfNotNull(previous.base, previous.come)) { it in drawn || it in keptTail.bounded }
                }
                else -> scene.bodies.mapTo(HashSet()) { sourceOf(it) }.let { drawn -> donatedOf(before) { it in drawn } }
            }
            base = keptBase ?: Section(layers.base.bodies, layers.base, null, before, previous?.base, donated)
            come = layers.come.takeIf { it.isNotEmpty() }?.let {
                Section(it, null, layers.comeAt, before + base, previous?.come, donated)
            }
            tail = after.bodies.takeIf { it.isNotEmpty() }?.let {
                keptTail ?: Section(it, after, null, before + listOfNotNull(base, come), previous?.tail, donated)
            }
        } else {
            gone = Places.NONE
            val drawn = scene.bodies.mapTo(HashSet()) { sourceOf(it) }
            base = Section(scene.bodies, null, null, before, previous?.base, donatedOf(before) { it in drawn })
            come = null
            tail = null
        }
        baseMade = base !== previous?.base
        tailMade = tail != null && tail !== previous?.tail
    }

    // The places in the tail of the bodies the scene does not draw ([Scene.aside]): the tail holds them, as it is the
    // picking before's whichever part is opened, and a ray passes them by. None where there is no tail.
    private val aside: IntRange = if (tail == null) IntRange.EMPTY else scene.aside

    // How many bodies the scene's own are: where a body of the tail comes in the scene's order, past them.
    private val ownCount = scene.own.size

    // Whether the body at [at] of [section] is drawn.
    private fun drawnAt(section: Section, at: Int): Boolean = when {
        section === tail -> section.places[at] !in aside
        section === base -> section.places[at] !in gone
        else -> true
    }

    // Where the face [face] of the body at [at] of [section] comes in the scene's order of faces.
    private fun orderOf(section: Section, at: Int, face: Int): Long =
        ((section.places[at] + if (section === tail) ownCount else 0).toLong() shl FACE_BITS) or face.toLong()

    // Where the bodies after the scene's own stand, from where its own are drawn: a ray goes back there for them.
    private val afterBack: Transform? = scene.afterSeen?.inverse()

    // [ray], drawn as the scene's own bodies are, as it passes the bodies after them where they stand.
    private fun tailRay(ray: Ray): Ray = afterBack?.let { Ray(it.point(ray.origin), it.direction(ray.direction), ray.from) } ?: ray

    // How the bodies after the scene's own are carried on from their placements to where they are drawn.
    private val afterSeen: Transform? = scene.afterSeen

    // How [placed]'s volume is carried to where it is drawn, [inTail] where it is one of the bodies after the scene's own.
    private fun drawnOf(placed: Placed, inTail: Boolean): Transform? {
        val placement = placed.body.placement
        val seen = afterSeen?.takeIf { inTail } ?: return placement
        return placement?.let(seen::after) ?: seen
    }

    /** How many bodies this picking has looked up and placed: an edit step's are those it drew anew. */
    val bodiesPlaced: Int
        get() = (if (baseMade) base.bodies.size else 0) + (come?.bodies?.size ?: 0) + if (tailMade) checkNotNull(tail).bodies.size else 0

    /** How many bodies' boxes this picking has put in trees of its own, the first ray made them for. */
    val bodiesTreed: Int
        get() = (if (baseMade) base.bodiesTreed else 0) + (come?.bodiesTreed ?: 0) + if (tailMade) checkNotNull(tail).bodiesTreed else 0

    /**
     * What was found of the faces of the meshes a picking's new meshes replace, for them to find their faces among: what
     * was found, never the meshes, so a mesh replaced is let go. Each step of a drag replaced the step before's mesh by
     * one that held it till a ray came, and so every step's mesh before it, and the GPU's packs of them with it (the RC
     * buggy's chamfer, 130 MB of packs to 515 MB, kept at rest, 2026-11-27).
     */
    private class Donated(val made: List<FacesMade>)

    /**
     * A run of the scene's bodies: each body's faces once, in the scene's order, where it is drawn, and its meshes' faces
     * [bounded], each taken from the sections [before] where one bounded it. A face found at the same distance as one
     * before it gives way to it. A body drawn as it was, by the same mesh, is the one [was] placed, its box found once:
     * looked for where it stood before first, as the scene keeps its order, and among them all only where it moved. The
     * bodies found once for many scenes are [from] those, kept by the next picking while it draws them.
     */
    private class Section(
        drawn: List<SceneBody>,
        val from: SceneBodies?,
        drawnPlaces: Places?,
        before: List<Section>,
        was: Section?,
        donated: Donated?,
    ) {
        val bounded: Map<BodyMesh, BodyFaces> = HashMap<BodyMesh, BodyFaces>().also { made ->
            for (body in drawn) {
                val source = sourceOf(body)
                if (source !in made) made[source] = before.firstNotNullOfOrNull { it.bounded[source] } ?: BodyFaces(source, donated)
            }
        }

        /** Where each of [bodies] is among those it was made of: the first of an id alone is one of them. */
        val places: IntArray = HashSet<String>().let { ids -> drawn.indices.filter { ids.add(drawn[it].id) } }
            .let { first -> IntArray(first.size) { drawnPlaces?.get(first[it]) ?: first[it] } }

        val bodies: List<Placed> = run {
            val earlier = was?.bodies.orEmpty()
            val byId by lazy { earlier.associateBy { it.body.id } }
            drawn.distinctBy { it.id }.mapIndexed { at, body ->
                val placed = earlier.getOrNull(at)?.takeIf { it.body.id == body.id } ?: if (earlier.isEmpty()) null else byId[body.id]
                placed?.takeIf { it.body.mesh === body.mesh && it.body.placement == body.placement }
                    ?: Placed(body, bounded.getValue(sourceOf(body)), body.meshMotion)
            }
        }

        // The bodies with faces, in a tree of their boxes: a ray asks after the bodies it passes through, not after every
        // body there is. Made as the first ray comes, never as the picking is made: each step of a drag draws anew, and
        // nothing is picked meanwhile (the RC buggy's thousands of volumes, half a megabyte a step on the window's
        // thread, 2026-11-19).
        private val drawnAt: IntArray by lazy { bodies.indices.filter { bodies[it].bounds != null }.toIntArray() }

        // The tree of the bodies' boxes [was] searched, kept for the bodies drawn as they were: an edit of one part makes
        // a tree of its own bodies alone, never one of every part's again (the RC buggy's 642, a third of a megabyte each
        // step of a chamfer's drag as its sizes looked for what they stood over, 2026-11-20). Made again whole once those
        // gone from it and those beside it are more than a [CHANGED_SHARE]th of it. Let go once the trees are made: the
        // grove kept is then [groveMade], and the one given, held beside it, held every body the section before drew
        // (646 of the RC buggy's moved meshes at rest, 2026-12-01).
        private var inherited: Grove? = was?.let { it.groveMade ?: it.inherited }
        private var groveMade: Grove? = null

        /** How many bodies' boxes it has put in trees of its own, the first ray made them for. */
        var bodiesTreed = 0
            private set
        val trees by lazy {
            treesOf(inherited).also {
                groveMade = it.kept
                inherited = null
            }
        }

        // Whether every mesh's faces have been bounded, and whether every large face's triangles' tree has been made.
        var bodiesWarmed = false
        var warmed = false

        private fun treesOf(grove: Grove?): Trees {
            if (grove != null) {
                // Each body drawn marked with where it is drawn here, as no map of them is made: a body shared with a
                // section before is marked anew, that section's trees made as its first ray came.
                val token = Any()
                drawnAt.forEach { bodies[it].mark(token, it) }
                val keptAt = IntArray(grove.placed.size) { grove.placed[it].at(token) }
                val inGrove = BooleanArray(bodies.size).also { inIt -> keptAt.forEach { if (it >= 0) inIt[it] = true } }
                val restAt = drawnAt.filter { !inGrove[it] }.toIntArray()
                if (keptAt.count { it < 0 } + restAt.size <= grove.placed.size / CHANGED_SHARE) {
                    bodiesTreed = restAt.size
                    val rest = restAt.takeIf { it.isNotEmpty() }?.let { BoxTree(it.map { body -> checkNotNull(bodies[body].bounds) }) }
                    return Trees(grove, keptAt, rest, restAt)
                }
            }
            val placed = drawnAt.map { bodies[it] }
            bodiesTreed = placed.size
            return Trees(Grove(placed, BoxTree(placed.map { checkNotNull(it.bounds) })), drawnAt, null, IntArray(0))
        }
    }

    /** Bodies in a tree of their boxes, each by its place in the tree's list. */
    private class Grove(val placed: List<Placed>, val tree: BoxTree)

    /**
     * The bodies of a section with faces in trees: [kept], each of its bodies where it is in the section, or -1; and the
     * rest's own.
     */
    private class Trees(val kept: Grove, val keptAt: IntArray, val rest: BoxTree?, val restAt: IntArray)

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
        private var made: FacesMade? = null

        /** Its faces bounded where they have been, for the meshes after it to keep. */
        val madeSoFar: FacesMade? get() = made

        /** What it hands on to the meshes after it: its faces bounded, or, not bounded yet, what it was handed. */
        val handedOn: List<FacesMade> get() = made?.let(::listOf) ?: donated?.made.orEmpty()

        /**
         * Its faces bounded, bounded now where they were not and no mesh it replaced had them, the points bounded
         * added to [work]: in the trees of the mesh it replaced that shares most of them, where one was made, only
         * those not there bounded and treed anew.
         */
        fun made(work: Work, listed: Work, treed: Work): FacesMade = made ?: run {
            val kept = donated
            val donors = kept?.made.orEmpty()
            (FacesMade.from(mesh.faces, donors, work, listed, treed) ?: anew(kept, work, listed, treed)).also {
                made = it
                donated = null
            }
        }

        // Its faces bounded each, those a replaced mesh had taken from it: found among each replaced mesh's own faces, as
        // that mesh listed them, never listed again together at each step (PickingTreeTest).
        private fun anew(kept: Donated?, work: Work, listed: Work, treed: Work): FacesMade {
            val at = mesh.faces.indices.filter { mesh.faces[it].positions.isNotEmpty() }.toIntArray()
            val donors = kept?.made.orEmpty()
            val was = at.map { face ->
                donors.firstNotNullOfOrNull { made -> made.entryOf(mesh.faces[face], listed).takeIf { it >= 0 }?.let { made to it } }
            }
            val lows = DoubleArray(at.size * BoxTree.AXES)
            val highs = DoubleArray(at.size * BoxTree.AXES)
            for (index in at.indices) {
                val hit = was[index]
                if (hit != null) {
                    hit.first.copyBounds(hit.second, lows, highs, index * BoxTree.AXES)
                } else {
                    val positions = mesh.faces[at[index]].positions
                    work.add(positions.size)
                    boundsInto(positions, lows, highs, index * BoxTree.AXES)
                }
            }
            val trees = Array(at.size) { index -> was[index]?.let { (made, entry) -> made.treeMade(entry) } }
            return FacesMade(listOf(FaceLayer(at, at.map { mesh.faces[it] }, lows, highs, trees, treed)))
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
                    boundsMade = faces.bounds?.let { box -> moved?.let(box::movedBy) ?: box }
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
        fun keyOf(index: Int, made: FacesMade, drawn: Transform?) =
            FaceKey(body.id, body.mesh.faces[made.placeOf(index)].face, drawn, body.own)
    }

    /**
     * Bounds every mesh's faces ahead of the pointer without building triangle trees for untouched faces: triangle
     * trees are then built on demand by [warmAlong] when the pointer reaches a large face.
     */
    fun warmBodies(going: () -> Boolean) {
        val cold = listOfNotNull(base, come, tail).filterNot { it.bodiesWarmed }
        for (section in cold) {
            for (body in section.bounded.values) {
                if (!going()) return
                body.made(work, listed, treed)
            }
            section.bodiesWarmed = true
        }
    }

    /**
     * Builds face bounds and triangle trees only for the bodies and large faces whose boxes [ray] enters, leaving
     * untouched faces without trees. Returns whether any body or face tree was newly built.
     */
    fun warmAlong(ray: Ray): Boolean {
        val before = treed.count + triangleTrees.load()
        hitAt(ray, warmOnly = false)
        return treed.count + triangleTrees.load() > before
    }

    /**
     * Makes the trees of every large face's triangles ahead of the pointer, face by face while [going] says to: the first
     * ray to reach a large face finds its tree made, rather than making it on the window's thread mid-hover. A body
     * kept from the scene before keeps its trees.
     */
    fun warm(going: () -> Boolean) {
        // Every mesh's faces bounded first, then their triangles; a section kept warm from the picking before, as the
        // bodies after a scene's own are, asked nothing.
        val cold = listOfNotNull(base, come, tail).filterNot { it.warmed }
        val meshes = cold.flatMap { it.bounded.values }
        for (body in meshes) {
            if (!going()) return
            body.made(work, listed, treed)
        }
        cold.forEach { it.bodiesWarmed = true }
        if (meshes.all { trianglesWarmed(it, going) }) cold.forEach { it.warmed = true }
    }

    // Whether every large face of [body] has its triangles' tree, made while [going] says to.
    private fun trianglesWarmed(body: BodyFaces, going: () -> Boolean): Boolean {
        val made = body.made(work, listed, treed)
        for (index in 0 until made.size) {
            if (!going()) return false
            if (made.meshOf(index) != null) made.trianglesOf(index, work) { triangleTrees.incrementAndFetch() }
        }
        return true
    }

    /** The face [ray] meets first, or null where it meets none; [warmOnly] as [hitAt] says. */
    fun faceAt(ray: Ray, warmOnly: Boolean = false): FaceKey? = searching { searches ->
        val search = searches.faces.from(ray, warmOnly)
        work.add(searches.bodies.run(ray, search))
        search.found()
    }

    /**
     * The face [ray] meets first and how far along the ray it meets it, or null where it meets none. [warmOnly], as a
     * hover asks, bounds nothing and trees no triangles on the caller's thread: a body whose faces are not bounded yet,
     * or a face whose triangles are not in their tree yet, hides what lies past where the ray enters its box, and is
     * found as nothing, till [warm] has made them.
     */
    fun hitAt(ray: Ray, warmOnly: Boolean = false): Pair<FaceKey, Double>? = searching { searches ->
        val search = searches.faces.from(ray, warmOnly)
        work.add(searches.bodies.run(ray, search))
        search.found()?.let { it to search.nearest }
    }

    /**
     * Whether [ray] meets any face before [limit] along it: whether something hides what lies there. Stops at the first
     * it finds, and never looks past [limit]. With [warmOnly], a body or face not made yet that the ray enters the box of
     * before [limit] is met, made by [warm], not now.
     */
    fun meetsBefore(ray: Ray, limit: Double, warmOnly: Boolean = false): Boolean = searching { searches ->
        val search = searches.meets.from(ray, limit, warmOnly)
        work.add(searches.bodies.run(ray, search))
        search.met
    }

    /** The searches a ray is made with: those kept, where no other ray is using them, as none is while a frame asks. */
    private class Searches(val faces: FaceSearch, val meets: MeetSearch, val bodies: BodySearch)

    private fun searches() = Searches(FaceSearch(), MeetSearch(), BodySearch())

    // Each frame of a turning view asks whether each place of a size is seen and what it is drawn over, a ray each: a
    // ray's searches, its stacks and the search of its triangles, made anew each time, were most of a frame's garbage
    // (TurnedViewRaysTest). One of each is kept and used again by the ray that finds them free; a ray that comes while
    // they are in use, from another thread or from within a search, makes its own.
    private val inUse = AtomicInt(0)
    private var kept: Searches? = null

    private inline fun <T> searching(ray: (Searches) -> T): T {
        rays.add()
        if (!inUse.compareAndSet(0, 1)) return ray(searches())
        try {
            return ray(kept ?: searches().also { kept = it })
        } finally {
            inUse.store(0)
        }
    }

    /** Every face [ray] meets, each once where it first meets it and how far along the ray that is, nearest first. */
    fun hitsAlong(ray: Ray): List<Pair<FaceKey, Double>> = searching { searches ->
        val hits = ArrayList<Hit>()
        work.add(searches.bodies.run(ray, FaceSearch(hits).from(ray)))
        // In the scene's order of faces where two are met as far.
        hits.sortedWith(compareBy({ it.distance }, { it.order })).map { it.key to it.distance }
    }

    /** A face met, how far along the ray, and where it comes in the scene's order. */
    private class Hit(val key: FaceKey, val distance: Double, val order: Long)

    // A ray's search is one object, its limit and what it finds kept in fields, each tree's stack kept with it: as
    // lambdas, every body and every face a ray reached made closures and boxes of their own, a frame's garbage.

    /** A search through the bodies a ray passes, each body reached handed to [visit]. */
    private interface BodyVisits {
        /** How far the search of bodies may still go. */
        fun reach(): Double

        /** Searches the faces of the body at [at] of [section]. */
        fun visit(section: Section, at: Int)
    }

    /** The bodies a ray passes through, searched in the tree of their boxes, each handed to [visits] as it is reached. */
    private inner class BodySearch :
        BoxTree.Within,
        BoxTree.Found {
        private var at = IntArray(0)
        private var stack = IntArray(STACK)
        private var visits: BodyVisits? = null

        private var section = base

        /** Searches the bodies [ray] passes, each handed to [visits]: the work done. */
        fun run(ray: Ray, visits: BodyVisits): Int {
            this.visits = visits
            val come = come
            val tail = tail
            var work = runIn(base, ray)
            if (come != null) work += runIn(come, ray)
            if (tail != null) work += runIn(tail, tailRay(ray))
            this.visits = null
            return work
        }

        private fun runIn(section: Section, ray: Ray): Int {
            val trees = section.trees
            val depth = maxOf(trees.kept.tree.stackDepth, trees.rest?.stackDepth ?: 0)
            if (stack.size < depth) stack = IntArray(depth)
            val stack = stack
            this.section = section
            at = trees.keptAt
            var work = trees.kept.tree.entered(ray, this, this, stack)
            trees.rest?.let { rest ->
                at = trees.restAt
                work += rest.entered(ray, this, this, stack)
            }
            return work
        }

        override fun now() = checkNotNull(visits).reach()

        // A body gone from the scene, kept in the tree till it is made again, is passed.
        override fun item(index: Int) {
            val body = at[index]
            if (body >= 0 && drawnAt(section, body)) checkNotNull(visits).visit(section, body)
        }
    }

    /**
     * The nearest face a ray meets: the trees are searched no further than the nearest met so far, and a box entered
     * at just that distance is looked into, as it may hold a face earlier in the scene met as near.
     */
    private inner class FaceSearch(private val hits: MutableList<Hit>? = null) :
        BoxTree.Within,
        BoxTree.Found,
        BodyVisits {
        private var ray = NO_RAY
        private var afterRay = NO_RAY
        private var stack = IntArray(STACK)
        private val triangles = TriangleSearch()
        private lateinit var placed: Placed
        private lateinit var body: FacesMade

        // Where the tree searched starts among the body's faces.
        private var shift = 0
        private var along = ray
        var nearest = Double.POSITIVE_INFINITY
        private var foundIn: Placed? = null
        private var foundOf: FacesMade? = null
        private var foundEntry = 0

        // The scene's order of the face found, so that of two met at the same distance the earlier is, as it always was.
        var foundAt = Long.MAX_VALUE
        private var foundInTail = false
        private var section = base
        private var at = 0

        /** The face found, made only once the search is done, not for each found nearer on the way. */
        fun found(): FaceKey? = foundIn?.let { it.keyOf(foundEntry, checkNotNull(foundOf), drawnOf(it, foundInTail)) }

        // Whether bodies and faces not made yet are passed, as hiding what lies past their boxes, not made now.
        private var warmOnly = false

        /** This search started again for [ray], nothing found; [warmOnly] as [hitAt] says. */
        fun from(ray: Ray, warmOnly: Boolean = false): FaceSearch {
            this.ray = ray
            afterRay = tailRay(ray)
            this.warmOnly = warmOnly
            along = ray
            nearest = Double.POSITIVE_INFINITY
            foundIn = null
            foundOf = null
            foundAt = Long.MAX_VALUE
            return this
        }

        override fun now() = nearest.nextUp()

        override fun reach() = now()

        override fun visit(section: Section, at: Int) {
            placed = section.bodies[at]
            along = placed.rayFor(if (section === tail) afterRay else ray)
            // The bodies of a leaf of the tree of bodies come together: one whose own box the ray passes by, or enters
            // past what is found, is never bounded for it.
            // Read as a plain number: a number that may be null is boxed, one for each body a ray passes.
            val box = placed.faces.bounds ?: return
            val entered = enters(along, box)
            if (entered >= now()) return
            if (warmOnly && placed.faces.madeSoFar == null) {
                cold.incrementAndFetch()
                hides(entered)
                return
            }
            body = placed.faces.made(work, listed, treed)
            this.section = section
            this.at = at
            if (stack.size < body.stackDepth) stack = IntArray(body.stackDepth)
            for (tree in body.trees.indices) {
                shift = body.shifts[tree]
                work.add(body.trees[tree].entered(along, this, this, stack))
            }
        }

        private fun enters(ray: Ray, box: Aabb) = entry(ray, box)

        // Nothing found nearer than [distance], where a body or face not made yet may be met: what lies past it is
        // hidden, and what was found past it is let go.
        private fun hides(distance: Double) {
            if (distance >= nearest) return
            nearest = distance
            foundIn = null
            foundOf = null
            foundAt = Long.MAX_VALUE
        }

        override fun item(index: Int) {
            val entry = index + shift
            val mesh = body.meshOf(entry) ?: return
            if (warmOnly && body.treeWanted(entry)) {
                cold.incrementAndFetch()
                hides(body.entryDistance(along, entry))
                return
            }
            if (hits != null) {
                collect(entry, mesh, hits)
                return
            }
            val distance = triangles.nearest(along, mesh, body.trianglesOf(entry, work) { triangleTrees.incrementAndFetch() })
            val order = orderOf(section, at, body.orderOf(entry))
            val tieBefore = distance == nearest && order < foundAt
            if (distance < nearest || (tieBefore && distance.isFinite())) {
                nearest = distance
                foundIn = placed
                foundOf = body
                foundEntry = entry
                foundAt = order
                foundInTail = section === tail
            }
        }

        // Leave the search open past this face and use triangle trees already built by warming.
        private fun collect(entry: Int, mesh: FaceMesh, hits: MutableList<Hit>) {
            if (body.entryDistance(along, entry).isInfinite()) return
            val distance = triangles.nearest(along, mesh, body.treeMade(entry))
            if (distance.isFinite()) {
                val key = placed.keyOf(entry, body, drawnOf(placed, section === tail))
                hits += Hit(key, distance, orderOf(section, at, body.orderOf(entry)))
            }
        }
    }

    /** Whether a ray meets any face before [limit]: once one is met, the search stops. */
    private inner class MeetSearch :
        BoxTree.Within,
        BoxTree.Found,
        BodyVisits {
        private var ray = NO_RAY
        private var afterRay = NO_RAY
        private var limit = 0.0
        private var stack = IntArray(STACK)
        private val triangles = TriangleSearch()
        private lateinit var body: FacesMade
        private var along = ray
        private var shift = 0
        var met = false

        // Whether a body or face not made yet is met where its box is, as [meetsBefore] says.
        private var warmOnly = false

        /** This search started again for [ray], as far as [limit], nothing met; [warmOnly] as [meetsBefore] says. */
        fun from(ray: Ray, limit: Double, warmOnly: Boolean = false): MeetSearch {
            this.ray = ray
            afterRay = tailRay(ray)
            this.limit = limit
            this.warmOnly = warmOnly
            along = ray
            met = false
            return this
        }

        override fun now() = if (met) Double.NEGATIVE_INFINITY else limit

        override fun reach() = now()

        override fun visit(section: Section, at: Int) {
            val placed = section.bodies[at]
            along = placed.rayFor(if (section === tail) afterRay else ray)
            // As a search for the nearest face: a body whose own box the ray passes by is never bounded for it.
            val box = placed.faces.bounds ?: return
            if (met || entry(along, box) >= limit) return
            if (warmOnly && placed.faces.madeSoFar == null) {
                cold.incrementAndFetch()
                met = true
                return
            }
            body = placed.faces.made(work, listed, treed)
            if (stack.size < body.stackDepth) stack = IntArray(body.stackDepth)
            for (tree in body.trees.indices) {
                shift = body.shifts[tree]
                work.add(body.trees[tree].entered(along, this, this, stack))
            }
        }

        override fun item(index: Int) {
            val entry = index + shift
            val mesh = body.meshOf(entry) ?: return
            if (warmOnly && body.treeWanted(entry)) {
                cold.incrementAndFetch()
                if (body.entryDistance(along, entry) < limit) met = true
                return
            }
            val tree = body.trianglesOf(entry, work) { triangleTrees.incrementAndFetch() }
            if (!met && triangles.nearest(along, mesh, tree, limit) < limit) met = true
        }
    }

    /** How far along a ray it first meets a face's mesh, searched in the face's triangle tree where it has one. */
    private inner class TriangleSearch :
        BoxTree.Within,
        BoxTree.Found {
        private var ray = NO_RAY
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
            nearest = min(nearest, hit(ray, on.positions, on.triangles[t], on.triangles[t + 1], on.triangles[t + 2]))
        }
    }

    /** How far along [ray] it first meets [mesh], each of its triangles tried, or infinity; any below [enough] at once. */
    internal fun nearestHit(ray: Ray, mesh: FaceMesh, enough: Double = Double.NEGATIVE_INFINITY): Double {
        var nearest = Double.POSITIVE_INFINITY

        // Read as numbers: a vector for each corner, or a triple of them, would be made for every triangle a ray passes.
        val points = mesh.positions
        val corners = mesh.triangles
        work.add(corners.size / CORNERS)
        for (t in corners.indices step CORNERS) {
            nearest = min(nearest, hit(ray, points, corners[t], corners[t + 1], corners[t + 2]))
            if (nearest < enough) return nearest
        }
        return nearest
    }

    private companion object {
        /** The mesh whose faces [body]'s are, moved where it is drawn: its own where it is not moved. */
        fun sourceOf(body: SceneBody): BodyMesh = body.mesh.motion?.source ?: body.mesh

        /**
         * The faces [sections] bounded of the meshes no longer [drawn], for the new meshes to take where they share them;
         * null where none is gone.
         */
        fun donatedOf(sections: List<Section>, drawn: (BodyMesh) -> Boolean): Donated? =
            sections.flatMap { section -> section.bounded.filterKeys { !drawn(it) }.values.flatMap { it.handedOn } }.distinct()
                .takeIf { it.isNotEmpty() }?.let(::Donated)

        /**
         * [donatedOf] at a step of an edit, where [previous] drew [base] and [tail] too: the faces of the bodies it drew
         * anew that are gone, and of [base]'s that [layers] draws anew and it did not.
         */
        fun donatedAtStep(previous: Picking, layers: SceneLayers, base: Section, tail: Section?): Donated? {
            val drawn = layers.come.mapTo(HashSet()) { sourceOf(it) }
            val replaced = previous.come?.bounded.orEmpty()
                .filterKeys { it !in drawn && it !in base.bounded && (tail == null || it !in tail.bounded) }.values.toMutableList()
            layers.gone.eachNotIn(previous.gone) { at ->
                sourceOf(layers.base.bodies[at]).takeIf { it !in drawn }?.let { replaced += base.bounded.getValue(it) }
            }
            return replaced.flatMap { it.handedOn }.distinct().takeIf { it.isNotEmpty() }?.let(::Donated)
        }

        // A face's place in its mesh takes the low bits of where it comes in the scene's order, its body's place the rest.
        const val FACE_BITS = 32

        // The share of a kept tree that may be gone from the scene or drawn beside it before it is made again whole.
        const val CHANGED_SHARE = 4

        // What a search kept for the next ray looks along until one comes.
        val NO_RAY = Ray(Vec3.ZERO, Vec3.Z)

        // A search's stack to start with: deep enough for a tree of a few hundred thousand boxes, made deeper where one is.
        const val STACK = 24

        /** [stack], or a deeper one where [tree] needs it. */
        fun stackOf(stack: IntArray, tree: BoxTree) = if (stack.size >= tree.stackDepth) stack else IntArray(tree.stackDepth)

        // Rays parallel to a triangle's plane, to within this, miss it.
        const val PARALLEL = 1e-12

        /** How far along [ray] it enters [box], or infinity where it misses. */
        fun entry(ray: Ray, box: Aabb): Double {
            var near = ray.from
            var far = Double.POSITIVE_INFINITY
            for (axis in 0 until AXES) {
                val origin = ray.origin.axis(axis)
                val direction = ray.direction.axis(axis)
                // Read one by one: a pair of them would box both, for each body a ray passes.
                val low = box.least(axis)
                val high = box.most(axis)
                if (abs(direction) < PARALLEL) {
                    if (origin < low || origin > high) return Double.POSITIVE_INFINITY
                } else {
                    val a = (low - origin) / direction
                    val b = (high - origin) / direction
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
        fun hit(ray: Ray, a: Vec3, b: Vec3, c: Vec3): Double =
            hit(ray, a.x, a.y, a.z, b.x - a.x, b.y - a.y, b.z - a.z, c.x - a.x, c.y - a.y, c.z - a.z)

        /** Where [ray] meets the triangle of [points] at [a], [b] and [c], as [hit] of three points has it, no vector made. */
        fun hit(ray: Ray, points: List<Vec3>, a: Int, b: Int, c: Int): Double {
            val x = points.xAt(a)
            val y = points.yAt(a)
            val z = points.zAt(a)
            val bx = points.xAt(b) - x
            val by = points.yAt(b) - y
            val bz = points.zAt(b) - z
            return hit(ray, x, y, z, bx, by, bz, points.xAt(c) - x, points.yAt(c) - y, points.zAt(c) - z)
        }

        // The triangle's first corner, at [ax], [ay] and [az], and its sides from there to the other two.
        @Suppress("LongParameterList")
        private fun hit(
            ray: Ray,
            ax: Double,
            ay: Double,
            az: Double,
            abX: Double,
            abY: Double,
            abZ: Double,
            acX: Double,
            acY: Double,
            acZ: Double,
        ): Double {
            val dx = ray.direction.x
            val dy = ray.direction.y
            val dz = ray.direction.z
            val pX = dy * acZ - dz * acY
            val pY = dz * acX - dx * acZ
            val pZ = dx * acY - dy * acX
            val determinant = abX * pX + abY * pY + abZ * pZ
            if (abs(determinant) < PARALLEL) return Double.POSITIVE_INFINITY
            val oX = ray.origin.x - ax
            val oY = ray.origin.y - ay
            val oZ = ray.origin.z - az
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
private const val AXES = 3
