package dittocad.ui

import dittocad.model.document.Part
import dittocad.viewport.FaceKey
import dittocad.viewport.Scene
import dittocad.viewport.Work

/**
 * The faces each selection lights, worked out once for the scene and part as they are. A frame asks for several at
 * once, as the selection's and the part under the pointer's, so each is kept beside the others rather than one
 * replacing the next; a new scene or part forgets them all.
 */
internal class HighlightedFaces {
    /** The selections worked out. */
    val work = Work()

    private var scene: Scene? = null
    private var part: Part? = null
    private val bySelection = LinkedHashMap<Selection, List<FaceKey>>()

    fun of(scene: Scene, part: Part, selection: Selection, find: () -> List<FaceKey>): List<FaceKey> {
        if (scene !== this.scene || part != this.part) {
            bySelection.clear()
            this.scene = scene
            this.part = part
        }
        bySelection[selection]?.let { return it }
        work.add()
        val found = find()
        if (bySelection.size >= KEPT) bySelection.remove(bySelection.keys.first())
        bySelection[selection] = found
        return found
    }

    private companion object {
        // Selections kept for one scene: the few a frame asks for, and those the pointer passed over lately.
        const val KEPT = 8
    }
}
