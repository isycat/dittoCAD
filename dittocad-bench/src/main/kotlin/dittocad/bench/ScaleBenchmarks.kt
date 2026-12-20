package dittocad.bench

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.model.document.Axis
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluator

/** The app's sample part: a 70 x 40 x 20 plate with the hole of radius 8 mm at (70, 20) through its edge. */
private val samplePlate = Booleans.subtract(
    Solids.box(Vec3(70.0, 40.0, 20.0), "F1").orThrow(),
    Solids.cylinder(8.0, 40.0, "F3", Frame(Vec3(70.0, 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow(),
).orThrow()

/** The reference joined cylinder: radius 10 mm on the plate's corner, taller than the plate. */
private val tallCylinder = Solids.cylinder(10.0, 30.0, "F4").orThrow()

private val joinedPlate = Booleans.union(samplePlate, tallCylinder).orThrow()

/** The app's sample document with that cylinder joined, [height] tall. */
private fun joinedSample(height: String): Part = Part()
    .withParameter("thickness", "20 mm")
    .withParameter("height", height)
    .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")).first
    .adding(
        "block",
        ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm", origin = listOf("70 mm", "0 mm", "0 mm")),
    ).first
    .adding(
        "through hole",
        ExtrudeFeature(
            ProfileDefinition.Circle("8 mm"),
            "-40 mm",
            origin = listOf("70 mm", "20 mm", "30 mm"),
            operation = Operation.Cut(),
        ),
    ).first
    .adding("cylinder", ExtrudeFeature(ProfileDefinition.Circle("10 mm"), "height", operation = Operation.Add())).first

/** A square plate [holes] by [holes] square holes, each 4 faces, so 4·holes² + 6 faces in all. */
private fun perforated(holes: Int, at: Vec3, name: String): Body {
    val pitch = 10.0
    val square = { corner: Vec2 ->
        val points = listOf(corner, corner + Vec2(HOLE, 0.0), corner + Vec2(HOLE, HOLE), corner + Vec2(0.0, HOLE))
        ProfileLoop.Path(points.first(), points.drop(1).map(Segment::LineTo) + Segment.LineTo(points.first()))
    }
    val grid = (0 until holes).flatMap { i -> (0 until holes).map { j -> square(Vec2(pitch * i + EDGE, pitch * j + EDGE)) } }
    val outer = Profile.rectangle(pitch * holes + 2 * EDGE - (pitch - HOLE), pitch * holes + 2 * EDGE - (pitch - HOLE)).outer
    return Solids.extrude(Profile(outer, grid), Frame(at, Vec3.X, Vec3.Y), THICKNESS, name).orThrow()
}

/** A plate with [holes] circles in a sketch, each a face once swept, and a hole cut through it near one corner. */
private fun drilledSketch(holes: Int, thickness: String): Part {
    val side = (holes + 1) * 6.0
    val corners = listOf(0.0 to 0.0, side to 0.0, side to side, 0.0 to side)
    val (withCorners, ids) = corners.fold(SketchDefinition() to emptyList<dittocad.model.document.SketchPointId>()) {
            (sketch, ids),
            (x, y),
        ->
        sketch.addingPoint(x, y).let { (next, id) -> next to ids + id }
    }
    val outline = (0 until 4).fold(withCorners) { sketch, side ->
        sketch.addingCurve { SketchCurve.Line(it, ids[side], ids[(side + 1) % 4]) }.first
    }
    val perRow = kotlin.math.ceil(kotlin.math.sqrt(holes.toDouble())).toInt()
    val pitch = side / (perRow + 1)
    val drilled = (0 until holes).fold(outline) { sketch, index ->
        val (withCentre, centre) = sketch.addingPoint(pitch * (index % perRow + 1), pitch * (index / perRow + 1))
        withCentre.addingCurve { SketchCurve.Circle(it, centre, pitch / 4) }.first
    }
    return Part()
        .withParameter("thickness", thickness)
        .adding("outline", SketchFeature(drilled)).first
        .adding("plate", ExtrudeFeature(ProfileDefinition.Sketched(FeatureId("F1")), "thickness")).first
        .adding(
            "bore",
            ExtrudeFeature(
                ProfileDefinition.Circle("${pitch / 6} mm"),
                "-100 mm",
                origin = listOf("${pitch / 2} mm", "${pitch / 2} mm", "50 mm"),
                operation = Operation.Cut(),
            ),
        ).first
}

/** A 10 mm plate cut by [copies] copies of a hole of radius 3 mm, 8 mm apart along it. */
private fun patternedPlate(copies: Int): Part {
    val outline = ProfileDefinition.Rectangle("${copies * 8 + 2} mm", "20 mm")
    val (plate, _) = Part().adding("plate", ExtrudeFeature(outline, "10 mm"))
    val hole = ExtrudeFeature(
        ProfileDefinition.Circle("3 mm"),
        "10 mm",
        origin = listOf("5 mm", "10 mm", "0 mm"),
        operation = Operation.Cut(),
    )
    val (holed, cut) = plate.adding("hole", hole)
    return holed.adding("holes", PatternFeature(cut, Placement.Along(Axis.X, "8 mm"), "$copies", Operation.Cut())).first
}

/** The reference Boolean join, and the plan's §9 sizes: a Boolean of two bodies of about 1,000 faces, an edit on 500. */
internal fun scaleTimings(): List<Timing> {
    val warm = Evaluator().also { it.evaluate(joinedSample("30 mm")) }
    val heights = generateSequence(1) { it + 1 }.map { "${30.0 + it * STEP} mm" }.iterator()
    val first = perforated(PERFORATIONS, Vec3.ZERO, "first")
    val second = perforated(PERFORATIONS, Vec3(HOLE / 2 + 2.5, HOLE / 2 + 2.5, THICKNESS / 2), "second")
    val drilledWarm = Evaluator().also { it.evaluate(drilledSketch(SKETCH_HOLES, "10 mm")) }
    val thicknesses = generateSequence(1) { it + 1 }.map { "${10.0 + it * STEP} mm" }.iterator()
    return listOf(
        time("join a cylinder on the drilled plate's corner, taller than it (Boolean)") {
            Booleans.union(samplePlate, tallCylinder).orThrow()
        },
        time("mesh that join, 0.02 mm chord") { Tessellator(CHORD).mesh(joinedPlate).orThrow() },
        time("evaluate the sample part with that cylinder joined, cold") { Evaluator().evaluate(joinedSample("30 mm")) },
        time("re-evaluate after changing the joined cylinder's height") { warm.evaluate(joinedSample(heights.next())) },
        time("union of two plates of ${first.faces.size} and ${second.faces.size} faces (Boolean)", warmups = 2, runs = 5) {
            Booleans.union(first, second).orThrow()
        },
        time("re-evaluate a sketched plate of ${SKETCH_HOLES + 6} faces and a bore after changing its thickness", warmups = 2, runs = 5) {
            drilledWarm.evaluate(drilledSketch(SKETCH_HOLES, thicknesses.next()))
        },
        time("evaluate a plate cut by a pattern of $PATTERN_COPIES holes, cold", warmups = 1, runs = 3) {
            Evaluator().evaluate(patternedPlate(PATTERN_COPIES))
        },
    )
}

private const val STEP = 1e-3
private const val CHORD = 0.02
private const val HOLE = 5.0
private const val EDGE = 3.0
private const val THICKNESS = 10.0
private const val PERFORATIONS = 16
private const val SKETCH_HOLES = 494
private const val PATTERN_COPIES = 1000
