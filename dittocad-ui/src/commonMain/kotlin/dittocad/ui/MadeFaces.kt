package dittocad.ui

import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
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

    // The bodies a feature of the part may have made, in the layers they are drawn in: those found before an edit asked
    // once, however many steps it takes, and those each step drew anew. Never another part's: its features share this
    // one's ids (regression case 571).
    private val layers = partLayers(scene)
    private val ofBase: BaseMakers = previous.firstNotNullOfOrNull { made -> made.ofBase.takeIf { it.base === layers.base } }
        ?: BaseMakers(layers.base, makersOfAll(layers.base.bodies, previous))
    private val ofCome: List<MeshMakers?> = makersOfAll(layers.come, previous)

    // The makers of [bodies]' meshes' faces, null for another part's: a mesh drawn in a scene before keeps its own.
    private fun makersOfAll(bodies: List<SceneBody>, previous: List<MadeFaces>): List<MeshMakers?> {
        bodiesLooked.add(bodies.size)
        val made = HashMap<BodyMesh, MeshMakers>()
        return bodies.map { body ->
            if (ofAnotherPart(body.id)) {
                null
            } else {
                made.getOrPut(body.mesh) {
                    previous.firstNotNullOfOrNull { it.makersOf(body.mesh) } ?: MeshMakers(body.mesh, makersIn(body.mesh))
                }
            }
        }
    }

    private fun makersOf(mesh: BodyMesh): MeshMakers? = ofBase.byMesh[mesh] ?: ofCome.firstOrNull { it?.mesh === mesh }

    // Each feature's faces, found the first time a feature is asked after: once a body, never once a face.
    private val byMaker = HashMap<FeatureId, List<Made>>()

    /** The faces [feature] made, in the scene's order of bodies and, within a body, of its mesh's faces. */
    fun of(feature: FeatureId): List<Made> = byMaker.getOrPut(feature) { of(setOf(feature)) }

    /** The faces any of [features] made, in the scene's order. */
    fun of(features: Set<FeatureId>): List<Made> = found(ofBase.placesOf(features)) { it.madeBy(features).sorted() }

    /**
     * What [features] made as it stands in the scene, in its order: the faces they made, and each face of an edge
     * treatment (a fillet, a chamfer, any blend) made after them that stands in for theirs, as [MeshMakers.standingIn]
     * finds them. Only faces the scene holds: none the features after them took away.
     */
    fun standing(features: Set<FeatureId>): List<Made> =
        found(ofBase.placesNaming(features)) { (it.madeBy(features) + it.standingIn(features)).sorted() }

    // The faces [find] gives the places of in each mesh: of the base's bodies at [places], and those drawn anew.
    private inline fun found(places: List<Int>, find: (MeshMakers) -> List<Int>): List<Made> {
        val made = ArrayList<Made>()
        layers.inOrder(places) { ofBase, entry, place ->
            val (body, makers) = if (ofBase) layers.base.bodies[entry] to this.ofBase.meshes[entry] else layers.come[entry] to ofCome[entry]
            if (makers != null) find(makers).forEach { made += made(place, body, it) }
        }
        return made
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
    private class MeshMakers(val mesh: BodyMesh, val makers: Map<FeatureId, IntArray>) {
        /** The places of the faces [features] made. */
        fun madeBy(features: Set<FeatureId>): List<Int> = features.flatMap { makers[it]?.asList().orEmpty() }

        /** Each blend face's place by every feature named among the faces it lies between, however deep. */
        val mentioning: Map<FeatureId, IntArray> by lazy {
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

    /** The makers of the faces of [base], bodies found once for every step of an edit: [meshes], each body's, by its place. */
    private class BaseMakers(val base: SceneBodies, val meshes: List<MeshMakers?>) {
        val byMesh: Map<BodyMesh, MeshMakers> = meshes.filterNotNull().associateBy { it.mesh }

        private val made: Map<FeatureId, List<Int>> by lazy { placesBy { it.makers.keys } }
        private val naming: Map<FeatureId, List<Int>> by lazy { placesBy { it.makers.keys + it.mentioning.keys } }

        /** The places of the bodies any of [features] made a face of. */
        fun placesOf(features: Set<FeatureId>): List<Int> = made.placesOf(features)

        /** The places of the bodies any of [features] made a face of, or a blend of whose lies beside one of theirs. */
        fun placesNaming(features: Set<FeatureId>): List<Int> = naming.placesOf(features)

        private fun Map<FeatureId, List<Int>>.placesOf(features: Set<FeatureId>): List<Int> =
            features.singleOrNull()?.let { this[it].orEmpty() } ?: features.flatMap { this[it].orEmpty() }.distinct().sorted()

        private fun placesBy(features: (MeshMakers) -> Set<FeatureId>): Map<FeatureId, List<Int>> {
            val places = HashMap<FeatureId, MutableList<Int>>()
            meshes.forEachIndexed { at, mesh -> mesh?.let(features)?.forEach { places.getOrPut(it, ::ArrayList) += at } }
            return places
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
    }
}

/**
 * Every body of the part being edited there is to draw, hidden or not, that [feature] made a face of: never another
 * part's, whose features share its ids (regression case 571).
 */
internal fun PartView.bodiesMadeBy(feature: FeatureId): Set<BodyId> =
    MadeFaces.of(drawing.ownAlone).also { ownMade = it }.of(feature).mapTo(LinkedHashSet()) { BodyId(it.body.id) }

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
