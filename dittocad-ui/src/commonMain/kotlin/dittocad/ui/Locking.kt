package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.LockedThing
import dittocad.model.document.SketchConstraint
import dittocad.model.document.isLocked
import dittocad.model.document.locking
import dittocad.model.document.lockingContents
import dittocad.model.document.lockingPart
import dittocad.model.evaluation.lockedRound

/**
 * What Lock or Unlock acts on: each element, volume and part selected, one or several (docs/ux-standards.md, "Every
 * action takes the whole selection"); null where anything else is selected with them.
 */
private fun Session.lockable(): List<Selection>? = view.selection.items.takeIf { it.isNotEmpty() }?.takeIf { items ->
    items.all { picked ->
        when (picked) {
            is Selection.Element -> picked.id in part.elementsById
            is Selection.Feature -> part.featureOrNull(picked.id) != null
            is Selection.Part -> picked.id in document.partsById
            else -> false
        }
    }
}

/** Whether [picked] is locked itself. */
private fun Session.lockedItself(picked: Selection): Boolean = when (picked) {
    is Selection.Element -> part.element(picked.id).locked
    is Selection.Feature -> part.featureOrNull(picked.id)?.locked == true
    is Selection.Part -> document.partsById[picked.id]?.locked == true
    else -> false
}

/** Whether Lock would unlock what is selected: every one of them is locked. */
private fun Session.unlocks(): Boolean = lockable()?.all(::lockedItself) == true

/**
 * Locks each element, volume and part selected, or unlocks them where every one is locked (report 487; volumes and
 * parts): locked, nothing it holds, however deep, nor where it stands, can be changed until it is
 * unlocked. One undo step.
 */
fun Session.toggleLock() {
    val picked = lockable() ?: return
    val locked = !unlocks()
    val next = picked.fold(document) { made, one ->
        when (one) {
            is Selection.Element -> made.updatingPart(active) { it.locking(one.id, locked) }
            is Selection.Feature -> made.updatingPart(active) { it.locking(one.id, locked) }
            is Selection.Part -> made.lockingPart(one.id, locked)
            else -> made
        }
    }
    changeDocument(next)
}

/** Locks what [element] holds from outside its own edit context, or unlocks it: one undo step. */
fun Session.setContentsLocked(element: ElementId, locked: Boolean) = change(part.lockingContents(element, locked))

/** Whether [element] is locked, itself or by an element round it, as its row shows. */
fun Session.isLocked(element: ElementId): Boolean = element in part.elementsById && part.isLocked(element)

/** Lock and Unlock, one command for the element selected, worded and drawn as what it would do. */
internal fun lockCommand(category: String) = Command(
    LOCK,
    LOCK_TITLE,
    category,
    Icons.Outlined.Lock,
    forSelection = true,
    available = { workspace -> workspace.front?.let { it.view.sketch.feature == null && it.lockable() != null } == true },
    looks = { workspace ->
        workspace.front?.let { session ->
            Look(UNLOCK_TITLE, Icons.Outlined.LockOpen).takeIf { session.unlocks() }
        }
    },
) { it.front?.toggleLock() }

const val LOCK = "element.lock"
val LOCK_TITLE: String get() = Language.spoken.lock()
val UNLOCK_TITLE: String get() = Language.spoken.unlock()

/**
 * What is locked that an edit just tried to change, which the heads-up place offers to unlock, one question for every
 * kind (one card, one look, one wording): a parameter a handle or a typed size would change, or an
 * element, a volume or a part.
 */
sealed interface Unlocking {
    val name: String

    data class OfParameter(override val name: String) : Unlocking

    data class OfDimension(
        val sketch: FeatureId,
        val index: Int,
        val constraint: SketchConstraint,
        override val name: String,
    ) : Unlocking

    data class OfThing(val thing: LockedThing) : Unlocking {
        override val name: String get() = thing.name
    }
}

/** Unlocks what [offer] names, one undo step, and stops offering it. */
fun Session.unlock(offer: Unlocking) {
    view.unlockOffer = null
    when (offer) {
        is Unlocking.OfParameter -> unlockParameter(offer.name)
        is Unlocking.OfDimension -> editSketch(offer.sketch) { it.released(offer) }
        is Unlocking.OfThing -> when (val thing = offer.thing) {
            is LockedThing.OfElement -> changeDocument(document.updatingPart(thing.part) { it.locking(thing.id, false) })
            is LockedThing.OfContents -> changeDocument(document.updatingPart(thing.part) { it.lockingContents(thing.id, false) })
            is LockedThing.OfVolume -> changeDocument(document.updatingPart(thing.part) { it.locking(thing.id, false) })
            is LockedThing.OfPart -> changeDocument(document.lockingPart(thing.part, false))
        }
    }
}

internal fun Session.locksForSizes(feature: Feature?): (DrivenSize) -> Unlocking? {
    val sketch = view.sketch.feature
    val definition = sketchOf(this, sketch)
    if (sketch != null && definition != null) {
        return { size ->
            (size.stands as? SketchItem.Constraint)?.index?.let { index ->
                definition.constraints.getOrNull(index)?.let { Unlocking.OfDimension(sketch, index, it, size.annotation.text) }
            }
        }
    }
    val lock = lockOn(feature)?.let { Unlocking.OfThing(it) }
    val locked = lockedParameters()
    return { size ->
        lock ?: NAME.findAll(size.expression).firstOrNull { it.value in locked }?.let { Unlocking.OfParameter(it.value) }
    }
}

private fun Session.lockOn(feature: Feature?): LockedThing? {
    val parent = part.lockedRound(feature?.element, view.editing)?.let(part::element)
    return when {
        part.locked -> LockedThing.OfPart(part.id, part.name)
        parent?.locked == true -> LockedThing.OfElement(part.id, parent.id, parent.name)
        parent != null -> LockedThing.OfContents(part.id, parent.id, parent.name)
        feature?.locked == true -> LockedThing.OfVolume(part.id, feature.id, feature.name)
        else -> null
    }
}
