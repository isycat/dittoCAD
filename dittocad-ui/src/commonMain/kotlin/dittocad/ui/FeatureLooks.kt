package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Details
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.JoinInner
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.RoundedCorner
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoColors
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.DraftFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.Feature
import dittocad.model.document.ImageFeature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Operation
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.sphere
import dittocad.model.evaluation.FaceWay
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.cuts

/**
 * How a feature looks wherever it is listed, one look for each kind (the colours are in
 * interface-design.md): what makes or changes a volume by an operation shows the operation, a new volume, an add, a cut
 * or an intersection, whatever made it, so an extrusion that cuts is an extrusion with a cut's icon; construction
 * geometry its shape; what reshapes a volume in place its own icon.
 */
fun iconOf(feature: Feature, way: FaceWay? = null): ImageVector = when (val definition = feature.definition) {
    is SketchFeature -> Icons.Outlined.Draw
    is ConstructionFeature -> iconOf(definition.datum)
    is ImageFeature -> Icons.Outlined.Image
    is FaceMoveFeature -> iconOf(if (takes(definition, way)) Operation.Cut() else Operation.Add())
    is ShellFeature -> Glyphs.Shell
    is DraftFeature -> Icons.Outlined.Details
    is FaceDeleteFeature -> Icons.Outlined.DeleteSweep
    is FaceConstraintFeature -> Icons.Outlined.PushPin
    is BlendFeature -> if (definition.shape == BlendShape.CHAMFER) Glyphs.Chamfer else Icons.Outlined.RoundedCorner
    is ImportedFeature -> if (definition.sphere != null) Icons.Outlined.Language else Icons.Outlined.ViewInAr
    else -> iconOf(definition.operation)
}

/**
 * Whether a face move takes volume away: as what it made says, [way], where it is known, out on one side and in on the
 * other counted as taking; else as its distance is written.
 */
private fun takes(definition: FaceMoveFeature, way: FaceWay?): Boolean = way?.let { it != FaceWay.OUT } ?: definition.cuts

/** Where the face move [feature] took its face, as the evaluation found it; null for anything else, or before it is made. */
internal fun Session.wayOf(feature: Feature): FaceWay? =
    ((evaluation.outcomes[feature.id] as? FeatureOutcome.Done)?.way).takeIf { feature.definition is FaceMoveFeature }

/** The icon of what [operation] does: a new volume, an add, a cut, an intersection. */
fun iconOf(operation: Operation?): ImageVector = when (operation) {
    is Operation.Add -> Icons.Outlined.AddCircleOutline
    is Operation.Cut -> Icons.Outlined.RemoveCircleOutline
    is Operation.Intersect -> Icons.Outlined.JoinInner
    else -> Icons.Outlined.ViewInAr
}

/** What [feature] does to the volumes, in a word, for its icon: "New volume", "Add", "Cut", "Intersect"; null where it has no operation. */
fun wordOf(feature: Feature, way: FaceWay? = null): String? = when (feature.definition.operation) {
    null -> (feature.definition as? FaceMoveFeature)?.let {
        if (way ==
            FaceWay.BOTH
        ) {
            Language.spoken.cutAndAdd()
        } else if (takes(it, way)) {
            Language.spoken.cut()
        } else {
            Language.spoken.add()
        }
    }
    is Operation.Add -> Language.spoken.add()
    is Operation.Cut -> Language.spoken.cut()
    is Operation.Intersect -> Language.spoken.intersect()
    Operation.NewBody -> Language.spoken.newVolume()
}

/**
 * The colour of [feature]'s icon: green where it makes or adds volume, red where it takes volume away (a cut, an
 * intersection, a cutting plane), the neutral yellow for construction geometry, the accent for a sketch, and the
 * muted text colour for what reshapes a volume in place.
 */
@Composable
fun tintOf(feature: Feature, way: FaceWay? = null): Color = Ditto.colors.tintOf(feature, way)

/** [tintOf] in these colours. */
internal fun DittoColors.tintOf(feature: Feature, way: FaceWay? = null): Color {
    val colors = this
    return when (tintKindOf(feature, way)) {
        RowTint.SKETCH -> colors.primary
        RowTint.TAKES -> colors.error
        RowTint.CONSTRUCTING -> Constructing
        RowTint.ADDS -> Included
        RowTint.RESHAPES -> colors.onSurfaceVariant
    }
}

/** Which of the colours [tintOf] gives [feature] stands for, apart from the theme: what its row is compared by. */
enum class RowTint { SKETCH, TAKES, CONSTRUCTING, ADDS, RESHAPES }

/** The colour [tintOf] gives [feature], by what it stands for. */
fun tintKindOf(feature: Feature, way: FaceWay? = null): RowTint = when (val definition = feature.definition) {
    is SketchFeature -> RowTint.SKETCH
    is ConstructionFeature -> if (definition.cutting != null) RowTint.TAKES else RowTint.CONSTRUCTING
    is ImageFeature -> RowTint.RESHAPES
    is ImportedFeature -> if (definition.operation is Operation.Cut ||
        definition.operation is Operation.Intersect
    ) {
        RowTint.TAKES
    } else {
        RowTint.ADDS
    }
    is FaceMoveFeature -> if (takes(definition, way)) RowTint.TAKES else RowTint.ADDS
    else -> when (definition.operation) {
        null -> RowTint.RESHAPES
        is Operation.Cut, is Operation.Intersect -> RowTint.TAKES
        else -> RowTint.ADDS
    }
}

/** A plane: a flat sheet seen at a slant, a rectangle, drawn in outline as the icons are. */
val PlaneIcon: ImageVector by lazy {
    ImageVector.Builder(Language.spoken.plane(), ICON.dp, ICON.dp, ICON, ICON).path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = STROKE,
        strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(LEFT_TOP, TOP)
        lineTo(RIGHT_TOP, TOP)
        lineTo(RIGHT_BOTTOM, BOTTOM)
        lineTo(LEFT_BOTTOM, BOTTOM)
        close()
    }.build()
}

// The plane's corners on a 24 unit square, as Material's icons are drawn, and the width of its outline.
private const val ICON = 24f
private const val STROKE = 2f
private const val TOP = 6f
private const val BOTTOM = 18f
private const val LEFT_TOP = 7f
private const val RIGHT_TOP = 22f
private const val RIGHT_BOTTOM = 17f
private const val LEFT_BOTTOM = 2f
