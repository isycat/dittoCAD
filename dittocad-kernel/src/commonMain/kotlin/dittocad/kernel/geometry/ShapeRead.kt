package dittocad.kernel.geometry

import dittocad.kernel.math.BoxTree
import kotlin.concurrent.Volatile

/**
 * What is read once of a B-spline surface's shape: how sharply it bends over a spread of its points and along its
 * sides, the boxes of its pieces, the surface at its spread of points with what is laid out round them, and its Bézier patches. Each depends on the surface as a value alone and holds nothing a search finds on it, so a surface and every
 * copy of it a thread traces on ([unshared]) share one: whichever reads it first, the others take it as read. A pair
 * of solids in a collision search shares its traces among threads, each on copies of the faces' surfaces made for that
 * pair, and each copy read its bends again, thousands of points each: on MiniSB a third more work for the whole search.
 */
internal class ShapeRead : Forgettable {
    @Volatile
    var bends: SurfaceBends? = null
        set(value) {
            field = value
            if (value != null) listed()
        }

    @Volatile
    var sideBends: SideBends? = null
        set(value) {
            field = value
            if (value != null) listed()
        }

    @Volatile
    var positiveWeights: Boolean? = null

    @Volatile
    var pieceTree: BoxTree? = null
        set(value) {
            field = value
            if (value != null) listed()
        }

    @Volatile
    var spread: SpreadShape? = null
        set(value) {
            field = value
            if (value != null) listed()
        }

    @Volatile
    var bezier: BezierPatches? = null
        set(value) {
            field = value
            if (value != null) listed()
        }

    /** Its knot spans' Bézier patches ([spanPatches]), made once and read by each search of its pieces. */
    @Volatile
    var spans: List<SpanPatch>? = null
        set(value) {
            field = value
            if (value != null) listed()
        }

    // Consecutive offsets reuse the last stretch without keeping its curve alive.
    @Volatile
    var along: StretchLevels? = null
        set(value) {
            field = value
            if (value != null) listed()
        }

    /**
     * How far apart a spread of its points lie, and how far their normals turn, along u and along v: what its meshes'
     * strides are read from. Held for good, the RC buggy's front suspension kept 4.5 MB of them at rest (2026-12-02).
     */
    @Volatile
    var turns: Pair<Gaps, Gaps>? = null
        set(value) {
            field = value
            if (value != null) listed()
        }

    /** Border rims for polynomial slope strips ([slopeStrips]), cached per span and side and cleared at rest. */
    @Volatile
    var slopeRims: Map<Pair<ParameterSpan, BorderSide>, SlopeRim>? = null
        set(value) {
            field = value
            if (value != null) listed()
        }

    /** How this surface is swept straight along one way ([asSwept]), cached as an immutable kind for the tolerance last asked. */
    @Volatile
    var swept: Pair<Double, SweepKind>? = null
        set(value) {
            field = value
            if (value != null) listed()
        }

    /** How many faces of bodies in use hold the surface it is read of as given ([AtRest.comeToRest]): counted at rest alone. */
    @Volatile
    var uses = 0

    // The surface's move, where it was moved as first read and its body is in use: held weakly, as a copy that shares
    // this read is held by it, never this by it.
    @Volatile
    private var moving: Weak<Forgettable>? = null

    /** Takes [moved], the move that made its surface, as what keeps it while [moved] is in use, where none such keeps it. */
    fun heldBy(moved: Forgettable) {
        if (moving?.get()?.inUse != true) moving = Weak(moved)
    }

    override val inUse: Boolean get() = uses > 0 || moving?.get()?.inUse == true

    // Whether it is on the list of those read since they were last let go ([AtRest]).
    @Volatile
    private var onList = false

    private fun listed() {
        if (onList) return
        onList = true
        AtRest.list(this)
    }

    /** Lets go of all it read: each is read again, the same, when next asked for, and listed again. */
    override fun forget() {
        onList = false
        bends = null
        sideBends = null
        pieceTree = null
        positiveWeights = null
        spread = null
        bezier = null
        spans = null
        along = null
        turns = null
        slopeRims = null
        swept = null
    }
}

/**
 * This surface, reading what it reads once of its shape as [other] does, where both are B-splines: [other] is the same
 * surface, a copy of it or moved alike. Nothing else of either is shared.
 */
internal fun Surface.sharingShapeWith(other: Surface) {
    if (this is BSplineSurface && other is BSplineSurface) shapeRead = other.shapeRead
}
