package dittocad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The app's own icons where Material has none to say it (report 368), drawn as Material's outlined icons are, on its
 * 24-unit grid, and tinted as they are.
 */
object Glyphs {
    /**
     * A chamfer: Material's rounded corner, the fillet's icon, its corner cut flat; the dotted sides the corner's faces
     * as there.
     */
    val Chamfer: ImageVector = glyph(
        Language.spoken.chamfer(),
        "M19 19h2v2h-2v-2zm0-2h2v-2h-2v2zM3 13h2v-2H3v2zm0 4h2v-2H3v2zm0-8h2V7H3v2zm0-4h2V3H3v2zm4 0h2V3H7v2zm8 16h2v-2h-2v2z" +
            "m-4 0h2v-2h-2v2zm4 0h2v-2h-2v2zm-8 0h2v-2H7v2zm-4 0h2v-2H3v2zM11 3h4l6 6v4h-2V9.83L14.17 5H11V3z",
    )

    /** A shell: a volume cut through, hollowed to a wall all round; its opening, the face taken away, dotted as the fillet's faces are. */
    val Shell: ImageVector = glyph(
        Language.spoken.shell(),
        "M3 3h2v16h14V3h2v18H3V3zm4 0h2v2H7V3zm4 0h2v2h-2V3zm4 0h2v2h-2V3z",
    )

    /** A slot: a straight band with round ends, as the Slot tool draws, outlined as Material's crop shapes are. */
    val Slot: ImageVector = glyph(
        Language.spoken.slot(),
        "M7 7h10a5 5 0 0 1 0 10H7a5 5 0 0 1 0-10zm0 2a3 3 0 0 0 0 6h10a3 3 0 0 0 0-6H7z",
    )

    /** A loft: a small profile over a large one, and the sides that run between them. */
    val Loft: ImageVector = glyph(
        Language.spoken.loft(),
        "M8 3h8v2.2L20.6 17H22v4H2v-4h1.4L8 5.2V3zm2 2.6L5.5 17h13L14 5.6V5h-4v0.6zM4 19h16v0.01H4V19z",
    )

    private fun glyph(name: String, path: String): ImageVector =
        ImageVector.Builder(name, SIZE.dp, SIZE.dp, SIZE, SIZE).addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

    private fun sketchGlyph(name: String, lines: List<String>, fills: List<String> = emptyList()): ImageVector {
        val ink = SolidColor(Color.Black)
        val drawing = ImageVector.Builder(name, SIZE.dp, SIZE.dp, SIZE, SIZE)
        lines.forEach {
            drawing.addPath(
                addPathNodes(it),
                stroke = ink,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        fills.forEach { drawing.addPath(addPathNodes(it), fill = ink) }
        return drawing.build()
    }

    val Line = sketchGlyph(
        "Line",
        lines = listOf("M5.5 18.5L18.5 5.5"),
        fills = listOf("M2.8 19a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0 -4.4 0z", "M16.8 5a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0 -4.4 0z"),
    )

    val Rectangle = sketchGlyph(
        "Rectangle",
        lines = listOf("M3.5 6h17v12h-17z"),
    )

    val Arc = sketchGlyph(
        "Arc",
        lines = listOf("M5 19A14 14 0 0 1 19 5"),
        fills = listOf("M2.8 19a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0 -4.4 0z", "M16.8 5a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0 -4.4 0z"),
    )

    val Trim = sketchGlyph(
        "Trim",
        lines = listOf("M15 3v18", "M3 12h12"),
        fills = listOf("M17.6 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0z", "M20.6 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0z"),
    )

    val Split = sketchGlyph(
        "Split",
        lines = listOf("M3 12h5.5", "M15.5 12h5.5", "M12 5v14"),
    )

    val Offset = sketchGlyph(
        "Offset",
        lines = listOf("M4.5 20V4.5H20", "M11 20v-9h9"),
    )

    val LevelOrUpright = sketchGlyph(
        "LevelOrUpright",
        lines = listOf("M3 12h9.5", "M18.5 4.5v15"),
    )

    val Level = sketchGlyph(
        "Level",
        lines = listOf("M4 12h16"),
    )

    val Upright = sketchGlyph(
        "Upright",
        lines = listOf("M12 4v16"),
    )

    val Parallel = sketchGlyph(
        "Parallel",
        lines = listOf("M4 18L13 4", "M11 20L20 6"),
    )

    val Perpendicular = sketchGlyph(
        "Perpendicular",
        lines = listOf("M3.5 19.5h17", "M12 19.5V4", "M12 14.5h5v5"),
    )

    val InLine = sketchGlyph(
        "InLine",
        lines = listOf("M3 12h5", "M16 12h5"),
        fills = listOf("M10.8 12a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0 -2.4 0z"),
    )

    val Coincident = sketchGlyph(
        "Coincident",
        lines = listOf("M4 4.5L10.6 14.4", "M20 4.5L13.4 14.4"),
        fills = listOf("M8.8 16.8a3.2 3.2 0 1 0 6.4 0a3.2 3.2 0 1 0 -6.4 0z"),
    )

    val OnLine = sketchGlyph(
        "OnLine",
        lines = listOf("M3 17.5L21 6.5"),
        fills = listOf("M5.8 13.8a3.2 3.2 0 1 0 6.4 0a3.2 3.2 0 1 0 -6.4 0z"),
    )

    val Halfway = sketchGlyph(
        "Halfway",
        lines = listOf("M3.5 12h17", "M3.5 7.5v9", "M20.5 7.5v9"),
        fills = listOf("M8.8 12a3.2 3.2 0 1 0 6.4 0a3.2 3.2 0 1 0 -6.4 0z"),
    )

    val Tangent = sketchGlyph(
        "Tangent",
        lines = listOf("M7.8 14.6a6 6 0 1 0 12 0a6 6 0 1 0 -12 0z", "M3.4 16.5L15.9 4"),
    )

    val Concentric = sketchGlyph(
        "Concentric",
        lines = listOf(
            "M3.2 12a8.8 8.8 0 1 0 17.6 0a8.8 8.8 0 1 0 -17.6 0z",
            "M8.2 12a3.8 3.8 0 1 0 7.6 0a3.8 3.8 0 1 0 -7.6 0z",
        ),
    )

    val Symmetric = sketchGlyph(
        "Symmetric",
        lines = listOf("M12 3v2.6", "M12 8.8v2.6", "M12 14.6v2.6", "M12 20.4v.6"),
        fills = listOf(
            "M2.2 12a2.8 2.8 0 1 0 5.6 0a2.8 2.8 0 1 0 -5.6 0z",
            "M16.2 12a2.8 2.8 0 1 0 5.6 0a2.8 2.8 0 1 0 -5.6 0z",
        ),
    )

    val Construction = sketchGlyph(
        "Construction",
        lines = listOf("M7.8 16.2L9.6 14.4", "M11.1 12.9L12.9 11.1", "M14.4 9.6L16.2 7.8"),
        fills = listOf("M2.8 19a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0 -4.4 0z", "M16.8 5a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0 -4.4 0z"),
    )

    val Extrude = sketchGlyph(
        "Extrude",
        lines = listOf("M12 13.5V3.2", "M8 7l4-4 4 4", "M8.2 12.6L3.5 15.5l8.5 5 8.5-5-4.7-2.9"),
    )

    val Revolve = sketchGlyph(
        "Revolve",
        lines = listOf(
            "M12 2.5v19",
            "M8.6 16.1C5.3 15.5 3 13.9 3 12c0-2.5 4-4.5 9-4.5s9 2 9 4.5c0 2.1-2.8 3.8-6.5 4.35",
            "M17.3 13.4l-3 3 3 3",
        ),
    )

    val Sweep = sketchGlyph(
        "Sweep",
        lines = listOf("M8 16c5.5 0 2.5-9 9.5-9h3", "M5 12.5a3 3.5 0 1 0 .01 0z"),
    )

    val Circle3 = sketchGlyph(
        "Circle3",
        lines = listOf("M4 12a8 8 0 1 0 16 0a8 8 0 1 0 -16 0z"),
        fills = listOf(
            "M9.8 4a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0 -4.4 0z",
            "M2.9 16a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0 -4.4 0z",
            "M16.7 16a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0 -4.4 0z",
        ),
    )

    val Select = sketchGlyph(
        "Select",
        lines = listOf("M5.5 3.2L18.8 13.2L12.6 14L9 19.6z"),
    )

    // Material's grid, units and size alike.
    private const val SIZE = 24f
}
