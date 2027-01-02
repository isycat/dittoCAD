package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.PropertyRow
import com.isycat.compose.ditto.ReferenceField

@Composable
@NonRestartableComposable
internal fun PanelStack.CornerPanel(session: Session, corners: SketchCorners) {
    val shape = session.view.sketch.tool
    AskingPanel(shape.title, SketchCommands.toolIcon(shape), session::applyTool, session::cancelTool, corners.applies, content = {
        PickedCorners(corners)
        Choice(Language.spoken.shape(), listOf(SketchTool.FILLET, SketchTool.CHAMFER), shape, { it.title }, onChoose = corners::shape)
        val label = if (shape == SketchTool.FILLET) Language.spoken.radius() else Language.spoken.distance()
        val opening = remember(corners, label) { InspectorOpening(label, {}, escaped = session::cancelTool) }
        CompositionLocalProvider(LocalValueSession provides null, LocalOpening provides opening) {
            NumberField(label, corners.written, corners::check, corners::size)
        }
        corners.warning?.let { Caption(it) }
    })
}

@Composable
private fun PickedCorners(corners: SketchCorners) {
    var listed by remember(corners) { mutableStateOf(false) }
    val count = corners.selected.size
    val summary = when (count) {
        0 -> null
        1 -> Language.spoken.oneCorner()
        else -> Language.spoken.countCorners(count)
    }
    PropertyRow(Language.spoken.picked()) {
        Box(Modifier.weight(1f)) {
            ReferenceField(
                summary,
                { listed = count > 0 },
                Language.spoken.picked(),
                Modifier.fillMaxWidth().testTag(TOOL_PICKED),
                placeholder = Language.spoken.pickCorner(),
                open = true,
                onClear = if (count > 0 || corners.first != null) ({ corners.remove() }) else null,
            )
            if (listed) {
                OpenMenu({
                    listed = false
                    corners.lit = null
                }, TOOL_PICKS) {
                    corners.selected.map { corner ->
                        MenuItem(
                            Language.spoken.cornerName(),
                            Icons.Outlined.Close,
                            detail = Units.shown.angle(corner.angle),
                            onLit = { corners.lit = corner },
                        ) {
                            corners.remove(corner)
                        }
                    }
                }
            }
        }
    }
}
