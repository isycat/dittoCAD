package dittocad.kernel.boolean

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.keepsOff
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.facesHoldingMeeting
import dittocad.kernel.topology.meeting

/**
 * This, what [one] and [other] share, without its lumps where they only touch: lumps no thicker anywhere than the
 * resolution the two meet at ([meeting]), each point of a lump's faces from one within it of the lump's faces from the
 * other. A file places its parts no closer than its writer made each, so what that accuracy takes for touching touches:
 * a set screw seated in a ball's hole, the ball's face round the hole dipping into it by less than the file's accuracy,
 * shares a sliver with the ball there, and only touches it (docs/decisions.md, 2026-11-26).
 */
fun Body.lessTouching(one: Body, other: Body, tolerance: Tolerance = Tolerance.DEFAULT): Body {
    if (isEmpty) return this
    val within = tolerance.meeting(one, other).linear
    val lumps = shells.map { Body(it) }
    val kept = lumps.filterNot { it.touches(one, other, within) }
    return if (kept.size == lumps.size) this else Body(kept.flatMap { it.faces })
}

/**
 * Whether this lump of what [one] and [other] share is no thicker anywhere than [within], proven: its faces from one
 * solid are B-spline faces and its faces from the other lie on planes, cylinders or spheres, and each B-spline face,
 * all over its box, dips past one of those faces into the other solid by no more than [within] less how far its edges
 * stray from it ([keepsOff]). The lump lies between them. One thicker than [within] on average is thicker somewhere.
 * Any other lump is taken to be shared.
 */
private fun Body.touches(one: Body, other: Body, within: Double): Boolean {
    val mass = MassProperties.of(this)
    if (mass.area <= 0.0 || 2 * mass.volume / mass.area > within) return false
    val oneNear = one.facesHoldingMeeting(extent, within).filter { it.extent.overlaps(extent, within) }
    val otherNear = other.facesHoldingMeeting(extent, within).filter { it.extent.overlaps(extent, within) }
    val sides = faces.map { face -> oneNear.any { it.surface === face.surface } to otherNear.any { it.surface === face.surface } }
    if (sides.any { (onOne, onOther) -> onOne == onOther }) return false
    val (fromOne, fromOther) = faces.zip(sides).partition { (_, side) -> side.first }.let { (a, b) ->
        a.map { it.first } to
            b.map { it.first }
    }
    return fromOne.isNotEmpty() && fromOther.isNotEmpty() && (fromOne.dipsInto(fromOther, within) || fromOther.dipsInto(fromOne, within))
}

/** Whether these are B-spline faces each dipping no more than [within] past one of [walls] ([touches]). */
private fun List<Face>.dipsInto(walls: List<Face>, within: Double): Boolean = all { face ->
    val spline = face.surface as? BSplineSurface
    val tolerance = Tolerance.DEFAULT.copy(linear = within - (face.strays.values.maxOrNull() ?: 0.0))
    spline != null && tolerance.linear > 0.0 && walls.any { wall -> spline.keepsOff(wall.surface, tolerance, wall.forward, face.extent) }
}
