package dittocad.ui

import dittocad.model.document.BodyId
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

    /** How many lists were made sets, over the view's life: what a turning frame adds none to. */
    var setsMade = 0
        private set

    // The last lists of faces asked for as sets, by identity, each with its set and the bodies it is on.
    private val sets = ArrayDeque<Triple<List<FaceKey>, Set<FaceKey>, Set<String>>>()

    /**
     * [faces], one of the lists [of] found, as a set, with the bodies they are on: worked out once a list, never again as
     * each frame of a turning view asks what a size would be drawn over (regression case 628).
     */
    fun setsOf(faces: List<FaceKey>): Pair<Set<FaceKey>, Set<String>> {
        sets.firstOrNull { it.first === faces }?.let { return it.second to it.third }
        setsMade++
        val set = faces.toSet()
        val made = Triple(faces, set, set.mapTo(HashSet()) { it.body })
        if (sets.size >= KEPT) sets.removeFirst()
        sets.addLast(made)
        return made.second to made.third
    }

    /** How many lists' volumes were found, over the view's life: what asking again of the same selection adds none to. */
    var bodiesMade = 0
        private set

    // The last lists of faces asked for their bodies, by identity, each with them.
    private val bodies = ArrayDeque<Pair<List<FaceKey>, Set<BodyId>>>()

    /**
     * The volumes [faces], one of the lists [of] found, are on: worked out once a list. Every command the action bar
     * asks after whether it moves what is picked asked it again, every face of a part picked whole made a volume's
     * name anew each time (2026-11-19: a part of the RC buggy clicked froze the window).
     */
    fun bodiesOf(faces: List<FaceKey>): Set<BodyId> {
        bodies.firstOrNull { it.first === faces }?.let { return it.second }
        bodiesMade++
        val made = faces to setsOf(faces).second.mapTo(HashSet(), ::BodyId)
        if (bodies.size >= KEPT) bodies.removeFirst()
        bodies.addLast(made)
        return made.second
    }

    private companion object {
        // Selections kept for one scene: the few a frame asks for, and those the pointer passed over lately.
        const val KEPT = 8
    }
}
