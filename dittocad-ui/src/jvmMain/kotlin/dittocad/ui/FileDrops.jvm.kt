package dittocad.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import java.io.File
import java.net.URI

/** Files dragged from the system's file manager: the window takes the drop, and [onFiles] gets their paths. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
internal actual fun Modifier.fileDrops(onFiles: (List<String>) -> Unit): Modifier = composed {
    val target = remember(onFiles) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val paths = filesIn(event)
                if (paths.isNotEmpty()) onFiles(paths)
                return paths.isNotEmpty()
            }
        }
    }
    dragAndDropTarget(shouldStartDragAndDrop = { it.dragData() is DragData.FilesList }, target = target)
}

/** The paths of the files [event] carries, as the system names them in URIs; none where it carries no files. */
@OptIn(ExperimentalComposeUiApi::class)
private fun filesIn(event: DragAndDropEvent): List<String> =
    (event.dragData() as? DragData.FilesList)?.readFiles().orEmpty().mapNotNull { pathOf(it) }

/** The path a dropped file's [uri] names: a file: URI as the system writes it, or a plain path. */
internal fun pathOf(uri: String): String? = runCatching { if (uri.startsWith("file:")) File(URI(uri)).path else uri }.getOrNull()
