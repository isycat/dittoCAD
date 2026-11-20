package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import dittocad.model.document.ElementId
import dittocad.model.document.isLocked
import dittocad.model.document.locking
import dittocad.model.document.lockingPart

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
 * parts, owner 2026-11-20): locked, nothing it holds, however deep, nor where it stands, can be changed until it is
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
const val LOCK_TITLE = "Lock"
const val UNLOCK_TITLE = "Unlock"
