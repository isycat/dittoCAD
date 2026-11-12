package dittocad.viewport

/**
 * How a view is drawn, besides its faces' own colours:
 * - [marks]: a mark per face id, index 0 unused;
 * - [edges]: the colour edges are drawn in;
 * - [lineWidth]: the edges' width in pixels, where the drawing takes one;
 * - [sheets]: each sheet's colour, as ARGB, its alpha the most of it that shows, in the order the sheets were given.
 */
class Look(val marks: List<Mark?>, val edges: Rgb, val lineWidth: Double, val sheets: List<Int> = emptyList())
