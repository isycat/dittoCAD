package dittocad.kernel

import dittocad.kernel.boolean.withSeamsMerged
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A side a file writes in bands, each band a B-spline face of its own and each band's last row of points the next one's
 * first, as the DC motor's twisted shaft is written in 4 mm bands: read as one face on the one surface the bands make,
 * though the bands run on from one end to the other and do not close round, and though the file's edges lie a
 * millionth off them.
 */
class BandedSplineWallTest {
    @Test
    fun bandsOfOneSideAreReadAsOneFace() {
        val banded = banded()
        assertEquals(BANDS, banded.faces.count { it.surface is BSplineSurface }, "as written")
        val read = banded.withSeamsMerged(Tolerance.DEFAULT)
        val sides = read.faces.filter { it.surface is BSplineSurface }
        assertEquals(1, sides.size, "one side: ${sides.map { it.name }}")
        assertEquals(banded.faces.size - BANDS + 1, read.faces.size)
        assertNear(BLOCK * BLOCK * BLOCK, MassProperties.of(read).volume, 1e-3, "volume:")
    }

    /** A block whose +x side is [BANDS] faces side by side along y, each written as a flat B-spline band [OFF] out. */
    private fun banded(): Body {
        val side = (1..BANDS).map { Segment.LineTo(Vec2(BLOCK, BLOCK * it / BANDS)) }
        val back = listOf(Segment.LineTo(Vec2(0.0, BLOCK)), Segment.LineTo(Vec2(0.0, 0.0)))
        val path = listOf(Segment.LineTo(Vec2(BLOCK, 0.0))) + side + back
        val block = Solids.extrude(Profile(ProfileLoop.Path(Vec2(0.0, 0.0), path)), Frame.WORLD, BLOCK, "banded").orThrow()
        return Body(
            block.faces.map { face ->
                val middle = face.edges.first().midpoint
                if (abs(face.normalAt(face.bounds.center).x - 1.0) > 1e-9) return@map face
                val (low, high) = face.bounds.min.y to face.bounds.max.y
                val band = BSplineSurface(
                    1,
                    1,
                    listOf(low, low, high, high),
                    listOf(-1.0, -1.0, BLOCK + 1.0, BLOCK + 1.0),
                    listOf(low, high).map { y -> listOf(Vec3(BLOCK + OFF, y, -1.0), Vec3(BLOCK + OFF, y, BLOCK + 1.0)) },
                )
                Face(band, (band.normal(band.parameters(middle)) dot face.normalAt(middle)) > 0.0, face.loops, face.name)
            },
        )
    }

    private companion object {
        const val BLOCK = 12.0
        const val BANDS = 3
        const val OFF = 1e-6
    }
}
