package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.DraftFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchPlane

/**
 * The values a feature of its kind is set by, each as [this] has it now, declared once: the inspector draws its fields
 * from them, and the tool that makes it takes them, starting where the definition it makes starts them. Null for a kind
 * whose inspector still draws its own fields.
 */
fun FeatureDefinition.values(): List<ToolInput>? = when (this) {
    is BlendFeature -> listOf(
        ToolInput.Choice("shape", "Shape", BlendShape.entries.map(::shapeWord), shapeWord(shape)) { word ->
            copy(shape = BlendShape.entries.first { shapeWord(it) == word })
        },
        ToolInput.Size(if (shape == BlendShape.FILLET) SizeField.RADIUS else SizeField.DISTANCE, size),
        // Edges are blended as picked; the edges they run on into smoothly can be included at any time (report 637).
        ToolInput.Choice("tangent_edges", "Tangent edges", listOf(INCLUDED, LEFT_OUT), if (chain) INCLUDED else LEFT_OUT) {
            copy(chain = it == INCLUDED)
        },
    )
    is ShellFeature -> listOf(ToolInput.Size(SizeField.THICKNESS, thickness))
    is DraftFeature -> listOf(
        ToolInput.Size(SizeField.ANGLE, angle),
        ToolInput.Choice("neutral_plane", "Neutral plane", SketchPlane.entries.map { it.name }, plane.name) {
            copy(plane = SketchPlane.valueOf(it))
        },
        ToolInput.Point("through", "Through", origin) { copy(origin = it) },
        ToolInput.Choice("pull", "Pull", listOf(ALONG_NORMAL, AGAINST_NORMAL), if (flipped) AGAINST_NORMAL else ALONG_NORMAL) {
            copy(flipped = it == AGAINST_NORMAL)
        },
    )
    else -> null
}

private fun shapeWord(shape: BlendShape) = shape.word.replaceFirstChar(Char::uppercase)

private const val INCLUDED = "Included"
private const val LEFT_OUT = "Left out"
private const val ALONG_NORMAL = "Along the normal"
private const val AGAINST_NORMAL = "Against the normal"
