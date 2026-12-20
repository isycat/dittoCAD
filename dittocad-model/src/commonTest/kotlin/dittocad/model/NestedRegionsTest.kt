package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchDirection
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.SketchRegion
import dittocad.model.evaluation.swept
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The reference report of 2026-11-16: a loop drawn inside another, as inside a face's outline, could not be picked. Its
 * inside is a region to pick and sweep on its own, however deep it lies, and a sketch swept whole sweeps what it did:
 * the plate with its holes.
 */
class NestedRegionsTest {
    private val sketch = FeatureId("F1")
    private val made = BodyId("F2")

    private fun square(drawn: SketchDefinition, x: Double, y: Double, size: Double): SketchDefinition {
        val (points, corners) = listOf(x to y, x + size to y, x + size to y + size, x to y + size)
            .fold(drawn to emptyList<SketchPointId>()) { (next, ids), (px, py) ->
                next.addingPoint(px, py).let { (with, id) -> with to ids + id }
            }
        return corners.indices.fold(points) { next, i ->
            next.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % corners.size]) }.first
        }
    }

    private fun circle(drawn: SketchDefinition, x: Double, y: Double, radius: Double): SketchDefinition {
        val (withCentre, centre) = drawn.addingPoint(x, y)
        return withCentre.addingCurve { SketchCurve.Circle(it, centre, radius) }.first
    }

    /**
     * A 40 mm square from (10, 0); inside it a 20 mm square, inside that a circle of radius 6 and inside that one of
     * radius 2; and beside the 20 mm square, still inside the 40 mm one, a circle of radius 3.
     */
    private val drawn = circle(
        circle(circle(square(square(SketchDefinition(), 10.0, 0.0, 40.0), 14.0, 10.0, 20.0), 24.0, 20.0, 6.0), 24.0, 20.0, 2.0),
        42.0,
        20.0,
        3.0,
    )

    private val areas = listOf(1600.0 - 400.0 - PI * 9.0, 400.0 - PI * 36.0, PI * 36.0 - PI * 4.0, PI * 4.0, PI * 9.0)

    private fun part(profile: ProfileDefinition.Sketched): Part =
        Part().adding("sketch", SketchFeature(drawn)).first.adding("swept", ExtrudeFeature(profile, "10 mm")).first

    private fun evaluated(part: Part): Evaluation = Evaluator().evaluate(part).also { assertEquals(emptyList(), it.problems) }

    private fun regions(): List<SketchRegion> =
        evaluated(part(ProfileDefinition.Sketched(sketch))).sketches.getValue(sketch).regions.orThrow()

    private fun areaOf(region: SketchRegion): Double =
        MassProperties.of(Solids.extrude(region.profile, Frame.WORLD, 1.0, "r").orThrow()).volume

    private fun volume(profile: ProfileDefinition.Sketched): Double =
        MassProperties.of(evaluated(part(profile)).solids.getValue(made)).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun everyLoopsInsideIsARegionWithANameOfItsOwn() {
        val regions = regions()
        assertEquals(5, regions.size, "the plate, the square, the ring, the disc and the circle beside them")
        assertEquals(5, regions.map { it.name }.distinct().size, regions.map { it.name }.toString())
        assertTrue(regions.none { it.name.isEmpty() }, regions.map { it.name }.toString())
        regions.sortedByDescending(::areaOf).zip(areas.sortedDescending()).forEach { (region, area) ->
            assertNear(area, areaOf(region), region.name)
        }
        // None overlaps another and nothing inside the outline is left out: together they cover it once.
        assertNear(1600.0, regions.sumOf(::areaOf), "all the regions")
    }

    @Test
    fun theSketchFillsItsRegionsByTurnsGoingInwards() {
        val byArea = regions().associateBy { region -> areas.indexOfFirst { abs(it - areaOf(region)) < 1e-6 } }
        assertEquals(listOf(true, false, true, false, false), areas.indices.map { byArea.getValue(it).filled })
        assertEquals(listOf(2, 1, 1, 0, 0), areas.indices.map { byArea.getValue(it).profile.holes.size })
        assertEquals(regions().filter { it.filled }, regions().swept(null), "naming none sweeps what the sketch fills")
    }

    @Test
    fun aSketchSweptWholeMakesThePlateWithItsHolesAsBefore() {
        assertNear((areas[0] + areas[2]) * 10.0, volume(ProfileDefinition.Sketched(sketch)), "the plate and the ring")
        val turned = Part().adding("sketch", SketchFeature(drawn)).first
            .adding("turned", RevolveFeature(ProfileDefinition.Sketched(sketch), RevolveAxis.OfSketch(SketchDirection.Y), "360 deg")).first
        // Pappus: each region's area round the y axis at its centroid's distance, the plate's 30 less its holes'.
        val moment = 1600.0 * 30.0 - 400.0 * 24.0 - PI * 9.0 * 42.0 + (PI * 36.0 - PI * 4.0) * 24.0
        assertNear(2 * PI * moment, MassProperties.of(evaluated(turned).solids.getValue(made)).volume, "the same regions turned")
    }

    @Test
    fun eachLoopsInsideSweepsOnItsOwn() {
        regions().forEach { region ->
            assertNear(areaOf(region) * 10.0, volume(ProfileDefinition.Sketched(sketch, listOf(region.name))), region.name)
        }
    }

    @Test
    fun aRegionSweptWithTheLoopsInsideItIsOneWholeVolume() {
        val body = evaluated(part(ProfileDefinition.Sketched(sketch, regions().map { it.name }))).solids.getValue(made)
        assertNear(1600.0 * 10.0, MassProperties.of(body).volume, "the outline's whole inside")
        assertEquals(6, body.faces.size, "one block: its holes closed, their walls gone")
    }
}
