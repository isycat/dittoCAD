package dittocad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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

    // Material's grid, units and size alike.
    private const val SIZE = 24f
}
