package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over

// A spherical corner bounded by great circles sweeps a sector whose sides are planes through the centre.
internal fun Body.raisedSector(name: FaceName, distance: Double, asked: Tolerance): Body? {
    val corner = faceCalled(name)?.takeIf { it.forward } ?: return null
    val ball = corner.surface as? Sphere ?: return null
    val fit = asked.over(this)
    if (distance + fit.linear < ball.radius || !distance.isFinite()) return null
    val rim = corner.loops.singleOrNull()?.coedges ?: return null
    val radial = rim.all {
        val arc = it.edge.curve as? Circle
        arc != null && arc.frame.origin.distanceTo(ball.frame.origin) <= fit.linear
    }
    return if (radial) outcomeOf { NormalSteps(this, corner, asked).moved(distance) }.orNull() else null
}
