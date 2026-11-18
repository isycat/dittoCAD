package dittocad.ui

import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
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
    // Only the part being edited's bodies: another part's features share its ids (owner report 571).
    private val byMesh: Map<BodyMesh, Map<FeatureId, IntArray>> = scene.bodies.filterNot { ofAnotherPart(it.id) }.associate { body ->
        body.mesh to (previous.firstNotNullOfOrNull { it.byMesh[body.mesh] } ?: makersIn(body.mesh))
    }

    // Where each body's faces start among the scene's.
    private val firsts = scene.bodies.runningFold(0) { first, body -> first + body.mesh.faces.size }

    // Each feature's faces, found the first time a feature is asked after: once a body, never once a face.
    private val byMaker = HashMap<FeatureId, List<Made>>()

    /** The faces [feature] made, in the scene's order of bodies and, within a body, of its mesh's faces. */
    fun of(feature: FeatureId): List<Made> = byMaker.getOrPut(feature) {
        scene.bodies.flatMapIndexed { index, body ->
            byMesh[body.mesh]?.takeUnless { ofAnotherPart(body.id) }?.get(feature)?.map { at -> made(index, body, at) }.orEmpty()
        }
    }

    /** The faces any of [features] made, in the scene's order. */
    fun of(features: Set<FeatureId>): List<Made> = scene.bodies.flatMapIndexed { index, body ->
        val makers = byMesh[body.mesh]?.takeUnless { ofAnotherPart(body.id) } ?: return@flatMapIndexed emptyList()
        features.flatMap { feature -> makers[feature]?.asList().orEmpty() }.sorted().map { at -> made(index, body, at) }
    }

    private fun made(index: Int, body: SceneBody, at: Int) = Made(body, body.mesh.faces[at], scene.faces[firsts[index] + at])

    private fun makersIn(mesh: BodyMesh): Map<FeatureId, IntArray> {
        work.add(mesh.faces.size)
        return mesh.faces.indices.groupBy { makerOf(mesh.faces[it].face.name) }.mapValues { it.value.toIntArray() }
    }

    companion object {
        /** The faces read to find their makers, since the start: each mesh's once. */
        val work = Work()

        // The last few scenes' indexes. The model's scene and the scene being painted are each asked in a frame.
        private var kept: List<MadeFaces> = emptyList()

        /** [scene]'s faces by their makers, made from the last index made where it draws the same meshes. */
        fun of(scene: Scene): MadeFaces {
            val last = kept
            last.firstOrNull { it.scene === scene }?.let { return it }
            return MadeFaces(scene, last).also { kept = (listOf(it) + last).take(KEPT) }
        }

        private const val KEPT = 4
    }
}
