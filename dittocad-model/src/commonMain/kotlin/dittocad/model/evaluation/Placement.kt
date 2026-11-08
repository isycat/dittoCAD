package dittocad.model.evaluation

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.SketchPlane

/** The frame a profile on [plane] is drawn in at [origin]: the plane's two axes, and its normal, the way a sweep runs. */
fun frameOn(plane: SketchPlane, origin: Vec3): Frame = when (plane) {
    SketchPlane.XY -> Frame(origin, Vec3.X, Vec3.Y)
    SketchPlane.XZ -> Frame(origin, Vec3.X, Vec3.Z)
    SketchPlane.YZ -> Frame(origin, Vec3.Y, Vec3.Z)
}
