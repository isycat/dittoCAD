package dittocad.kernel.topology

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3

/**
 * The parameters of [p], a point of a face's edge, searched for from [before], those of a point beside it along the
 * edge, where the surface is a B-spline: taken where it comes within the loosest fit a solid is read at, or the accuracy
 * its file states, if looser ([BSplineSurface.edgeFit]). A moved face's
 * edges, met anew, lie off its offset by up to a few micrometres (1.2 to 4.8 on the cut bench's bottle): a sheet of the
 * offset that near is the same place. Elsewhere the surface's own parameters of it.
 */
internal fun Surface.parametersFrom(p: Vec3, before: Vec2): Vec2 = when (this) {
    is BSplineSurface -> parametersNear(p, before, edgeFit)
    is OffsetSurface -> parametersNear(p, before, OFFSET_RIM_FIT)
    else -> parameters(p)
}

/**
 * How far off its offset a point of a face's rim is searched for from the point before it alone: as [ParameterRim.of]
 * finds a face's rim, and a mesh's chart its boundary.
 */
private const val OFFSET_RIM_FIT = 10 * LOOSEST_FIT
