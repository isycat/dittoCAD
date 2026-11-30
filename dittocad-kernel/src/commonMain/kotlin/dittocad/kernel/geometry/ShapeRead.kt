package dittocad.kernel.geometry

import dittocad.kernel.math.BoxTree
import dittocad.kernel.topology.Body
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * What is read once of a B-spline surface's shape: how sharply it bends over a spread of its points and along its
 * sides, the boxes of its pieces, the surface at its spread of points with what is laid out round them, and its Bézier patches. Each depends on the surface as a value alone and holds nothing a search finds on it, so a surface and every
 * copy of it a thread traces on ([unshared]) share one: whichever reads it first, the others take it as read. A pair
 * of solids in a collision search shares its traces among threads, each on copies of the faces' surfaces made for that
 * pair, and each copy read its bends again, thousands of points each: on MiniSB a third more work for the whole search.
 */
internal class ShapeRead {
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

    // Whether it is on the list of those read since they were last let go ([ShapeReads]).
    @Volatile
    private var onList = false

    private fun listed() {
        if (onList) return
        onList = true
        ShapeReads.list(this)
    }

    /** Lets go of all it read: each is read again, the same, when next asked for, and listed again. */
    fun forget() {
        onList = false
        bends = null
        sideBends = null
        pieceTree = null
        spread = null
        bezier = null
    }
}

/**
 * The shapes read of B-spline surfaces since they were last let go, so that what a search read of parts no longer in
 * use is let go without looking at any surface that read nothing. What is read of a shape is the surface's alone and
 * read again, the same, whenever it is asked for: the surface itself, what the model holds, is never let go.
 */
@OptIn(ExperimentalAtomicApi::class)
object ShapeReads {
    private class Listed(val read: ShapeRead, val next: Listed?)

    private val head = AtomicReference<Listed?>(null)

    internal fun list(read: ShapeRead) {
        while (true) {
            val was = head.load()
            if (head.compareAndSet(was, Listed(read, was))) return
        }
    }

    /**
     * Lets go of what every surface read of its shape since this was last asked, but those of [kept]'s faces, which stay
     * listed; how many were let go. Faces whose surface is not worked out yet are passed by, never worked out here.
     */
    fun forgetAllBut(kept: Iterable<Body>): Int {
        val keep = HashSet<ShapeRead>()
        for (body in kept) for (face in body.faces) if (face.surfaceKnown) (face.surface as? BSplineSurface)?.let { keep += it.shapeRead }
        return forgetAllBut(keep)
    }

    /** Lets go of what every surface read of its shape since this was last asked, but [keep]; how many were let go. */
    internal fun forgetAllBut(keep: Set<ShapeRead>): Int {
        var at = head.exchange(null)
        var forgotten = 0
        while (at != null) {
            if (at.read in keep) {
                list(at.read)
            } else {
                at.read.forget()
                forgotten++
            }
            at = at.next
        }
        return forgotten
    }
}

/**
 * This surface, reading what it reads once of its shape as [other] does, where both are B-splines: [other] is the same
 * surface, a copy of it or moved alike. Nothing else of either is shared.
 */
internal fun Surface.sharingShapeWith(other: Surface) {
    if (this is BSplineSurface && other is BSplineSurface) shapeRead = other.shapeRead
}
