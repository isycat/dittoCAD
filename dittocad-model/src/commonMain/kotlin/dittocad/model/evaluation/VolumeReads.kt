package dittocad.model.evaluation

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body

/*
 * The safe reads of a volume ([Volume]): a point, direction, whole surface or curve, or plane read off its solid where
 * it stands, answered in the part's frame (or back), right under a motion that reflects. Nothing carries a frame or an
 * angle by hand.
 */

/** [point], of [Volume.solid] where it stands, in the part's frame. */
@OptIn(RawPlacing::class)
fun Volume.point(point: Vec3): Vec3 = own?.point(point) ?: point

/** [direction] (a normal too), in [Volume.solid] where it stands, in the part's frame. */
@OptIn(RawPlacing::class)
fun Volume.direction(direction: Vec3): Vec3 = own?.direction(direction) ?: direction

/** [surface], of [Volume.solid] where it stands, whole in the part's frame: its normal side kept under a mirror. */
@OptIn(RawPlacing::class)
fun Volume.surface(surface: Surface): Surface = own?.let(surface::transformed) ?: surface

/** [curve], of [Volume.solid] where it stands, whole in the part's frame: its parameters kept under a mirror. */
@OptIn(RawPlacing::class)
fun Volume.curve(curve: Curve): Curve = own?.let(curve::transformed) ?: curve

/**
 * A plane's [frame] read off [Volume.solid] where it stands, in the part's frame: its normal ([Frame.z]) carried as the
 * plane's is, so a sketch on a mirrored flat face keeps its side; under a mirror its y turns round instead.
 */
@OptIn(RawPlacing::class)
fun Volume.plane(frame: Frame): Frame = own?.let { frame.transformedKeepingZ(it) } ?: frame

/**
 * A plane's [frame] read in the part, where this volume's solid stands: its normal carried back as a direction is,
 * so under a mirror its y turns round instead and the plane faces as it did in the part.
 */
@OptIn(RawPlacing::class)
fun Volume.standingPlane(frame: Frame): Frame = own?.let { frame.transformedKeepingZ(it.inverse()) } ?: frame

/** [tool], made in the part, where the volume's solid stands: carried whole, so a mirror image meets it mirrored. */
@OptIn(RawPlacing::class)
internal fun Volume.standingTool(tool: Body): Body = tool.carriedTo(own)
