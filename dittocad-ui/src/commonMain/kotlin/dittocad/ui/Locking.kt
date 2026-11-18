package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import dittocad.model.document.ElementId
import dittocad.model.document.isLocked
import dittocad.model.document.locking

/** The element selected, which Lock or Unlock acts on. */
private fun Session.lockable(): ElementId? = (view.selection as? Selection.Element)?.id?.takeIf { it in part.elementsById }

/**
 * Locks the element selected, or unlocks it where it is locked (report 487):
 * locked, nothing it holds, however deep, nor where it stands, can be changed until it is unlocked. One undo step.
 */
fun Session.toggleLock() {
    val element = lockable() ?: return
    val locked = part.element(element).locked
    change(part.locking(element, !locked))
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
        workspace.front?.lockable()?.let { element ->
            if (workspace.front?.part?.element(element)?.locked == true) Look(UNLOCK_TITLE, Icons.Outlined.LockOpen) else null
        }
    },
) { it.front?.toggleLock() }

const val LOCK = "element.lock"
const val LOCK_TITLE = "Lock"
const val UNLOCK_TITLE = "Unlock"
