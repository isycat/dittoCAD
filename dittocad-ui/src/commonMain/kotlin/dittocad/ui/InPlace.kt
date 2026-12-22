package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.Part
import dittocad.model.document.composedAs
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.elementMaking
import dittocad.model.evaluation.leadSharedWith
import dittocad.viewport.SceneBodies
import dittocad.viewport.SceneBody
import dittocad.viewport.anewSince
import dittocad.viewport.body

/** [element] of [part] as an evaluation left it: its [own] volumes, and [scene], what the part draws. */
internal class ElementMade(val element: ElementId, val part: Part, val scene: SceneBodies, val own: Map<BodyId, Volume>)

/**
 * An element as it is edited in place: its own volumes, each as [draw] draws it where the part does not draw it so, and
 * every volume made outside it as the part draws it. Each is made from the last: a step of an edit draws anew only the
 * volumes it changed.
 */
internal class InPlace(private val draw: (BodyId, Volume) -> SceneBody) {
    private var last: Pair<ElementMade, SceneBodies>? = null

    /** What is drawn as [made]'s element is edited in place. */
    fun of(made: ElementMade): SceneBodies {
        val drawn = last?.let { (was, drawn) -> changedSince(was, made)?.let(drawn::patched) } ?: whole(made)
        last = made to drawn
        return drawn
    }

    private fun whole(made: ElementMade): SceneBodies {
        val inside = made.part.within(made.element)
        return SceneBodies(
            made.own.map { (id, volume) -> made.drawn(id, volume) } +
                made.scene.bodies.filter { made.part.elementMaking(BodyId(it.id)) !in inside },
        )
    }

    /** The bodies drawn otherwise in [made] than in [was]; null where more than volumes in their places changed. */
    private fun changedSince(was: ElementMade, made: ElementMade): List<SceneBody>? {
        if (was.element != made.element || !made.part.composedAs(was.part)) return null
        val around = made.scene.anewSince(was.scene)
        val own = ownChanged(was.own, made.own)
        if (around == null || own == null) return null
        val (ownDrawn, others) = around.partition { BodyId(it.id) in made.own }
        val inside = made.part.within(made.element)
        return (own + ownDrawn.map { BodyId(it.id) }).map { id -> made.drawn(id, made.own.getValue(id)) } +
            others.filter { made.part.elementMaking(BodyId(it.id)) !in inside }
    }

    // The volumes [now] holds otherwise than [was]; null where it holds others.
    private fun ownChanged(was: Map<BodyId, Volume>, now: Map<BodyId, Volume>): Set<BodyId>? {
        val shared = now.leadSharedWith(was)
        return when {
            now.size != was.size -> null
            shared != null -> shared.replaced.takeIf { shared.after.isEmpty() }
            else -> comparedOwn(was, now)
        }
    }

    // [ownChanged] where the element was made whole: its volumes are held against those before in turn, nothing made of any.
    private fun comparedOwn(was: Map<BodyId, Volume>, now: Map<BodyId, Volume>): Set<BodyId>? {
        val changed = HashSet<BodyId>()
        val before = was.entries.iterator()
        for ((id, volume) in now) {
            val (idBefore, volumeBefore) = before.next()
            if (id != idBefore) return null
            if (volume !== volumeBefore) changed += id
        }
        return changed
    }

    private fun ElementMade.drawn(id: BodyId, volume: Volume): SceneBody =
        scene.body(id.value)?.takeIf { volume.drawnBy(it) } ?: draw(id, volume)
}
