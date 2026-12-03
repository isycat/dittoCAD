package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A face is seen over its surface's parameters from samples along each of its edges, and told how far its edges lie
 * past its spline's border from samples along them too: on a spline each sample is searched for from the one before it,
 * and the wall's whole spread is searched for an edge's first sample, not for every one. Each sample searching the whole
 * spread was a fifth of a cup face's move.
 */
class EdgeSampleSearchTest {
    @Test
    fun anEdgesSamplesOnASplineAreSearchedFromTheOneBefore() {
        val prism = longWallPrism(LONG)
        val wall = prism.faces.map { it.surface }.filterIsInstance<BSplineSurface>().single()
        val block = Solids.box(Vec3(2.0, 10.0, 6.0), "block", Frame(Vec3(1.0, 15.0, 2.0), Vec3.X, Vec3.Y)).orThrow()
        val before = wall.searches
        Booleans.intersect(prism, block).orThrow()
        val searched = wall.searches - before
        // 307 when every sample searched the whole spread; 239 when the samples telling how far an edge lies past the
        // spline's border still did.
        assertTrue(searched <= MOST_SEARCHES, "$searched searches of the wall's whole spread")
    }

    private companion object {
        const val LONG = 16
        const val MOST_SEARCHES = 180L
    }
}
