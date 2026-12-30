package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs

/** This tool less what of it lies past [wall], against its way [outward]; empty where all of it does. */
internal fun Body.lessPast(wall: Plane, outward: Vec3, name: String, tolerance: Tolerance): Body {
    if (isEmpty) return this
    val box = bounds
    val half = box.size / 2.0
    val middle = (box.center - wall.frame.origin) dot outward
    val extent = abs(outward.x) * half.x + abs(outward.y) * half.y + abs(outward.z) * half.z
    return when {
        middle - extent > tolerance.linear -> this
        middle + extent < -tolerance.linear -> Body(emptyList())
        else -> {
            val reach = box.size.length + (box.center - wall.frame.origin).length
            val frame = Frame.fromZ(wall.frame.origin, outward)
            val span = reach * 2
            val corner = wall.frame.origin - (frame.x + frame.y) * reach - frame.z * span
            val past = Solids.box(Vec3(span, span, span), name, Frame(corner, frame.x, frame.y), tolerance).orFail()
            Booleans.subtract(this, past, tolerance).orFail()
        }
    }
}
