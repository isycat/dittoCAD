package dittocad.model.document

import dittocad.code.Checked
import dittocad.code.Expression
import dittocad.code.Plane
import dittocad.code.Point
import dittocad.code.Profile
import dittocad.code.Solid
import dittocad.code.Span
import dittocad.code.checked
import dittocad.code.parseMaths
import dittocad.code.sourceError

/** The plane of the boundary's instructions an extrusion is drawn on. */
val SketchPlane.plane: Plane
    get() = when (this) {
        SketchPlane.XY -> Plane.XY
        SketchPlane.XZ -> Plane.XZ
        SketchPlane.YZ -> Plane.YZ
    }

/**
 * The instruction this extrusion stands for, its faces named after [name]: the same instruction a script declares for
 * the same solid. Rejected, naming the field, when one of its sizes is not maths; null for the regions of a sketch or
 * of a face, which no instruction describes yet.
 */
fun ExtrudeFeature.instruction(name: String): Checked<Solid.Extrusion>? {
    val shape = profile.takeUnless { it is ProfileDefinition.Sketched || it is ProfileDefinition.Face || it is ProfileDefinition.Frozen }
        ?: return null
    return checked {
        fun maths(text: String, what: String): Expression = when (val parsed = parseMaths(text)) {
            is Checked.Accepted -> parsed.value
            is Checked.Rejected -> parsed.diagnostics.first().let { sourceError("$what '$text': ${it.message}", it.span) }
        }
        val drawn = when (shape) {
            is ProfileDefinition.Rectangle -> Profile.Rectangle(maths(shape.width, "width"), maths(shape.height, "height"))
            is ProfileDefinition.Circle -> Profile.Circle(maths(shape.radius, "radius"))
            is ProfileDefinition.Polygon -> Profile.Polygon(
                maths(shape.radius, "radius"),
                maths(shape.sides, "sides"),
                maths(shape.angle, "angle"),
                shape.walls.map { maths(it, "wall") },
            )
            is ProfileDefinition.Sketched, is ProfileDefinition.Face, is ProfileDefinition.Frozen ->
                error("a sketch's regions and a face's have no instruction")
        }
        val (x, y, z) = origin.zip(AXIS_NAMES, ::maths)
        Solid.Extrusion(name, drawn, maths(distance, "distance"), plane.plane, Point(x, y, z))
    }
}

/** The instruction this solid's shape stands for, its faces named after [name]: a script's `sphere(...)` moved to its origin. */
fun ImportedFeature.instruction(name: String): Checked<Solid.Sphere> = checked {
    val radius = (shape as? SolidShape.Sphere)?.radius ?: sourceError("a solid read from a file has no shape to build", Span(0, 0))
    fun maths(text: String, what: String): Expression = when (val parsed = parseMaths(text)) {
        is Checked.Accepted -> parsed.value
        is Checked.Rejected -> parsed.diagnostics.first().let { sourceError("$what '$text': ${it.message}", it.span) }
    }
    val (x, y, z) = origin.zip(AXIS_NAMES, ::maths)
    Solid.Sphere(name, maths(radius, "radius"), Point(x, y, z))
}

/** The maths texts an extrusion is written with: its distance, and its origin and profile's sizes unless it sweeps a sketch. */
val ExtrudeFeature.expressions: List<String>
    get() = listOf(distance) + when (val shape = profile) {
        is ProfileDefinition.Rectangle -> origin + listOf(shape.width, shape.height)
        is ProfileDefinition.Circle -> origin + listOf(shape.radius)
        is ProfileDefinition.Polygon -> origin + listOf(shape.radius, shape.sides, shape.angle) + shape.walls
        is ProfileDefinition.Sketched, is ProfileDefinition.Face, is ProfileDefinition.Frozen -> emptyList()
    }

private val AXIS_NAMES = listOf("x", "y", "z")
