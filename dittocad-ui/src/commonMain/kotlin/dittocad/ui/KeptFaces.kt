package dittocad.ui

import dittocad.model.document.Part
import dittocad.model.document.composedAs
import dittocad.viewport.FaceKey
import dittocad.viewport.Scene
import dittocad.viewport.SceneBodies
import dittocad.viewport.SceneBody
import dittocad.viewport.SceneLayers
import dittocad.viewport.Weak

/** What is in which element of [part]: equal to that of another where [Part.composedAs] says. */
internal class Composed(private val part: Part) {
    override fun equals(other: Any?): Boolean = other is Composed && part.composedAs(other.part)

    override fun hashCode(): Int = part.features.size
}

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

/**
 * The bodies of [scene] that may be the part edited's, in the layers they are drawn in: its own, where every body drawn
 * after them is another part's, as while a part is edited among the others; else every body it draws.
 */
internal fun partLayers(scene: Scene): SceneLayers = if (othersAfter(scene)) {
    scene.found.layers
} else {
    SceneLayers.anew(scene.bodies)
}

/**
 * Hands [each], in the scene's order, every place these layers draw a body at among those [asked] of the base, but where
 * another is drawn in place of it, and those of the bodies drawn anew: the body's place in its layer, told true for the
 * base, and its place in the scene.
 */
internal inline fun SceneLayers.inOrder(asked: List<Int>, each: (ofBase: Boolean, entry: Int, place: Int) -> Unit) {
    var next = 0
    for (place in asked) {
        while (next < come.size && comeAt[next] < place) each(false, next, comeAt[next++])
        if (place !in gone) each(true, place, place)
    }
    while (next < come.size) each(false, next, comeAt[next++])
}

/**
 * The faces of the part edited that some question picks out, by what was found of them for the scene before: each step of
 * an edit asks it only of the bodies it drew anew, however many others the part has.
 */
internal class KeptFaces {
    private var base: Weak<SceneBodies>? = null
    private var question: Any? = null

    // The places of the base's bodies with any such face, and those faces' places in their meshes.
    private var found: Map<Int, IntArray> = emptyMap()
    private var places: List<Int> = emptyList()

    /** How many bodies were asked: work, counted and never timed. */
    var bodiesAsked = 0L
        private set

    /** The faces of [scene] that [find] gives the places of in each body's mesh, in order, as [question] asks of it. */
    fun of(scene: Scene, question: Any, find: (SceneBody) -> IntArray): List<FaceKey> {
        val layers = partLayers(scene)
        if (base?.get() !== layers.base || this.question != question) {
            found = LinkedHashMap<Int, IntArray>().also { into ->
                layers.base.bodies.forEachIndexed { at, body -> asked(body, find).let { if (it.isNotEmpty()) into[at] = it } }
            }
            places = found.keys.toList()
            base = Weak(layers.base)
            this.question = question
        }
        val faces = ArrayList<FaceKey>()
        layers.inOrder(places) { ofBase, entry, place ->
            (if (ofBase) found.getValue(entry) else asked(layers.come[entry], find)).forEach { faces += scene.keyAt(place, it) }
        }
        return faces
    }

    private fun asked(body: SceneBody, find: (SceneBody) -> IntArray): IntArray {
        if (ofAnotherPart(body.id)) return NOTHING
        bodiesAsked++
        return find(body)
    }

    private companion object {
        val NOTHING = IntArray(0)
    }
}
