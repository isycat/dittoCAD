package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.Link
import dittocad.model.document.LoftFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.changesNothing
import dittocad.model.evaluation.frozenOf
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.linksOf
import dittocad.model.evaluation.relinking
import dittocad.model.evaluation.unlinking
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A volume through two or more profiles, sketches' regions and flat faces, following each of them. */
class LoftTest {
    /** A sketch [height] up the z axis, of one circle of each of [radii] round its origin. */
    private fun discs(height: Double, vararg radii: Double): SketchDefinition {
        val (sketch, centre) = SketchDefinition(origin = listOf("0 mm", "0 mm", "$height mm")).addingPoint(0.0, 0.0)
        return radii.fold(sketch) { drawn, radius -> drawn.addingCurve { SketchCurve.Circle(it, centre, radius) }.first }
    }

    /** A sketch [height] up the z axis, of a square of [side] round its origin. */
    private fun square(height: Double, side: Double): SketchDefinition {
        var sketch = SketchDefinition(origin = listOf("0 mm", "0 mm", "$height mm"))
        val half = side / 2
        val corners = listOf(-half to -half, half to -half, half to half, -half to half).map { (x, y) ->
            sketch.addingPoint(x, y).also { sketch = it.first }.second
        }
        corners.indices.forEach { at ->
            sketch = sketch.addingCurve { SketchCurve.Line(it, corners[at], corners[(at + 1) % corners.size]) }.first
        }
        return sketch
    }

    private fun Part.drawing(vararg sketches: SketchDefinition): Pair<Part, List<FeatureId>> {
        var part = this
        return sketches.map { drawn -> part.adding("profile", SketchFeature(drawn)).also { part = it.first }.second }.let { part to it }
    }

    /** [sketches] drawn, each one's regions a profile of a loft through them in turn. */
    private fun lofted(vararg sketches: SketchDefinition): Triple<Part, FeatureId, List<FeatureId>> {
        val (drawn, ids) = Part().drawing(*sketches)
        val (part, loft) = drawn.adding("loft", LoftFeature(ids.map { ProfileDefinition.Sketched(it) }))
        return Triple(part, loft, ids)
    }

    /** A 20 mm square block 10 tall, and a loft from its top to a 10 mm square 30 up. */
    private fun onBlock(operation: Operation): Triple<Part, FeatureId, FaceLink> {
        val (base, block) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"))
        val (part, ids) = base.drawing(square(30.0, 10.0))
        val top = FaceLink(BodyId(block.value), "${block.value}.top")
        val (made, loft) = part.adding(
            "loft",
            LoftFeature(listOf(ProfileDefinition.Face(top), ProfileDefinition.Sketched(ids.single())), operation),
        )
        return Triple(made, loft, top)
    }

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.solids.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun Part.volumeOf(id: FeatureId) = MassProperties.of(evaluate(this).solids.getValue(BodyId(id.value))).volume

    /** What the loft [id] of [part] says it cannot do. */
    private fun problemOf(part: Part, id: FeatureId): String =
        assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(part).outcomes.getValue(id)).problem.message

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * abs(expected), "$what: expected $expected, got $actual")

    // A frustum between two parallel, alike ends of areas [a] and [b].
    private fun frustum(a: Double, b: Double, height: Double) = height / 3 * (a + b + kotlin.math.sqrt(a * b))

    @Test
    fun twoProfilesMakeTheFrustumBetweenThemAndReadBackAsWritten() {
        val (cone, round) = lofted(discs(0.0, 10.0), discs(20.0, 5.0))
        assertNear(frustum(PI * 100, PI * 25, 20.0), cone.volumeOf(round), "two circles")
        val (pyramid, squared) = lofted(square(0.0, 20.0), square(30.0, 10.0))
        assertNear(frustum(400.0, 100.0, 30.0), pyramid.volumeOf(squared), "two squares")
        val faces = evaluate(pyramid).solids.getValue(BodyId(squared.value)).faces.map { it.name.value }
        assertTrue("${squared.value}.start" in faces && "${squared.value}.end" in faces, "it ends in its first and last: $faces")
        assertEquals(6, faces.size)
        assertEquals(pyramid, DocumentFormat.decode(DocumentFormat.encode(Document.of(pyramid))).parts.single(), "reads back as written")
    }

    @Test
    fun severalProfilesAreRunThroughInTheirOrder() {
        val (part, loft) = lofted(discs(0.0, 10.0), discs(10.0, 10.0), discs(20.0, 10.0))
        assertNear(PI * 100 * 20, part.volumeOf(loft), "three alike circles are a cylinder")
        val (waisted, thin) = lofted(discs(0.0, 10.0), discs(10.0, 5.0), discs(20.0, 10.0))
        assertTrue(waisted.volumeOf(thin) < PI * 100 * 20 * 0.7, "it narrows to its middle profile")
    }

    @Test
    fun twoNextToEachOtherInOnePlaneAreRefusedAndSaidWhich() {
        val (part, ids) = Part().drawing(discs(0.0, 10.0), square(0.0, 30.0), discs(20.0, 5.0))
        val (low, flat, high) = ids.map { ProfileDefinition.Sketched(it) }
        val (side, sideId) = part.adding("loft", LoftFeature(listOf(high, low, flat)))
        assertEquals("profiles 2 and 3 of the loft lie in one plane, and nothing runs between them", problemOf(side, sideId))
    }

    @Test
    fun aHoleInEveryProfileRunsThroughIt() {
        val (part, loft) = lofted(discs(0.0, 10.0, 4.0), discs(20.0, 5.0, 2.0))
        assertNear(frustum(PI * 100, PI * 25, 20.0) - frustum(PI * 16, PI * 4, 20.0), part.volumeOf(loft), "a tapered tube")
        val (closing, half) = lofted(discs(0.0, 10.0, 4.0), discs(20.0, 5.0))
        assertEquals(
            "profile 1 of the loft has 1 holes and profile 2 has 0, and a hole runs the whole way through",
            problemOf(closing, half),
        )
    }

    @Test
    fun itFollowsTheSketchesAndFacesItRunsThrough() {
        val (part, loft, _) = onBlock(Operation.NewBody)
        assertNear(frustum(400.0, 100.0, 20.0), part.volumeOf(loft), "from the block's top")
        val taller = part.updating(part.features.first().id) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "15 mm"))
        }
        assertNear(frustum(400.0, 100.0, 15.0), taller.volumeOf(loft), "the block taller, its top nearer the sketch")
        val sketch = part.features.first { it.definition is SketchFeature }.id
        val wider = part.updating(sketch) { it.copy(definition = SketchFeature(square(30.0, 20.0))) }
        assertNear(400.0 * 20, wider.volumeOf(loft), "the sketch as wide as the block")
    }

    @Test
    fun addedToTheBlockItGrowsFromAndCutFromOneItMeets() {
        val (added, _, _) = onBlock(Operation.Add())
        val solid = evaluate(added).solids.values.single()
        assertNear(4000.0 + frustum(400.0, 100.0, 20.0), MassProperties.of(solid).volume, "one volume of both")
        val (base, block) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"))
        val (drawn, ids) = base.drawing(square(0.0, 8.0), square(10.0, 4.0))
        val (cut, _) = drawn.adding("loft", LoftFeature(ids.map { ProfileDefinition.Sketched(it) }, Operation.Cut()))
        assertTrue(cut.volumeOf(block) < 4000.0, "a tapered hole in it")
    }

    @Test
    fun aCutThatMeetsNothingChangesNothing() {
        val (base, _) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"))
        val (drawn, ids) = base.drawing(discs(30.0, 5.0), discs(40.0, 3.0))
        val (missed, cut) = drawn.adding("loft", LoftFeature(ids.map { ProfileDefinition.Sketched(it) }, Operation.Cut()))
        assertTrue(evaluate(missed).changesNothing(missed.feature(cut)), "it is over the block")
        val (grown, added) = onBlock(Operation.Add())
        assertTrue(!evaluate(grown).changesNothing(grown.feature(added)), "it grows the block")
        val centred = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf("-10 mm", "-10 mm", "0 mm"))
        val (within, inside) = Part().adding("block", centred).first
            .drawing(square(2.0, 8.0), square(6.0, 4.0)).let { (part, sketches) ->
                part.adding("loft", LoftFeature(sketches.map { ProfileDefinition.Sketched(it) }, Operation.Add()))
            }
        assertTrue(evaluate(within).changesNothing(within.feature(inside)), "it lies wholly inside the block")
    }

    @Test
    fun aProfileUnlinkedStaysWhereItWasAndLinksAgain() {
        listOf(Operation.NewBody, Operation.Add()).forEach { operation ->
            val (part, loft, top) = onBlock(operation)
            val before = evaluate(part)
            assertEquals(2, part.linksOf(loft).size, "the face and the sketch")
            val unlinked = assertNotNull(part.unlinking(loft, Link.Face(top), before), "$operation: its face freezes")
            assertEquals(listOf<Link>(Link.Face(top)), unlinked.frozenOf(loft))
            assertEquals(1, unlinked.linksOf(loft).size, "still following the sketch")
            val volumes = { of: Part -> evaluate(of).solids.values.sumOf { MassProperties.of(it).volume } }
            assertNear(volumes(part), volumes(unlinked), "$operation: as it was")
            assertEquals(unlinked, DocumentFormat.decode(DocumentFormat.encode(Document.of(unlinked))).parts.single())
            assertEquals(part, unlinked.relinking(loft, Link.Face(top)), "$operation: linked again")
        }
        val (part, loft, ids) = lofted(square(0.0, 20.0), square(30.0, 10.0))
        val unlinked = assertNotNull(part.unlinking(loft, Link.Sketch(ids.last()), evaluate(part)))
        val moved = unlinked.updating(ids.last()) { it.copy(definition = SketchFeature(square(60.0, 10.0))) }
        assertNear(frustum(400.0, 100.0, 30.0), moved.volumeOf(loft), "a frozen profile no longer follows its sketch")
    }

    @Test
    fun aLoftFromAFaceStandsInTheFacesElement() {
        val (held, element) = Part().addingElement("held")
        val (part, block) = held.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"), element = element)
        val top = ProfileDefinition.Face(FaceLink(BodyId(block.value), "${block.value}.top"))
        assertEquals(element, part.levelFor(LoftFeature(listOf(top, top)), null, evaluate(part)))
    }

    @Test
    fun whatItCannotRunThroughIsSaid() {
        val (one, single) = lofted(discs(0.0, 10.0))
        assertEquals("a loft runs through two profiles or more", problemOf(one, single))
        var pair = discs(20.0, 5.0)
        val beside = pair.addingPoint(30.0, 0.0).also { pair = it.first }.second
        pair = pair.addingCurve { SketchCurve.Circle(it, beside, 5.0) }.first
        val (two, several) = lofted(discs(0.0, 10.0), pair)
        assertEquals("profile 2 of the loft has 2 regions, and it runs through one at each profile", problemOf(two, several))
        val (gone, loft, _) = lofted(discs(0.0, 10.0), SketchDefinition())
        assertTrue(problemOf(gone, loft).isNotBlank(), "a sketch with nothing closed")
    }
}
