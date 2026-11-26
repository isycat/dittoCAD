package dittocad.viewport

/**
 * How a view is drawn, besides its faces' own colours:
 * - [marks]: a mark per face id, index 0 unused;
 * - [edges]: the colour edges are drawn in;
 * - [lineWidth]: the edges' width in pixels, where the drawing takes one;
 * - [sheets]: each sheet's colour, as ARGB, its alpha the most of it that shows, in the order the sheets were given;
 * - [tangentEdges]: how the edges between faces that meet smoothly are drawn;
 * - [blackLevel]: the grey a black material scatters light as, so its faces still read by their turn to the lights;
 *   less for darker blacks, none for black as it is;
 * - [fadedOpacity]: how much of what is behind the faded layer ([MarkLayer.FADED]) it hides, from 0 to 1.
 */
class Look(
    val marks: List<Mark?>,
    val edges: Rgb,
    val lineWidth: Double,
    val sheets: List<Int> = emptyList(),
    val tangentEdges: TangentEdges = TangentEdges.VISIBLE,
    val blackLevel: Float = BLACK_LEVEL,
    val fadedOpacity: Double = FADED_OPACITY,
)

/**
 * How much of what is behind it the faded layer hides: the parts out of an edit's context are plainly there, and what is
 * in context shows through them.
 */
const val FADED_OPACITY = 0.4

/** The grey black materials scatter light as, unless the user sets another ([Look.blackLevel]). */
const val BLACK_LEVEL = 0.13f

/** The most [Look.blackLevel] may be: past it, black reads as a mid grey. */
const val BLACK_LEVEL_MOST = 0.5f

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
