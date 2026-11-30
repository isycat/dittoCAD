package dittocad.kernel.geometry

import dittocad.kernel.math.BoxTree
import kotlin.concurrent.Volatile

/**
 * What is read once of a B-spline surface's shape: how sharply it bends over a spread of its points and along its
 * sides, the boxes of its pieces, the surface at its spread of points with what is laid out round them, and its Bézier patches. Each depends on the surface as a value alone and holds nothing a search finds on it, so a surface and every
 * copy of it a thread traces on ([unshared]) share one: whichever reads it first, the others take it as read. A pair
 * of solids in a clash search shares its traces among threads, each on copies of the faces' surfaces made for that
 * pair, and each copy read its bends again, thousands of points each: on MiniSB a third more work for the whole search.
 */
internal class ShapeRead {
    @Volatile
    var bends: SurfaceBends? = null

    @Volatile
    var sideBends: SideBends? = null

    @Volatile
    var pieceTree: BoxTree? = null

    @Volatile
    var spread: SpreadShape? = null

    @Volatile
    var bezier: BezierPatches? = null
}

/**
 * This surface, reading what it reads once of its shape as [other] does, where both are B-splines: [other] is the same
 * surface, a copy of it or moved alike. Nothing else of either is shared.
 */
internal fun Surface.sharingShapeWith(other: Surface) {
    if (this is BSplineSurface && other is BSplineSurface) shapeRead = other.shapeRead
}
