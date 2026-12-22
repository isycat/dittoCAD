package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Scene
import dittocad.viewport.anewSince
import dittocad.viewport.keeping
import dittocad.viewport.withOwn

/**
 * Scenes less the bodies hidden in them, each made from the last: an edit's step leaves out what was left out before it,
 * and asks only of the bodies it drew anew whether they are hidden.
 */
internal class HiddenApart {
    private class Kept(val whole: Scene, val hidden: Set<String>, val shown: Scene)

    private var last: Kept? = null

    /** [scene] without the bodies of ids [hidden]. */
    fun of(scene: Scene, hidden: Set<String>): Scene {
        val shown = last?.takeIf { it.hidden == hidden }?.let { again(it, scene) } ?: scene.keeping { it.id !in hidden }
        last = Kept(scene, hidden, shown)
        return shown
    }

    // Whether the bodies after its own are drawn where they were is asked of the scene, never of a point of theirs.
    @OptIn(MeshPlacing::class)
    private fun again(last: Kept, scene: Scene): Scene? {
        val was = last.whole
        val sameAfter = scene.after === was.after && scene.aside == was.aside && scene.afterSeen == was.afterSeen
        val anew = if (sameAfter) scene.found.anewSince(was.found) else null
        return anew?.let { bodies -> last.shown.found.patched(bodies.filter { it.id !in last.hidden }) }?.let(last.shown::withOwn)
    }
}

/** The ids of the bodies [scene] draws, looked up in it: none listed to ask whether one is there. */
internal class DrawnIds(private val scene: Scene) : AbstractSet<BodyId>() {
    override val size: Int get() = scene.bodies.size

    override fun iterator(): Iterator<BodyId> = scene.bodies.asSequence().map { BodyId(it.id) }.iterator()

    override fun contains(element: BodyId): Boolean = scene.body(element.value) != null
}
