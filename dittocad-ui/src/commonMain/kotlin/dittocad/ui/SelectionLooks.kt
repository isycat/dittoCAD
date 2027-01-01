package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdsClick
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.SquareFoot
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.ViewWeek
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.PatternFeature
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SweepFeature

/** What [selection] is drawn with beside its name: what the elements panel draws it with, and a pick by its kind. */
internal fun iconOf(session: Session, selection: Selection): ImageVector? = when (selection) {
    Selection.Empty -> if (session.view.inPart) Icons.Outlined.ViewInAr else Icons.Outlined.Description
    is Selection.Part -> Icons.Outlined.ViewInAr
    is Selection.Assembly -> Icons.Outlined.Widgets
    is Selection.Element -> Icons.Outlined.Category
    is Selection.Feature -> session.part.featureOrNull(selection.id)?.let { iconOf(it, session.wayOf(it)) }
    is Selection.Body -> session.part.featureOrNull(selection.id.creator)?.let { iconOf(it, session.wayOf(it)) }
    is Selection.Bodies, is Selection.Rows -> Icons.Outlined.Layers
    is Selection.Faces, is Selection.Regions -> Icons.Outlined.CropSquare
    is Selection.Edges, is Selection.Vertices, is Selection.Mixed, is Selection.SketchedPoints -> null
}

/** What the open tool is drawn with, as the button that opens it is. */
internal val OpenTool.icon: ImageVector get() = when (this) {
    is OpenTool.Move -> tool.handle.icon
    is OpenTool.Cut -> Icons.Outlined.ContentCut
    is OpenTool.ScaleByDimension -> Icons.Outlined.SquareFoot
    is OpenTool.Construct -> HoldTools.iconOfTool(tool.tool.tool) ?: Icons.Outlined.AdsClick
    is OpenTool.Awaiting -> tool.command.icon ?: Icons.Outlined.AdsClick
    else -> Icons.Outlined.AdsClick
}

/** What the tool that makes the feature it has open in [session] is drawn with, as its button is; null for one drawn as what it makes. */
internal fun OpenTool.Operation.iconIn(session: Session): ImageVector? = when (val made = session.part.featureOrNull(feature)?.definition) {
    is ExtrudeFeature -> if (made.operation is Operation.Cut) Icons.Outlined.ContentCut else Icons.Outlined.Upload
    is RevolveFeature -> Icons.Outlined.Autorenew
    is SweepFeature -> Icons.Outlined.Timeline
    is LoftFeature -> Icons.Outlined.Layers
    is PatternFeature -> Icons.Outlined.ViewWeek
    is MirrorFeature -> Icons.Outlined.Flip
    is CodeFeature -> Icons.Outlined.Code
    else -> null
}
