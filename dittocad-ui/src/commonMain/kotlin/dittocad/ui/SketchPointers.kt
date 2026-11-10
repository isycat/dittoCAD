package dittocad.ui

import androidx.compose.ui.input.pointer.PointerIcon

/**
 * The pointer over the view as the sketch says: a crosshair while a sketch is placed and while a tool places points or
 * reshapes, the hand over the piece the trim tool would take; elsewhere the platform's own.
 */
fun pointerOf(session: Session): PointerIcon {
    val mode = session.view.sketch
    return when {
        mode.placing -> PointerIcon.Crosshair
        mode.feature == null || mode.tool == SketchTool.SELECT -> PointerIcon.Default
        mode.trimming != null -> PointerIcon.Hand
        else -> PointerIcon.Crosshair
    }
}
