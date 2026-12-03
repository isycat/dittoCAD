package dittocad.model

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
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
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Reach
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.linkTo
import kotlin.math.sign
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Owner report 276, for what an edit costs before anything is computed: an evaluation looks again only at what the edit
 * could have changed. The order the steps go in is kept while nothing that decides it is another, a result met with
 * the volumes as it last met them is held against none of them again, and a sketch is shown where it was while it and
 * its plane stand. Counted, never timed: on a part of 1,000 elements this was most of what every edit cost.
 */
class UnchangedWorkTest {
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
     * [count] brackets side by side, 60 apart along x, each a sketch, the plate extruded from it, a sketch on the plate's
     * top face, a cut of that sketch through everything and a chamfer of the whole plate, as they are made in the
     * window: bracket k's are elements 5k + 1 to 5k + 5.
     */
    private fun brackets(count: Int): Part = (0 until count).fold(Part()) { part, k ->
        val (drawn, base) = part.adding("base ${k + 1}", SketchFeature(rectangle.copy(origin = listOf("${k * 60} mm", "0 mm", "0 mm"))))
        val (made, plate) = drawn.adding("plate ${k + 1}", ExtrudeFeature(ProfileDefinition.Sketched(base), "10 mm"))
        val on = square.copy(faceLink = linkTo(BodyId(plate.value), FaceName("${plate.value}.top")))
        val (sketched, pocket) = made.adding("pocket sketch ${k + 1}", SketchFeature(on))
        val cut = ExtrudeFeature(
            ProfileDefinition.Sketched(pocket),
            "-5 mm",
            operation = Operation.Cut(),
            extent = Extent.ThroughAll(Direction.AGAINST),
        )
        val (pocketed, _) = sketched.adding("pocket ${k + 1}", cut)
        val chamfer = BlendFeature(emptyList(), "0.5 mm", BlendShape.CHAMFER, bodies = listOf(BodyId(plate.value)))
        pocketed.adding("chamfer ${k + 1}", chamfer).first
    }

    /** What one evaluation did: elements and sketches computed, sketches drawn, orders worked out, results held against the volumes. */
    private data class Work(val computed: Int, val drawn: Int, val orders: Int, val checked: Int) {
        operator fun minus(by: Work) = Work(computed - by.computed, drawn - by.drawn, orders - by.orders, checked - by.checked)
    }

    private fun Evaluator.work(part: Part): Work {
        val before = Work(computations, sketchesDrawn, ordersWorked, resultsChecked)
        assertEquals(emptyList(), evaluate(part).problems)
        return Work(computations, sketchesDrawn, ordersWorked, resultsChecked) - before
    }

    private fun Part.changing(id: Int, change: (Feature) -> Feature): Part = updating(FeatureId("F$id"), change)

    private fun Part.extrusion(id: Int, change: (ExtrudeFeature) -> ExtrudeFeature): Part =
        changing(id) { it.copy(definition = change(it.definition as ExtrudeFeature)) }

    private fun volumes(evaluator: Evaluator, part: Part) = evaluator.evaluate(part).solids.mapValues { it.value.properties.volume }

    @Test
    fun anEvaluationThatChangesNothingLooksAtNothingAgain() {
        val part = brackets(BRACKETS)
        val evaluator = Evaluator()
        assertEquals(Work(computed = 5 * BRACKETS, drawn = 2 * BRACKETS, orders = 1, checked = 0), evaluator.work(part))
        assertEquals(Work(0, 0, 0, 0), evaluator.work(part.withParameter("unread", "1 mm")), "a value nothing reads")
        assertEquals(Work(0, 0, 0, 0), evaluator.work(part), "and the same part again")
    }

    @Test
    fun aSizeChangedKeepsTheOrderAndHoldsNoResultAgainstEveryVolume() {
        val part = brackets(BRACKETS)
        val evaluator = Evaluator()
        val order = evaluator.evaluate(part).order
        val last = 5 * BRACKETS
        assertEquals(FeatureId("F$last"), order.last())
        val wider = part.changing(last) { it.copy(definition = (it.definition as BlendFeature).copy(size = "1 mm")) }
        assertEquals(Work(computed = 1, drawn = 0, orders = 0, checked = 0), evaluator.work(wider), "the last chamfer wider")
        // The first plate thicker: itself, the cut into it and its chamfer; the sketch on its top is drawn where that went.
        // Every other cut and chamfer comes after it, and each is held against the plate that changed and no other.
        assertEquals(FeatureId("F2"), order.first())
        val thicker = wider.extrusion(2) { it.copy(distance = "12 mm") }
        assertEquals(Work(computed = 3, drawn = 1, orders = 0, checked = 0), evaluator.work(thicker), "the first plate thicker")
        assertEquals(volumes(Evaluator(), thicker), volumes(evaluator, thicker), "as a fresh evaluation makes it")
        // Undone: the cut and the chamfer it had before are brought back, each held against every volume once.
        assertEquals(Work(computed = 0, drawn = 1, orders = 0, checked = 2), evaluator.work(wider), "and as it was")
        // A block set down beside them all: every cut runs through everything, and none reaches further for it.
        val beside = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm", origin = listOf("0 mm", "50 mm", "2 mm"))
        val more = wider.adding("beside", beside).first
        assertEquals(Work(computed = 1, drawn = 0, orders = 1, checked = 0), evaluator.work(more), "a block beside them")
        assertEquals(volumes(Evaluator(), more), volumes(evaluator, more), "as a fresh evaluation makes it")
    }

    @Test
    fun aKeptCutIsToldOfTheVolumeItMetAloneNotOfEveryVolumeThere() {
        val told = listOf(10, 20).map { count ->
            val part = brackets(count)
            val evaluator = Evaluator()
            evaluator.evaluate(part)
            val before = evaluator.targetsTold
            evaluator.evaluate(part.changing(5 * count) { it.copy(definition = (it.definition as BlendFeature).copy(size = "1 mm")) })
            evaluator.targetsTold - before
        }
        // Each cut runs through everything and meets its own plate alone; once it was told of every plate there.
        assertEquals(listOf(10, 20), told, "a decision a cut, not one for every volume")
    }

    @Test
    fun aRenameComputesNothingAndWhatFailsNamesTheVolumeAsItIsNowCalled() {
        val part = brackets(BRACKETS)
        val evaluator = Evaluator()
        evaluator.evaluate(part)
        assertEquals(Work(0, 0, 0, 0), evaluator.work(part.changing(2) { it.copy(name = "base plate") }), "a plate renamed")
        // A cut set to act on the first plate alone, the plate suppressed: what the cut says names it.
        val listed = Operation.Cut(TargetScope(TargetMode.LISTED, include = listOf(BodyId("F2"))))
        val (cutting, cut) = part.adding("slot", ExtrudeFeature(ProfileDefinition.Circle("2 mm"), "30 mm", operation = listed))
        val gone = cutting.changing(2) { it.copy(suppressed = true) }
        val said = { edited: Part -> "${evaluator.evaluate(edited).problems.single { it.feature == cut }.said}" }
        assertEquals("\"plate 1\" is not there for it to act on", said(gone))
        assertEquals("\"base plate\" is not there for it to act on", said(gone.changing(2) { it.copy(name = "base plate") }))
    }

    @Test
    fun aReorderOrARemovalHoldsAgainstTheVolumesOnlyTheResultsWhoseVolumesItChanged() {
        // On a part twice as large the same edit holds as many results again: the rest are held against what changed.
        val checked = listOf(10, 20).map { count ->
            val part = brackets(count)
            val evaluator = Evaluator()
            evaluator.evaluate(part)
            listOf(
                part.changing(2) { it.copy(priority = 1) },
                part.copy(features = part.features.filterNot { it.id == FeatureId("F5") }),
            ).map { edited ->
                evaluator.evaluate(part)
                val before = evaluator.resultsChecked
                assertEquals(volumes(Evaluator(), edited), volumes(evaluator, edited), "as a fresh evaluation makes it")
                evaluator.resultsChecked - before
            }
        }
        assertEquals(checked[0], checked[1], "the first plate given a later place, a chamfer taken away: $checked")
    }

    /** Random reorders and removals, each evaluated on from the last, make at every step what an evaluation from nothing makes. */
    @Test
    fun anyRunOfReordersAndRemovalsMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED + 1)
        val evaluator = Evaluator()
        val start = brackets(4)
        (1..EDITS).fold(start) { before, step ->
            val ids = before.features.map { it.id }
            val part = when (random.nextInt(4)) {
                0 -> before.changing(ids.random(random).value.drop(1).toInt()) { it.copy(priority = random.nextInt(5) - 2) }
                1 -> before.copy(features = before.features.filterNot { it.id == ids.random(random) })
                2 -> start.copy(features = start.features.filter { it.id in ids || random.nextBoolean() })
                else -> before.copy(features = before.features.map { it.copy(priority = random.nextInt(3) - 1) })
            }
            val evaluated = evaluator.evaluate(part)
            val fresh = Evaluator().evaluate(part)
            assertEquals(fresh.order, evaluated.order, "the order after edit $step")
            val said = { evaluation: Evaluation -> evaluation.problems.map { "${it.feature}: ${it.said}" } }
            assertEquals(said(fresh), said(evaluated), "the problems after edit $step")
            assertEquals(
                fresh.solids.mapValues { it.value.properties.volume },
                evaluated.solids.mapValues { it.value.properties.volume },
                "the volumes after edit $step",
            )
            assertEquals(fresh.solids.mapValues { it.value.faces.size }, evaluated.solids.mapValues { it.value.faces.size }, "faces, $step")
            assertEquals(fresh.outcomes.mapValues { it.value::class }, evaluated.outcomes.mapValues { it.value::class }, "outcomes, $step")
            part
        }
    }

    @Test
    fun anEditWritesOutOnlyTheKeysOfWhatItChanges() {
        val part = brackets(BRACKETS)
        val evaluator = Evaluator()
        fun keys(edited: Part): Int {
            val before = evaluator.keysBuilt
            evaluator.evaluate(edited)
            return evaluator.keysBuilt - before
        }
        assertEquals(5 * BRACKETS, keys(part), "every sketch and step the first time")
        assertEquals(0, keys(part.withParameter("unread", "1 mm")), "a value nothing reads")
        val wider = part.changing(5 * BRACKETS) { it.copy(definition = (it.definition as BlendFeature).copy(size = "1 mm")) }
        assertEquals(1, keys(wider), "a chamfer wider: its own")
        // The sketch on the plate's top is the sketch it was; the cut that sweeps it does so on another plane.
        val thicker = wider.extrusion(2) { it.copy(distance = "12 mm") }
        assertEquals(2, keys(thicker), "a plate thicker: its own and its cut's")
        val pocket = (part.feature(FeatureId("F3")).definition as SketchFeature).sketch
        val right = pocket.copy(points = pocket.points.map { it.copy(x = it.x + 1) })
        val moved = thicker.changing(3) { it.copy(definition = SketchFeature(right)) }
        assertEquals(2, keys(moved), "a sketch's point: the sketch's and its cut's")
        // A name decides only what is said, and nothing here says anything.
        assertEquals(0, keys(moved.changing(2) { it.copy(name = "base plate") }), "a plate's name: none")
    }

    /** A run of edits of every kind, each evaluated on from the last, makes at every step what an evaluation from nothing makes. */
    @Test
    fun anyRunOfEditsMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val sizes = listOf("8 mm", "10 mm", "12 mm", "15 mm")
        (1..EDITS).fold(brackets(3)) { before, step ->
            val bracket = random.nextInt(3)
            val part = when (random.nextInt(EDIT_KINDS)) {
                0 -> before.extrusion(5 * bracket + 2) { it.copy(distance = sizes.random(random)) }
                1 -> before.changing(5 * bracket + 5) {
                    it.copy(definition = (it.definition as BlendFeature).copy(size = "${1 + random.nextInt(3)} mm"))
                }
                2 -> before.changing(5 * bracket + 3) { feature ->
                    val sketch = (feature.definition as SketchFeature).sketch
                    val by = random.nextInt(3).toDouble()
                    feature.copy(definition = SketchFeature(sketch.copy(points = square.points.map { it.copy(x = it.x + by) })))
                }
                3 -> before.changing(5 * bracket + 4 + random.nextInt(2)) { it.copy(suppressed = !it.suppressed) }
                4 -> before.changing(5 * bracket + 4 + random.nextInt(2)) { it.copy(priority = random.nextInt(3) - 1) }
                5 -> before.extrusion(5 * bracket + 4) {
                    it.copy(extent = if (it.extent == Extent.Distance) Extent.ThroughAll(Direction.AGAINST) else Extent.Distance)
                }
                6 -> before.adding(
                    "block $step",
                    ExtrudeFeature(
                        ProfileDefinition.Rectangle("10 mm", "10 mm"),
                        sizes.random(random),
                        origin = listOf(random.nextInt(4) * 30, random.nextInt(3) * 20, random.nextInt(3) * 10 - 10).map { "$it mm" },
                        operation = listOf(Operation.NewBody, Operation.Add(), Operation.Cut()).random(random),
                    ),
                ).first
                else -> before.copy(features = before.features.filter { it.id.value.drop(1).toInt() <= 15 || random.nextBoolean() })
            }
            val evaluated = evaluator.evaluate(part)
            val fresh = Evaluator().evaluate(part)
            assertEquals(fresh.order, evaluated.order, "the order after edit $step")
            val said = { evaluation: Evaluation -> evaluation.problems.map { "${it.feature}: ${it.said}" } }
            assertEquals(said(fresh), said(evaluated), "the problems after edit $step")
            assertEquals(
                fresh.solids.mapValues { it.value.properties.volume },
                evaluated.solids.mapValues { it.value.properties.volume },
                "the volumes after edit $step",
            )
            assertEquals(fresh.outcomes.mapValues { it.value::class }, evaluated.outcomes.mapValues { it.value::class }, "outcomes, $step")
            part
        }
    }

    @Test
    fun theBoxAllVolumesLieInIsKeptAsTheyComeAndGo() {
        val bodies = Evaluator().evaluate(brackets(BRACKETS)).solids.values.toList()
        val random = Random(SEED)
        val reach = Reach()
        val there = ArrayList<Volume>()
        repeat(REACH_STEPS) {
            if (there.isEmpty() || random.nextInt(3) > 0) {
                Volume.of(bodies.random(random)).let {
                    there += it
                    reach.add(it)
                }
            } else {
                there.removeAt(random.nextInt(there.size)).let(reach::remove)
            }
            assertEquals(there.map { it.bounds }.reduceOrNull(Aabb::union), reach.box { there }, "after $it steps, ${there.size} there")
        }
    }

    /**
     * A volume coming into a scope has its box measured only when the box of them all is asked for: a file's volume is
     * measured edge by edge, each B-spline edge's extremes sought along it, and an assembly's placed copies of one part
     * each anew. Opening MiniSB measured them all on the engine's thread, though most scopes never ask.
     */
    @Test
    fun aVolumeComingIntoAScopeIsMeasuredOnlyWhenTheBoxIsAsked() {
        val curve = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 0.25, 0.5, 0.75, 1.0, 1.0, 1.0),
            listOf(0.0 to 0.0, 4.0 to -2.0, 8.0 to 1.0, 6.0 to 6.0, 1.0 to 5.0, 0.0 to 0.0).map { (x, y) -> Vec3(x, y, 0.0) },
        )
        val corner = Vertex(curve.point(curve.from))
        val rim = Edge(curve, curve.from, curve.to, corner, corner)
        val sheet = Body(listOf(Face(Plane(Frame.WORLD), true, listOf(Loop(listOf(Coedge(rim, true)))), FaceName("sheet"))))
        val reach = Reach()
        val before = curve.evaluations
        val volume = Volume.of(sheet)
        reach.add(volume)
        assertEquals(0L, curve.evaluations - before, "the volume measured as it came")
        assertEquals(sheet.bounds, reach.box { listOf(volume) })
        reach.remove(volume)
        assertEquals(null, reach.box { emptyList() })
    }

    @Test
    fun whatDecidesTheOrderWorksItOutAgainAndWhatDoesNotKeepsIt() {
        val start = brackets(BRACKETS)
        val evaluator = Evaluator()
        val first = evaluator.evaluate(start)
        val (grouped, group) = start.addingElement("group")
        val pocket = (start.feature(FeatureId("F3")).definition as SketchFeature).sketch
        val edits: List<Triple<String, Int, (Part) -> Part>> = listOf(
            Triple("a size", 0) { part -> part.extrusion(2) { it.copy(distance = "14 mm") } },
            Triple("a name", 0) { part -> part.changing(4) { it.copy(name = "slot") } },
            Triple("a sketch's point", 0) { part ->
                val moved = pocket.copy(points = pocket.points.map { it.copy(x = it.x + 1) })
                part.changing(3) { it.copy(definition = SketchFeature(moved)) }
            },
            Triple("a priority", 1) { part -> part.changing(9) { it.copy(priority = -1) } },
            Triple("what it does", 1) { part -> part.extrusion(9) { it.copy(operation = Operation.Intersect()) } },
            Triple("an element set aside", 1) { part -> part.changing(10) { it.copy(suppressed = true) } },
            Triple("the face a sketch is on", 1) { part ->
                val onFirst = pocket.copy(faceLink = linkTo(BodyId("F2"), FaceName("F2.top")))
                part.changing(8) { it.copy(definition = SketchFeature(onFirst)) }
            },
            Triple("an element made", 1) { part -> part.adding("post", ExtrudeFeature(ProfileDefinition.Circle("3 mm"), "30 mm")).first },
            // A group is a level of its own: its order and the part's are both worked out.
            Triple("a group made, a plate and all of it put in", 2) { part ->
                (11..15).fold(part.copy(elements = grouped.elements)) { moved, id -> moved.changing(id) { it.copy(element = group) } }
            },
        )
        edits.fold(start to first) { (before, last), (what, orders, edit) ->
            val part = edit(before)
            val worked = evaluator.ordersWorked
            val evaluated = evaluator.evaluate(part)
            assertEquals(orders, evaluator.ordersWorked - worked, "orders worked out for $what")
            val fresh = Evaluator().evaluate(part)
            assertEquals(fresh.order, evaluated.order, "the order after $what")
            // The part's own order is handed on, the very same one while it stands, so what reads it reads it once.
            assertEquals(fresh.orders[null]?.steps, evaluated.orders[null]?.steps, "the part's order handed on after $what")
            assertEquals(orders == 0, evaluated.orders[null] === last.orders[null], "the same order handed on after $what")
            assertEquals(fresh.problems.map { "${it.feature}: ${it.said}" }, evaluated.problems.map { "${it.feature}: ${it.said}" }, what)
            assertEquals(volumes(Evaluator(), part), evaluated.solids.mapValues { it.value.properties.volume }, "the volumes after $what")
            part to evaluated
        }
    }

    @Test
    fun idsGoInTheOrderOfTheirNumbersThenTheirNames() {
        fun number(id: String) = id.drop(1).toIntOrNull() ?: Int.MAX_VALUE
        val elements = compareBy<FeatureId>({ number(it.value) }, { it.value })
        val volumes = compareBy<BodyId>({ number(it.value.substringBefore('/')) }, { it.value.substringBefore('/') }, { it.value })
        val ids = listOf(
            "F1", "F2", "F9", "F10", "F01", "F100", "G2", "F", "", "Fx", "F+3", "F-1", "F1x", "F12345678", "F123456789", "F1234567890",
            "F99999999999", "F1/a", "F1/b", "F1/a/b", "F10/a", "F2/", "/a", "F/a", "Fx/a", "G1/a",
        )
        ids.forEach { a ->
            ids.forEach { b ->
                assertEquals(elements.compare(FeatureId(a), FeatureId(b)).sign, FeatureId(a).compareTo(FeatureId(b)).sign, "elements $a $b")
                assertEquals(volumes.compare(BodyId(a), BodyId(b)).sign, BodyId(a).compareTo(BodyId(b)).sign, "volumes $a $b")
            }
        }
    }

    private companion object {
        const val BRACKETS = 4
        const val SEED = 276
        const val EDITS = 60
        const val EDIT_KINDS = 8
        const val REACH_STEPS = 200
    }
}
