package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.FeatureLink
import dittocad.model.document.LoftFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.followingRegions
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What runs through one region of a sketch keeps running through it as the sketch's points and curves come and go. */
class RegionsFollowedTest {
    private fun SketchDefinition.square(x: Double, y: Double, side: Double): Pair<SketchDefinition, List<SketchPointId>> {
        var sketch = this
        val corners = listOf(x to y, x + side to y, x + side to y + side, x to y + side).map { (px, py) ->
            sketch.addingPoint(px, py).also { sketch = it.first }.second
        }
        corners.indices.forEach { at -> sketch = sketch.line(corners[at], corners[(at + 1) % corners.size]) }
        return sketch to corners
    }

    private fun SketchDefinition.line(from: SketchPointId, to: SketchPointId) = addingCurve { SketchCurve.Line(it, from, to) }.first

    private fun SketchDefinition.circle(x: Double, y: Double, radius: Double) =
        addingPoint(x, y).let { (with, centre) -> with.addingCurve { SketchCurve.Circle(it, centre, radius) }.first }

    /** This sketch with the line from [from] to [to] taken out. */
    private fun SketchDefinition.cut(from: SketchPointId, to: SketchPointId) =
        copy(curves = curves.filterNot { it is SketchCurve.Line && setOf(it.start, it.end) == setOf(from, to) })

    private fun SketchDefinition.moving(point: SketchPointId, x: Double, y: Double) =
        copy(points = points.map { if (it.id == point) it.copy(x = x, y = y) else it })

    // A 20 mm square at the origin, and one of 5 mm apart from it.
    private val outer = SketchDefinition().square(0.0, 0.0, 20.0)
    private val drawn = outer.first.square(30.0, 0.0, 5.0).first
    private val corners = outer.second
    private val name = corners.map { it.value }.sorted().joinToString("+")

    private fun part(sketch: SketchDefinition, made: (FeatureId) -> FeatureDefinition): Pair<Part, FeatureId> {
        val (low, id) = Part().adding("low", SketchFeature(sketch))
        return low.adding("made", made(id))
    }

    /** An extrusion 10 mm tall of [region] of [sketch]. */
    private fun extruded(sketch: SketchDefinition, region: String = name) =
        part(sketch) { ExtrudeFeature(ProfileDefinition.Sketched(it, listOf(region)), "10 mm") }

    private fun Part.redrawn(next: SketchDefinition): Part =
        updating(features.first().id) { it.copy(definition = SketchFeature(next)) }.followingRegions(this, emptyMap())

    private fun Part.volumeOf(id: FeatureId): Double {
        val evaluation = Evaluator().evaluate(this)
        assertEquals(emptyList(), evaluation.problems)
        val solid = evaluation.solids.getValue(BodyId(id.value))
        assertEquals(emptyList(), BodyCheck.findings(solid))
        return MassProperties.of(solid).volume
    }

    private fun problemOf(part: Part, id: FeatureId): String =
        assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(part).outcomes.getValue(id)).problem.message

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * abs(expected), "$what: expected $expected, got $actual")

    /** [sketch] with a corner at ([x], [y]) in the line from [from] to [to]. */
    private fun cornered(sketch: SketchDefinition, from: SketchPointId, to: SketchPointId, x: Double, y: Double) =
        sketch.cut(from, to).addingPoint(x, y).let { (with, added) -> with.line(from, added).line(added, to) to added }

    /** Which way [length] goes: 1, -1, or 0 where it goes nowhere. */
    private fun way(length: Double) = if (abs(length) > 1e-9) length / abs(length) else 0.0

    @Test
    fun changingAnExtrusionAndItsCopyReadsNoOtherProfiles() {
        val (base, id) = extruded(drawn)
        val (both, high) = base.adding("high", SketchFeature(drawn.copy(origin = listOf("0 mm", "0 mm", "30 mm"))))
        val profile = (base.feature(id).definition as ExtrudeFeature).profile
        val sections = listOf(profile, ProfileDefinition.Sketched(high, listOf(name)))
        val copy = base.feature(id).copy(id = FeatureId("copy"), link = FeatureLink(id))
        listOf(10, 1_000).forEach { count ->
            var reads = 0
            val profiles = object : AbstractList<ProfileDefinition>() {
                override val size = sections.size

                override fun get(index: Int): ProfileDefinition = sections[index].also { reads++ }
            }
            val lofts = List(count) { Feature(FeatureId("loft$it"), "loft", LoftFeature(profiles)) }
            val before = both.copy(features = both.features + copy + lofts)
            val after = before.updating(id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "12 mm")) }
            reads = 0
            val followed = after.followingRegions(before, emptyMap())
            assertEquals(0, reads, "$count lofts")
            assertEquals("12 mm", (followed.feature(copy.id).definition as ExtrudeFeature).distance)
            val rescanned = after.copy(features = after.features.toList()).followingRegions(before, emptyMap())
            assertTrue(reads > 0)
            assertEquals(rescanned, followed)
        }
    }

    @Test
    fun aCornerAddedMovedAndTakenAwayStaysInTheSameRegion() {
        val (part, id) = extruded(drawn)
        assertNear(4000.0, part.volumeOf(id), "as drawn")
        val (with, added) = cornered(drawn, corners[0], corners[1], 10.0, 0.0)
        val longer = part.redrawn(with)
        assertNear(4000.0, longer.volumeOf(id), "a corner in an edge changes nothing")
        val pulled = longer.redrawn(with.moving(added, 10.0, -10.0))
        assertNear(5000.0, pulled.volumeOf(id), "the corner pulled out")
        val again = pulled.redrawn(drawn)
        assertNear(4000.0, again.volumeOf(id), "the corner taken away")
        assertEquals(part, again, "and the region named as it was")
    }

    @Test
    fun everyCornerRoundedOneAfterAnotherIsStillTheRegion() {
        val (made, id) = extruded(drawn)
        var (sketch, part) = drawn to made
        corners.forEachIndexed { at, corner ->
            // The two lines at the corner end 2 mm short of it, on an arc that touches both.
            val (from, to) = listOf(-1, 1).map { step ->
                sketch.curves.filterIsInstance<SketchCurve.Line>().filter { corner in it.ends }
                    .map { line -> line.ends.first { it != corner } }[if (step < 0) 0 else 1]
            }
            val place = { point: SketchPointId -> sketch.points.first { it.id == point }.let { it.x to it.y } }
            val (cx, cy) = place(corner)
            val towards = { point: SketchPointId ->
                place(point).let { (x, y) -> way(x - cx) to way(y - cy) }
            }
            val (u, v) = towards(from) to towards(to)
            var next = sketch.cut(from, corner).cut(corner, to)
            val a = next.addingPoint(cx + 2 * u.first, cy + 2 * u.second).also { next = it.first }.second
            val b = next.addingPoint(cx + 2 * v.first, cy + 2 * v.second).also { next = it.first }.second
            val centre = next.addingPoint(cx + 2 * (u.first + v.first), cy + 2 * (u.second + v.second)).also { next = it.first }.second
            // Counterclockwise the short way: from the one whose turn to the other is to the left.
            val left = (-v.first) * (-u.second) - (-v.second) * (-u.first) > 0
            val (start, end) = if (left) a to b else b to a
            next = next.line(from, a).line(to, b).addingCurve { SketchCurve.Arc(it, centre, start, end, 2.0) }.first
            next = next.copy(points = next.points.filterNot { it.id == corner })
            sketch = next
            part = part.redrawn(next)
            assertNear((400.0 - (at + 1) * (4.0 - PI)) * 10.0, part.volumeOf(id), "${at + 1} corners rounded")
        }
    }

    @Test
    fun aLineDrawnAcrossLeavesTheWholeRegionSweptAndTakenOutJoinsItAgain() {
        val (part, id) = extruded(drawn)
        val across = part.redrawn(drawn.line(corners[0], corners[2]))
        assertNear(4000.0, across.volumeOf(id), "both halves")
        assertEquals(2, (across.feature(id).definition as ExtrudeFeature).let { (it.profile as ProfileDefinition.Sketched).regions?.size })
        val again = across.redrawn(drawn)
        assertEquals(part, again)
        assertNear(4000.0, again.volumeOf(id), "whole again")
    }

    @Test
    fun aCircleDraggedAcrossItsEdgeCutsNothingFromIt() {
        val (part, id) = extruded(drawn.circle(50.0, 50.0, 4.0))
        val moved = { x: Double, y: Double -> part.redrawn(drawn.circle(x, y, 4.0)) }
        assertNear(4000.0, moved(10.0, 0.0).volumeOf(id), "over an edge")
        assertNear(4000.0, moved(20.0, 20.0).volumeOf(id), "over a corner")
        assertNear((400.0 - PI * 16) * 10, moved(10.0, 10.0).volumeOf(id), "inside it, a hole")
        assertEquals(part, moved(50.0, 50.0), "nothing of it renamed")
    }

    @Test
    fun theTwoPartsOfACircleALineCutsAreTwoRegions() {
        val cut = SketchDefinition().circle(0.0, 0.0, 10.0).addingPoint(-20.0, 0.0).let { (with, a) ->
            with.addingPoint(20.0, 0.0).let { (both, b) -> both.line(a, b) }
        }
        val names = Evaluator().evaluate(part(cut) { ExtrudeFeature(ProfileDefinition.Sketched(it), "10 mm") }.first)
            .sketches.values.single().regions.orThrow().map { it.name }
        assertEquals(2, names.toSet().size, "$names")
        names.forEach { half -> extruded(cut, half).let { (part, id) -> assertNear(PI * 500, part.volumeOf(id), half) } }
        val once = names.first().substringBeforeLast("~")
        extruded(cut, once).let { (part, id) -> assertNear(PI * 1000, part.volumeOf(id), "named as both were once") }
    }

    @Test
    fun aCircleSplitByALineIsStillAllOfIt() {
        val round = SketchDefinition().circle(0.0, 0.0, 10.0)
        val (part, id) = extruded(round, round.curves.single().id.value)
        val far = round.addingPoint(-20.0, 30.0).let { (with, a) -> with.addingPoint(20.0, 30.0).let { (both, b) -> both.line(a, b) } }
        assertNear(PI * 1000, part.redrawn(far).volumeOf(id), "the line clear of it")
        val across = far.copy(points = far.points.map { if (it.y == 30.0) it.copy(y = 3.0) else it })
        assertNear(PI * 1000, part.redrawn(far).redrawn(across).volumeOf(id), "and dragged across it")
    }

    @Test
    fun aRegionTakenAwayIsSaidGoneAndNoNeighbourTakesItsPlace() {
        val (joined, right) = outer.first.addingPoint(40.0, 20.0).let { (with, top) ->
            with.addingPoint(40.0, 0.0).let { (both, low) -> both.line(corners[1], low).line(low, top).line(top, corners[2]) to low }
        }
        val (part, id) = extruded(joined)
        assertNear(4000.0, part.volumeOf(id), "one of two side by side")
        val open = joined.copy(
            curves = joined.curves.filterNot { corners[0] in it.points },
            points = joined.points.filterNot { it.id == corners[0] },
        )
        assertTrue("is there any more" in problemOf(part.redrawn(open), id))
        val inside = drawn.square(5.0, 5.0, 10.0)
        val small = inside.second.map { it.value }.sorted().joinToString("+")
        val (within, held) = extruded(inside.first, small)
        assertNear(1000.0, within.volumeOf(held), "a square in a square")
        assertTrue("is there any more" in problemOf(within.redrawn(drawn), held), "the square round it is no part of it")
        assertTrue(right !in corners)
    }

    @Test
    fun aCornerTakenOutAndItsGapClosedIsTheRegionAgain() {
        val (part, id) = extruded(drawn)
        val open = drawn.copy(
            curves = drawn.curves.filterNot { corners[3] in it.points },
            points = drawn.points.filterNot { it.id == corners[3] },
        )
        val gone = part.redrawn(open)
        assertTrue("is there any more" in problemOf(gone, id))
        assertNear(2000.0, gone.redrawn(open.line(corners[2], corners[0])).volumeOf(id), "a triangle of what was left")
    }

    @Test
    fun aLoftRunsThroughItsRegionStill() {
        val top = SketchDefinition(origin = listOf("0 mm", "0 mm", "30 mm")).square(5.0, 5.0, 10.0).first
        val (low, sketch) = Part().adding("low", SketchFeature(drawn))
        val (both, above) = low.adding("high", SketchFeature(top))
        val (part, loft) = both.adding(
            "loft",
            LoftFeature(listOf(ProfileDefinition.Sketched(sketch, listOf(name)), ProfileDefinition.Sketched(above))),
        )
        val frustum = 30.0 / 3 * (400.0 + 100.0 + sqrt(400.0 * 100.0))
        assertNear(frustum, part.volumeOf(loft), "as drawn")
        val held = drawn.constrained(SketchConstraint.Horizontal(drawn.curves.first().id))
        val constrained = part.updating(sketch) { it.copy(definition = SketchFeature(held)) }
        assertEquals(constrained, part.redrawn(held), "a constraint renames nothing")
        val (with, _) = cornered(drawn, corners[0], corners[1], 10.0, -10.0)
        assertTrue(part.redrawn(with).volumeOf(loft) > frustum, "a corner added below its first profile")
        assertEquals(
            "profile 1 of the loft has 2 regions, and it runs through one at each profile",
            problemOf(part.redrawn(drawn.line(corners[0], corners[2])), loft),
        )
    }
}
