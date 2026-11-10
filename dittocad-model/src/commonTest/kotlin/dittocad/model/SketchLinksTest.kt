package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Extent
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Link
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.childSketches
import dittocad.model.evaluation.frozenOf
import dittocad.model.evaluation.linksOf
import dittocad.model.evaluation.relinking
import dittocad.model.evaluation.reparentingSketch
import dittocad.model.evaluation.splittingSketch
import dittocad.model.evaluation.unlinking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The owner's reports 220, 221 and 223: what is made from a sketch follows it, sketches lie within sketches and move with
 * them, and every link to other geometry can be cut, freezing what it read, and put back.
 */
class SketchLinksTest {
    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { assertEquals(emptyList(), it.problems) }

    private fun bodyOf(evaluation: Evaluation, feature: FeatureId) = evaluation.bodies.getValue(BodyId(feature.value))

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue(expected.distanceTo(actual) <= 1e-6, "$what: expected $expected, got $actual")

    /** [sketch] with the rectangle from ([x0], [y0]) to ([x1], [y1]) added, a width held on its first side, and its sides' ids. */
    private fun rectangle(
        sketch: SketchDefinition,
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
    ): Pair<SketchDefinition, List<SketchCurveId>> {
        var drawn = sketch
        val corners = listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1).map { (x, y) ->
            drawn.addingPoint(x, y).also { drawn = it.first }.second
        }
        val sides = corners.indices.map { i ->
            drawn.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % 4]) }.also { drawn = it.first }.second
        }
        return drawn.constrained(SketchConstraint.Horizontal(sides[0])) to sides
    }

    /** A sketch on XY with a 10 × 10 square at the origin and a 20 × 10 rectangle from x = 20, and the rectangle's sides. */
    private fun twoShapes(): Pair<Part, Pair<FeatureId, List<SketchCurveId>>> {
        val (square, _) = rectangle(SketchDefinition(), 0.0, 0.0, 10.0, 10.0)
        val (both, wide) = rectangle(square, 20.0, 0.0, 40.0, 10.0)
        val (part, sketch) = Part().adding("sketch", FeatureDefinition.Sketch(both))
        return part to (sketch to wide)
    }

    private fun regionNames(evaluation: Evaluation, sketch: FeatureId): List<String> =
        (assertNotNull(evaluation.sketches[sketch]).regions as Outcome.Done).value.map { it.name }

    @Test
    fun aShapeSplitIntoItsOwnSketchLiesInTheFirstMovesWithItAndTakesItsExtrusionAlong() {
        val (drawn, picked) = twoShapes()
        val (sketch, wide) = picked
        val names = regionNames(evaluate(drawn), sketch)
        // The rectangle's region is named by its corners, the points its sides start at.
        val corners = (drawn.feature(sketch).definition as FeatureDefinition.Sketch).sketch.curves
            .filter { it.id in wide }.map { (it as SketchCurve.Line).start.value }
        val wideRegion = names.single { name -> name.split(Regex("[^A-Za-z0-9]+")).any { it in corners } }
        val (picking, raised) = drawn.adding(
            "raised",
            FeatureDefinition.Extrude(ProfileDefinition.Sketched(sketch, listOf(wideRegion)), "5 mm"),
        )
        val (everything, all) = picking.adding("all", FeatureDefinition.Extrude(ProfileDefinition.Sketched(sketch), "2 mm"))
        val before = evaluate(everything)
        val (split, child) = everything.splittingSketch(sketch, wide.toSet())
        assertEquals(listOf(child), split.childSketches(sketch))
        val childSketch = (split.feature(child).definition as FeatureDefinition.Sketch).sketch
        assertEquals(sketch, childSketch.parent)
        assertEquals(wide.toSet(), childSketch.curves.map { it.id }.toSet(), "the picked curves moved")
        assertEquals(listOf(SketchConstraint.Horizontal(wide[0])), childSketch.constraints, "with the constraint on them")
        assertEquals(
            ProfileDefinition.Sketched(child, listOf(wideRegion)),
            (split.feature(raised).definition as FeatureDefinition.Extrude).profile,
        )
        assertEquals(ProfileDefinition.Sketched(sketch), (split.feature(all).definition as FeatureDefinition.Extrude).profile)
        val after = evaluate(split)
        assertNear(
            MassProperties.of(bodyOf(before, raised)).volume,
            MassProperties.of(bodyOf(after, raised)).volume,
            "the raised rectangle",
        )
        assertNear(10.0 * 10.0 * 2.0, MassProperties.of(bodyOf(after, all)).volume, "the first sketch keeps its square alone")
        // Moving the first sketch moves the one within it, and the rectangle raised from that.
        val moved = split.updating(sketch) { feature ->
            val definition = (feature.definition as FeatureDefinition.Sketch).sketch
            feature.copy(definition = FeatureDefinition.Sketch(definition.copy(origin = listOf("0 mm", "0 mm", "7 mm"))))
        }
        assertNear(7.0, bodyOf(evaluate(moved), raised).bounds.min.z, "the child sketch rose with its parent")
        val shifted = moved.updating(child) { feature ->
            val definition = (feature.definition as FeatureDefinition.Sketch).sketch
            feature.copy(definition = FeatureDefinition.Sketch(definition.copy(origin = listOf("5 mm", "0 mm", "0 mm"))))
        }
        assertNear(Vec3(25.0, 0.0, 7.0), bodyOf(evaluate(shifted), raised).bounds.min, "moved within its parent")
    }

    @Test
    fun aSketchTakenOutOrMovedIntoAnotherStaysWhereItLies() {
        val (drawn, picked) = twoShapes()
        val (sketch, wide) = picked
        val (split, child) = drawn.splittingSketch(sketch, wide.toSet())
        val (raising, raised) = split.adding("raised", FeatureDefinition.Extrude(ProfileDefinition.Sketched(child), "5 mm"))
        val placed = raising.updating(sketch) { feature ->
            val definition = (feature.definition as FeatureDefinition.Sketch).sketch
            feature.copy(definition = FeatureDefinition.Sketch(definition.copy(origin = listOf("1 mm", "2 mm", "3 mm"))))
        }
        val evaluation = evaluate(placed)
        val where = bodyOf(evaluation, raised).bounds
        val out = assertNotNull(placed.reparentingSketch(child, null, evaluation), "taken out")
        assertNull((out.feature(child).definition as FeatureDefinition.Sketch).sketch.parent)
        assertEquals(where, bodyOf(evaluate(out), raised).bounds, "where it lay")
        val (withOther, other) = out.adding(
            "other",
            FeatureDefinition.Sketch(SketchDefinition(origin = listOf("0.5 mm", "0 mm", "3 mm"))),
        )
        val into = assertNotNull(withOther.reparentingSketch(child, other, evaluate(withOther)), "moved into another")
        val origin = (into.feature(child).definition as FeatureDefinition.Sketch).sketch.origin
        assertEquals(listOf("0.5 mm", "2 mm", "0 mm"), origin, "its origin within the other, written exactly")
        assertEquals(where, bodyOf(evaluate(into), raised).bounds, "still where it lay")
        assertNull(into.reparentingSketch(other, child, evaluate(into)), "a sketch cannot lie within one that lies in it")
        val (withSide, side) = into.adding("side", FeatureDefinition.Sketch(SketchDefinition(plane = SketchPlane.XZ)))
        assertNull(withSide.reparentingSketch(child, side, evaluate(withSide)), "nor in one of other axes")
    }

    /** A 40 × 30 × 10 plate. */
    private fun plate(): Pair<Part, FeatureId> =
        Part().adding("plate", FeatureDefinition.Extrude(ProfileDefinition.Rectangle("40 mm", "30 mm"), "10 mm"))

    @Test
    fun aSketchLinkedToAFaceFollowsItAndMovesWithinIt() {
        val (part, plate) = plate()
        val (square, _) = rectangle(SketchDefinition(faceLink = FaceLink(BodyId(plate.value), "${plate.value}.top")), 0.0, 0.0, 5.0, 5.0)
        val (sketched, sketch) = part.adding("on top", FeatureDefinition.Sketch(square.copy(origin = listOf("3 mm", "4 mm", "0 mm"))))
        val (raised, boss) = sketched.adding("boss", FeatureDefinition.Extrude(ProfileDefinition.Sketched(sketch), "2 mm"))
        val first = bodyOf(evaluate(raised), boss).bounds
        assertNear(10.0, first.min.z, "on the plate's top")
        val thicker = raised.updating(plate) { feature ->
            feature.copy(definition = (feature.definition as FeatureDefinition.Extrude).copy(distance = "12 mm"))
        }
        val moved = bodyOf(evaluate(thicker), boss).bounds
        assertNear(12.0, moved.min.z, "the plate thicker, the sketch on its top rose with it")
        assertNear(first.size.length, moved.size.length, "the same square, moved by 3 and 4 within the face")
        assertEquals(listOf(Link.Face(FaceLink(BodyId(plate.value), "${plate.value}.top"))), raised.linksOf(sketch))
    }

    @Test
    fun everyLinkCutFreezesWhatItReadWhereItWasAndPutBackFollowsAgain() {
        val (part, _) = plate()
        val (planed, plane) = part.adding(
            "plane",
            FeatureDefinition.Construction(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "25 mm"))),
        )
        val (topped, top) = planed.adding(
            "top",
            FeatureDefinition.Construction(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "40 mm"))),
        )
        val (drawn, axisSides) = rectangle(SketchDefinition(on = plane), 50.0, 0.0, 60.0, 10.0)
        val (sketched, sketch) = topped.adding("sketch", FeatureDefinition.Sketch(drawn))
        val (extruded, prism) = sketched.adding(
            "prism",
            FeatureDefinition.Extrude(ProfileDefinition.Sketched(sketch), "5 mm", extent = Extent.UpTo(top)),
        )
        val (revolved, ring) = extruded.adding(
            "ring",
            FeatureDefinition.Revolve(ProfileDefinition.Sketched(sketch), RevolveAxis.Line(axisSides[3]), "90 deg"),
        )
        val (mirrored, image) = revolved.adding("image", FeatureDefinition.Mirror(prism, PlaneReference.Construction(top)))
        val evaluation = evaluate(mirrored)
        val cases = listOf(
            sketch to Link.Plane(plane),
            prism to Link.Sketch(sketch),
            prism to Link.Plane(top),
            ring to Link.Sketch(sketch, axis = RevolveAxis.Line(axisSides[3])),
            image to Link.Plane(top),
        )
        cases.forEach { (feature, link) ->
            assertTrue(link in mirrored.linksOf(feature), "$feature reads $link")
            val cut = assertNotNull(mirrored.unlinking(feature, link, evaluation), "$feature unlinked from $link")
            assertEquals(listOf(link), cut.frozenOf(feature), "$feature remembers $link")
            assertTrue(link !in cut.linksOf(feature), "$feature no longer reads $link")
            val frozen = evaluate(cut)
            listOf(prism, ring, image).forEach { made ->
                val (was, now) = bodyOf(evaluation, made) to bodyOf(frozen, made)
                assertNear(MassProperties.of(was).volume, MassProperties.of(now).volume, "$made's volume with $feature unlinked")
                assertNear(was.bounds.min, now.bounds.min, "$made where it was with $feature unlinked")
                assertEquals(was.faces.map { it.name }.toSet(), now.faces.map { it.name }.toSet(), "$made's faces keep their names")
            }
            assertEquals(mirrored, cut.relinking(feature, link), "$feature linked again as it was")
        }
        val prismUnlinked = assertNotNull(mirrored.unlinking(prism, Link.Plane(top), evaluation))
        val moved = prismUnlinked.updating(top) { feature ->
            feature.copy(definition = FeatureDefinition.Construction(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "50 mm"))))
        }
        // The top plane moved up; the prism's frozen end stayed where the plane was.
        assertNear(40.0, bodyOf(evaluate(moved), prism).bounds.max.z, "frozen at 40 mm")
        assertNull(mirrored.unlinking(prism, Link.Face(FaceLink(BodyId("F1"), "F1.top")), evaluation), "no such link")
    }

    @Test
    fun sketchesWithinSketchesAndFrozenLinksReadBackAsWritten() {
        val (drawn, picked) = twoShapes()
        val (split, child) = drawn.splittingSketch(picked.first, picked.second.toSet())
        val (extruded, prism) = split.adding(
            "prism",
            FeatureDefinition.Extrude(ProfileDefinition.Sketched(child), "5 mm", operation = Operation.NewBody),
        )
        val unlinked = assertNotNull(extruded.unlinking(prism, Link.Sketch(child), evaluate(extruded)))
        assertEquals(unlinked, DocumentFormat.decode(DocumentFormat.encode(Document.of(unlinked))).parts.single())
    }
}
