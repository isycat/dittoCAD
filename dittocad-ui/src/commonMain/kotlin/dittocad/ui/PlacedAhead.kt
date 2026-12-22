package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.viewport.Scene
import dittocad.viewport.SceneBodies
import dittocad.viewport.SceneBody

/**
 * A part's volumes made as [scene], placed where [at] puts them: among the other parts where the assembly places them
 * ([placedAmongOthers]), or as the part opened drawn from where the view stands, its [own]. [moved] of their meshes moved
 * there.
 */
internal class PlacedAhead(
    val scene: Scene,
    val at: Transform,
    /** The volumes placed, as found: the same where they were placed before but for those an edit made anew. */
    val found: SceneBodies,
    val moved: Int,
    /** Whether these are the part opened's own volumes, drawn as its own, not among the others. */
    val own: Boolean = false,
    /** The first of [found], those of the volumes [scene] drew as found before it ([SceneBodies.sharedWith]), placed. */
    val lead: SceneBodies = SceneBodies.NONE,
) {
    val bodies: List<SceneBody> get() = found.bodies

    /** The first [count] of the volumes placed, as found. */
    fun first(count: Int): SceneBodies = when (count) {
        lead.bodies.size -> lead
        bodies.size -> found
        else -> SceneBodies(bodies.subList(0, count).toList())
    }
}

/**
 * [scene]'s volumes placed by [place] where [at] puts them: as [before] placed them where it placed this scene so, else
 * those the scene draws first as found for the scene [before] placed carried on, and only those after them placed anew.
 */
internal fun placedAgain(scene: Scene, at: Transform, before: PlacedAhead?, place: (SceneBody) -> SceneBody): PlacedAhead {
    val was = before?.takeIf { it.at == at }
    if (was != null && was.scene === scene) return was
    // The volumes an edit left as they were, drawn first as found before, stand where they were placed for the
    // scene before: only those after them are placed anew.
    val own = scene.own
    val shared = was?.let { scene.found.sharedWith(it.scene.found) }
    val kept = shared?.let { was.first(it.count) } ?: SceneBodies.NONE
    // Those an edit made anew in their places are placed anew in them: no other.
    val anew = shared?.differing.orEmpty().associateWith { place(own[it]) }
    val lead = if (anew.isEmpty()) kept else kept.patched(anew.values.toList()) ?: SceneBodies(patchedList(kept.bodies, anew))
    val after = own.subList(lead.bodies.size, own.size).map(place)
    val found = when {
        after.isEmpty() -> lead
        lead.bodies.isEmpty() -> SceneBodies(after)
        else -> lead.then(after)
    }
    return PlacedAhead(scene, at, found, after.size, own = true, lead = lead)
}
