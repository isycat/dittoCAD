package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.SurfaceMeetings
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.geometry.perThread
import dittocad.kernel.remembered
import kotlin.concurrent.Volatile

/** Counted work done by [DeMorganShell] offset-surface fitting and fold checks. */
internal object ShellWork {
    @Volatile
    var fittedOffsets = 0L
        internal set

    @Volatile
    var foldsChecked = 0L
        internal set
}

private data class OffsetSplineKey(val base: BSplineSurface, val dist: Double, val fit: Tolerance)

internal class ShellCache {
    private val fittedOffsets = LinkedHashMap<OffsetSplineKey, BSplineSurface?>()
    private val exactOffsets = LinkedHashMap<Pair<BSplineSurface, Double>, OffsetSurface>()
    private val folds = LinkedHashMap<Pair<BSplineSurface, Double>, Boolean>()

    fun fitOffset(base: BSplineSurface, dist: Double, fit: Tolerance): BSplineSurface? =
        fittedOffsets.remembered(OffsetSplineKey(base, dist, fit)) {
            ShellWork.fittedOffsets++
            OffsetSplineFitter(fit).fit(base, dist)
        }

    fun exactOffset(base: BSplineSurface, dist: Double): OffsetSurface = exactOffsets.getOrPut(base to dist) { OffsetSurface(base, dist) }

    fun foldsOffset(base: BSplineSurface, dist: Double): Boolean = folds.getOrPut(base to dist) {
        ShellWork.foldsChecked++
        base.foldsOffset(dist)
    }
}

private class ShellCacheHolder {
    var active: ShellCache? = null
}

private val shellScope = perThread { ShellCacheHolder() }

/**
 * Runs [block] with per-shell caches for surface intersections ([SurfaceMeetings.cached]), fitted B-spline offsets,
 * [OffsetSurface] instances (preserving their [BSplineSurface.shapeRead] and bends), and fold checks, all discarded
 * when the outermost shell call returns.
 */
internal fun <T> withShellScope(block: () -> T): T = SurfaceMeetings.cached {
    val holder = shellScope.get()
    if (holder.active != null) {
        block()
    } else {
        holder.active = ShellCache()
        try {
            block()
        } finally {
            holder.active = null
        }
    }
}

internal fun fitOffsetSpline(base: BSplineSurface, dist: Double, fit: Tolerance): BSplineSurface? =
    shellScope.get().active?.fitOffset(base, dist, fit) ?: run {
        ShellWork.fittedOffsets++
        OffsetSplineFitter(fit).fit(base, dist)
    }

internal fun cachedOffsetSurface(base: BSplineSurface, dist: Double): OffsetSurface =
    shellScope.get().active?.exactOffset(base, dist) ?: OffsetSurface(base, dist)

internal fun cachedFoldsOffset(base: BSplineSurface, dist: Double): Boolean = shellScope.get().active?.foldsOffset(base, dist) ?: run {
    ShellWork.foldsChecked++
    base.foldsOffset(dist)
}
