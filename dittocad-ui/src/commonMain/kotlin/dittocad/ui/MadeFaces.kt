package dittocad.ui

import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.MakersRead
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.blendSidesOf
import dittocad.model.evaluation.featuresIn
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey
import dittocad.viewport.Scene
import dittocad.viewport.SceneBodies
import dittocad.viewport.SceneBody
import dittocad.viewport.Weak
import dittocad.viewport.Work

/**
 * A scene's faces by the feature that made each. Each mesh's faces are read once, however many scenes draw it, and
 * each scene's index is made once, however often a frame asks it. So turning the view, or an edit that changes one
 * body, reads no face it read before. Without this, the sizes, highlights and handles each read every face of the model
 * on each recomposition (5,680 faces on the RC buggy, each named anew as it was asked). Only the faces of the part
 * being edited are found: the bodies of other parts drawn beside it are of features of theirs that share its ids.
 */
internal class MadeFaces private constructor(val scene: Scene, previous: List<MadeFaces>) {
    /** A face [feature] made: its scene [body], its [mesh], and its [key] among the scene's faces. */
    class Made(val body: SceneBody, val mesh: FaceMesh, val key: FaceKey)

    // Each mesh's faces by their makers, as places in the mesh: a mesh drawn in the scene before keeps its own.
    // Only the part being edited's bodies: another part's features share its ids (regression case 571).
    // The bodies a feature of the part may have made, by their places among the scene's: its own, where every body drawn
    // after them is another part's, as while a part is edited among the others; each step of the RC buggy's chamfer
    // edit looked at its every other part's every body (2026-11-27).
    private val ofThePart: List<IndexedValue<SceneBody>> = (if (othersAfter(scene)) scene.own else scene.bodies)
        .also { bodiesLooked.add(it.size) }.withIndex().filterNot { ofAnotherPart(it.value.id) }

    private val byMesh: Map<BodyMesh, MeshMakers> = ofThePart.associate { (_, body) ->
        body.mesh to (previous.firstNotNullOfOrNull { it.byMesh[body.mesh] } ?: MeshMakers(body.mesh, makersIn(body.mesh)))
    }

    // Each feature's faces, found the first time a feature is asked after: once a body, never once a face.
    private val byMaker = HashMap<FeatureId, List<Made>>()

    /** The faces [feature] made, in the scene's order of bodies and, within a body, of its mesh's faces. */
    fun of(feature: FeatureId): List<Made> = byMaker.getOrPut(feature) {
        ofThePart.flatMap { (index, body) -> byMesh[body.mesh]?.makers?.get(feature)?.map { at -> made(index, body, at) }.orEmpty() }
    }

    /** The faces any of [features] made, in the scene's order. */
    fun of(features: Set<FeatureId>): List<Made> = ofThePart.flatMap { (index, body) ->
        val makers = byMesh[body.mesh]?.makers ?: return@flatMap emptyList()
        features.flatMap { feature -> makers[feature]?.asList().orEmpty() }.sorted().map { at -> made(index, body, at) }
    }

    /**
     * What [features] made as it stands in the scene, in its order: the faces they made, and each face of an edge
     * treatment (a fillet, a chamfer, any blend) made after them that stands in for theirs, as [MeshMakers.standingIn]
     * finds them. Only faces the scene holds: none the features after them took away.
     */
    fun standing(features: Set<FeatureId>): List<Made> = ofThePart.flatMap { (index, body) ->
        val mesh = byMesh[body.mesh] ?: return@flatMap emptyList()
        val own = features.flatMap { feature -> mesh.makers[feature]?.asList().orEmpty() }
        (own + mesh.standingIn(features)).sorted().map { at -> made(index, body, at) }
    }

    private fun made(index: Int, body: SceneBody, at: Int) = Made(body, body.mesh.faces[at], scene.keyAt(index, at))

    private fun makersIn(mesh: BodyMesh): Map<FeatureId, IntArray> {
        work.add(mesh.faces.size)
        // Each face's maker by its place among those read, then each maker's faces in order: no place boxed.
        val read = MakersRead()
        val makers = IntArray(mesh.faces.size) { read.placeOf(mesh.faces[it].face.name) }
        val counts = IntArray(read.makers.size).also { counts -> makers.forEach { counts[it]++ } }
        val faces = Array(counts.size) { IntArray(counts[it]) }
        val filled = IntArray(counts.size)
        makers.forEachIndexed { at, maker -> faces[maker][filled[maker]++] = at }
        val into = HashMap<FeatureId, IntArray>(counts.size * 2)
        read.makers.forEachIndexed { at, maker -> into[maker] = faces[at] }
        return into
    }

    /**
     * A mesh's faces by their makers, read once, and its blends' faces by the features whose faces they lie between,
     * read the first time one is asked for, once.
     */
    private class MeshMakers(private val mesh: BodyMesh, val makers: Map<FeatureId, IntArray>) {
        // Each blend face's place by every feature named among the faces it lies between, however deep.
        private val mentioning: Map<FeatureId, IntArray> by lazy {
            val into = HashMap<FeatureId, MutableList<Int>>()
            mesh.faces.forEachIndexed { at, face ->
                val sides = blendSidesOf(face.face.name) ?: return@forEachIndexed
                sides.flatMapTo(HashSet()) { featuresIn(FaceReference(it.value)) }.forEach { into.getOrPut(it, ::ArrayList) += at }
            }
            into.mapValues { it.value.toIntArray() }
        }

        // Every name the mesh's faces answer to, each as made before it was split.
        private val names: Set<String> by lazy { namesIn(mesh.faces.map { it.face }) }

        /** The places of the blends' faces that stand in for what [features] made ([standingIn]). */
        fun standingIn(features: Set<FeatureId>): List<Int> {
            val candidates = features.flatMap { mentioning[it]?.asList().orEmpty() }.distinct().sorted()
                .filter { makerOf(mesh.faces[it].face.name) !in features }
            if (candidates.isEmpty()) return emptyList()
            return standingIn(candidates.map { mesh.faces[it].face.name }, names) { makerOf(it) in features }
                .map { candidates[it] }
        }
    }

    companion object {
        /** The faces read to find their makers, since the start: each mesh's once. */
        val work = Work()

        /** The bodies looked at to find those of the part: work, counted and never timed. */
        val bodiesLooked = Work()

        // The last few scenes' indexes: the model's scene and the scene being painted are each asked in a frame. The
        // latest held, the rest weakly: each holds its scene, and those held kept steps of a drag, their meshes and the
        // GPU's packs of them, past their use.
        private var latest: MadeFaces? = null
        private var kept: List<Weak<MadeFaces>> = emptyList()

        /** [scene]'s faces by their makers, made from the last index made where it draws the same meshes. */
        fun of(scene: Scene): MadeFaces {
            latest?.takeIf { it.scene === scene }?.let { return it }
            val last = kept.mapNotNull { it.get() }
            last.firstOrNull { it.scene === scene }?.let { return it }
            return MadeFaces(scene, last).also {
                latest = it
                kept = (listOf(it) + last).take(KEPT).map(::Weak)
            }
        }

        private const val KEPT = 4

        // Whether every body of the bodies last asked of is another part's, and those bodies: asked once of each.
        private var othersChecked: Weak<SceneBodies>? = null
        private var allOthers = false

        /** Whether every body [scene] draws after its own is another part's: found once for each list of them. */
        private fun othersAfter(scene: Scene): Boolean {
            if (othersChecked?.get() !== scene.after) {
                allOthers = scene.after.bodies.all { ofAnotherPart(it.id) }
                othersChecked = Weak(scene.after)
            }
            return allOthers
        }
    }
}

/** Every name [faces] answer to, each as made before it was split: what [standingIn] asks to see whether a face is gone. */
internal fun namesIn(faces: List<Face>): Set<String> = faces.flatMapTo(HashSet()) { face -> face.origins.map { baseOf(it).value } }

/**
 * Which of the blends' faces named [blends] stand in for faces [theirs] says are some feature's (owner, 2026-11-24), by
 * their places among them: a blend's face between faces all theirs or standing in for theirs, as a fillet on an edge
 * between two of a shell's inside faces; or between faces one of which is theirs and is gone from the volume, whose
 * faces answer to [present], taken up whole by blends, as a fillet as wide as the face it rounds. Every edge treatment
 * alike: a fillet, a chamfer, a corner where three meet.
 */
internal fun standingIn(blends: List<FaceName>, present: Set<String>, theirs: (FaceName) -> Boolean): List<Int> {
    val taken = HashSet<String>()
    val placed = ArrayList<Int>()
    fun ours(side: FaceName) = theirs(side) || baseOf(side).value in taken
    var left = blends.indices.filter { blendSidesOf(blends[it]) != null }
    while (true) {
        val (now, later) = left.partition { at ->
            val sides = checkNotNull(blendSidesOf(blends[at]))
            sides.all(::ours) || sides.any { ours(it) && baseOf(it).value !in present }
        }
        if (now.isEmpty()) return placed.sorted()
        now.forEach { taken += baseOf(blends[it]).value }
        placed += now
        left = later
    }
}
