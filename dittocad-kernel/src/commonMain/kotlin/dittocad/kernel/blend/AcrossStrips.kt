package dittocad.kernel.blend

import dittocad.kernel.construct.InterruptedRim
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge

/** The fillet of [picked] over strips of [body] that stop a rolled ball, by the first of the ways made for one that fits; null where none does. */
internal fun acrossStrips(body: Body, picked: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Body? {
    val continued = InterruptedRim.trim(body, picked, Section.Round(radius), name, tolerance)
        ?: body.roundedRib(picked, radius, name, tolerance)
        ?: picked.singleOrNull()?.takeIf { !it.isClosed && (it.curve is Circle || it.curve is IntersectionCurve) }?.let {
            body.stoppedSquare(it, radius, name, tolerance) ?: BallRace(body, it, radius, tolerance).made(name)
        }
    if (continued != null) return continued
    val edge = picked.singleOrNull()?.takeIf { it.curve is Line && !it.isClosed } ?: return null
    return CylindricalStrip(body, edge, radius, tolerance).made(name)
        ?: ConeRoot(body, edge, radius, tolerance).made(name)
        ?: RootFillet(body, edge, radius, tolerance).made(name)
        ?: TorusRim(body, edge, radius, tolerance).made(name)
        ?: TorusValley(body, edge, radius, tolerance).made(name)
}
