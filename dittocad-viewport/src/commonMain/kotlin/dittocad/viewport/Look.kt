package dittocad.viewport

/**
 * How a view is drawn, besides its faces' own colours:
 * - [marks]: a mark per face id, index 0 unused;
 * - [edges]: the colour edges are drawn in;
 * - [lineWidth]: the edges' width in pixels, where the drawing takes one;
 * - [sheets]: each sheet's colour, as ARGB, its alpha the most of it that shows, in the order the sheets were given;
 * - [tangentEdges]: how the edges between faces that meet smoothly are drawn.
 */
class Look(
    val marks: List<Mark?>,
    val edges: Rgb,
    val lineWidth: Double,
    val sheets: List<Int> = emptyList(),
    val tangentEdges: TangentEdges = TangentEdges.VISIBLE,
)

/**
 * How an edge is drawn where the two faces it bounds meet smoothly, as a fillet meets the faces it rounds between: as
 * any edge, fainter, or not at all. A narrow fillet's two such edges run a few pixels apart and read as one doubled
 * line (owner, 2026-11-13). [shows] is the share of an edge's line that shows.
 */
enum class TangentEdges(val title: String, val shows: Float) {
    VISIBLE("Visible", 1f),
    FAINT("Faint", FAINT_SHARE),
    HIDDEN("Hidden", 0f),
}

private const val FAINT_SHARE = 0.3f
