package dittocad.model

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.linkTo
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression case 276 for parts drawn as sketches: an edit computes anew only what it reaches. A sketch on a face reads
 * the volume that face is on and no other, and a cut that runs through everything reads of the volumes only how far
 * they reach, so neither is made again because some other volume changed.
 */
class SketchedIncrementalTest {
    /** A closed sketch of lines through [corners] in turn. */
    private fun outline(vararg corners: Pair<Double, Double>): SketchDefinition {
        val points = corners.mapIndexed { i, (x, y) -> SketchPoint(SketchPointId("P${i + 1}"), x, y) }
        val curves = points.indices.map { i ->
            SketchCurve.Line(SketchCurveId("C${points.size + i + 1}"), points[i].id, points[(i + 1) % points.size].id)
        }
        return SketchDefinition(points = points, curves = curves, nextId = 2 * points.size + 1)
    }

    private val rectangle = outline(0.0 to 0.0, 40.0 to 0.0, 40.0 to 30.0, 0.0 to 30.0)
    private val square = outline(5.0 to 5.0, 15.0 to 5.0, 15.0 to 15.0, 5.0 to 15.0)

    /**
     * [count] plates side by side, 60 apart along x, each drawn as a sketch and extruded, with a sketch on its top face
     * cut into it: plate k's sketch is feature 4k + 1, the plate 4k + 2, the sketch on it 4k + 3 and its cut 4k + 4.
     * The sketch on the face finds it by a link, as one drawn in the window does, or, not [linked], by its name alone;
     * the cut runs [through] everything, as the window's cut of a sketch does, or 5 mm deep.
     */
    private fun plates(count: Int, linked: Boolean, through: Boolean): Part = (0 until count).fold(Part()) { part, k ->
        val (drawn, base) = part.adding("base ${k + 1}", SketchFeature(rectangle.copy(origin = listOf("${k * 60} mm", "0 mm", "0 mm"))))
        val (made, plate) = drawn.adding("plate ${k + 1}", ExtrudeFeature(ProfileDefinition.Sketched(base), "10 mm"))
        val top = "${plate.value}.top"
        val link = linkTo(BodyId(plate.value), FaceName(top))
        val on = if (linked) square.copy(faceLink = link) else square.copy(face = FaceReference(top))
        val (sketched, pocket) = made.adding("pocket sketch ${k + 1}", SketchFeature(on))
        val extent = if (through) Extent.ThroughAll(Direction.AGAINST) else Extent.Distance
        val cut = ExtrudeFeature(ProfileDefinition.Sketched(pocket), "-5 mm", operation = Operation.Cut(), extent = extent)
        sketched.adding("pocket ${k + 1}", cut).first
    }

    private fun Part.extrusion(id: Int, change: (ExtrudeFeature) -> ExtrudeFeature): Part =
        updating(FeatureId("F$id")) { it.copy(definition = change(it.definition as ExtrudeFeature)) }

    private fun Part.point(id: Int, point: String, x: Double): Part = updating(FeatureId("F$id")) { feature ->
        val sketch = (feature.definition as SketchFeature).sketch
        val moved = sketch.points.map { if (it.id.value == point) it.copy(x = x) else it }
        feature.copy(definition = SketchFeature(sketch.copy(points = moved)))
    }

    private fun computed(evaluator: Evaluator, part: Part): Int {
        val before = evaluator.computations
        assertEquals(emptyList(), evaluator.evaluate(part).problems)
        return evaluator.computations - before
    }

    private fun volumes(evaluator: Evaluator, part: Part) = evaluator.evaluate(part).solids.mapValues { it.value.properties.volume }

    private fun editsReachOnlyTheirOwnPlate(linked: Boolean, through: Boolean) {
        val what = "${if (linked) "linked" else "named"}, ${if (through) "through all" else "to a depth"}"
        val part = plates(PLATES, linked, through)
        val evaluator = Evaluator()
        assertEquals(4 * PLATES, computed(evaluator, part), "$what: every sketch and volume the first time")
        // The middle plate thicker: itself and the cut into it; the sketch on its top moves with the face, solved as it was.
        val thicker = part.extrusion(10) { it.copy(distance = "12 mm") }
        assertEquals(2, computed(evaluator, thicker), "$what: a plate made thicker")
        // Its pocket wider: the sketch on the face, and the cut that sweeps it.
        val wider = thicker.point(11, "P2", 17.0).point(11, "P3", 17.0)
        assertEquals(2, computed(evaluator, wider), "$what: a pocket's sketch")
        // The plate's own outline longer: its sketch, the plate, and the cut into it.
        val longer = wider.point(9, "P2", 44.0).point(9, "P3", 44.0)
        assertEquals(3, computed(evaluator, longer), "$what: a plate's sketch")
        assertEquals(0, computed(evaluator, wider), "$what: undone")
        assertEquals(volumes(Evaluator(), longer), volumes(evaluator, longer), "$what: as a fresh evaluation makes it")
    }

    @Test
    fun anEditOfASketchedPlateComputesItAndItsCutAlone() {
        editsReachOnlyTheirOwnPlate(linked = true, through = false)
        editsReachOnlyTheirOwnPlate(linked = false, through = false)
    }

    @Test
    fun aCutThatRunsThroughEverythingIsNotMadeAgainBecauseAnotherVolumeChanged() {
        editsReachOnlyTheirOwnPlate(linked = true, through = true)
        editsReachOnlyTheirOwnPlate(linked = false, through = true)
    }

    @Test
    fun aCutThatRunsThroughEverythingIsMadeAgainWhenTheVolumesReachFurther() {
        val part = plates(2, linked = true, through = true)
        val evaluator = Evaluator()
        evaluator.evaluate(part)
        // A block under everything: both cuts now have further to run, and are made again to run it.
        val under = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm", origin = listOf("0 mm", "50 mm", "-40 mm"))
        val deeper = part.adding("under", under).first
        assertEquals(3, computed(evaluator, deeper), "the block and both cuts")
        assertEquals(volumes(Evaluator(), deeper), volumes(evaluator, deeper))
    }

    private companion object {
        const val PLATES = 5
    }
}
