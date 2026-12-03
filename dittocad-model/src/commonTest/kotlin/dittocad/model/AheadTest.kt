package dittocad.model

import dittocad.code.kotlin.KotlinScripts
import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.Tasks
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.FeatureLink
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plan, evaluation gap 3: the chains of a part's steps that read nothing of each other are made side by side the first
 * time the part is evaluated, and the evaluation in order then computes none of them anew. What it makes is what an
 * evaluation on one processor makes, volume for volume and face for face in the same order, whichever chain is made
 * first.
 */
class AheadTest {
    /** The work given last made first, one piece after another: no order of the chains is the part's own. */
    private object Backwards : Tasks {
        override fun <T> all(work: List<() -> T>): List<T> = work.asReversed().map { it() }.asReversed()
    }

    /**
     * [plates] plates side by side, 30 apart along y, each a volume of its own with a hole through it and a pattern of
     * that hole, 4 holes a plate: plate k is feature 3k + 1, its hole 3k + 2 and its pattern 3k + 3.
     */
    private fun plates(plates: Int = 4): Part = (0 until plates).fold(Part(), ::withPlate)

    /** [part] with plate k, its hole and its pattern of that hole added. */
    private fun withPlate(part: Part, k: Int): Part {
        val plate = ExtrudeFeature(
            ProfileDefinition.Rectangle("34 mm", "20 mm"),
            "10 mm",
            origin = listOf("0 mm", "${k * 30} mm", "0 mm"),
        )
        val hole = ExtrudeFeature(
            ProfileDefinition.Circle("3 mm"),
            "30 mm",
            origin = listOf("5 mm", "${k * 30 + 10} mm", "-10 mm"),
            operation = Operation.Cut(),
        )
        val (holed, cut) = part.adding("plate ${k + 1}", plate).first.adding("hole ${k + 1}", hole)
        return holed.adding("holes ${k + 1}", PatternFeature(cut, Placement.Along(Axis.X, "8 mm"), "4", Operation.Cut())).first
    }

    /** A slot along y, 4 wide and 40 long from [from], cut through whatever it meets. */
    private fun slot(from: Int, extent: Extent = Extent.Distance) = ExtrudeFeature(
        ProfileDefinition.Rectangle("4 mm", "40 mm"),
        "30 mm",
        origin = listOf("15 mm", "$from mm", "-10 mm"),
        operation = Operation.Cut(),
        extent = extent,
    )

    /** Every volume of [evaluation] in its order, with its faces' names in theirs and its volume to the last bit. */
    private fun made(evaluation: Evaluation): List<Triple<String, List<String>, Double>> = evaluation.solids.map { (id, body) ->
        Triple(id.value, body.faces.map { it.name.value }, body.properties.volume)
    }

    private fun assertAsOnOneProcessor(part: Part, sideBySide: Evaluation) {
        val inOrder = Evaluator().evaluate(part)
        assertEquals(emptyList(), inOrder.problems)
        assertEquals(made(inOrder), made(sideBySide), "the same volumes, faces and order")
        assertEquals(inOrder.order, sideBySide.order)
        assertEquals(inOrder.outcomes, sideBySide.outcomes)
    }

    @Test
    fun chainsApartAreMadeAheadAndTheEvaluationInOrderComputesNoneAnew() {
        val part = plates()
        val evaluator = Evaluator(tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        assertEquals(part.features.size, evaluator.computedAhead, "each step made ahead once")
        assertEquals(0, evaluator.computations - evaluator.computedAhead, "steps the evaluation in order computed anew")
        assertAsOnOneProcessor(part, evaluation)
    }

    /** A 34 by 20 by 10 mm block's STEP file, the solid every plate of [importedPlates] is read from. */
    private val blockFile = StepExport.write(
        "block",
        listOf(StepSolid("block", Solids.box(Vec3(34.0, 20.0, 10.0), "block", Frame.WORLD).orThrow())),
        "",
    )

    /** [plates], each plate read from [blockFile] rather than made, moved to where the plate stands. */
    private fun importedPlates(): Part = plates().let { part ->
        part.features.filter { it.definition is ExtrudeFeature && (it.definition as ExtrudeFeature).operation == Operation.NewBody }
            .fold(part) { into, plate ->
                into.updating(plate.id) {
                    val origin = (plate.definition as ExtrudeFeature).origin
                    it.copy(definition = ImportedFeature("block.step", PackedText.of(blockFile), origin = origin))
                }
            }
    }

    @Test
    fun platesReadFromAFileAreMadeAheadTheFileReadOnce() {
        val part = importedPlates()
        val evaluator = Evaluator(tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        assertEquals(part.features.size, evaluator.computedAhead, "each step made ahead once")
        assertEquals(0, evaluator.computations - evaluator.computedAhead, "steps the evaluation in order computed anew")
        assertEquals(1, evaluator.filesRead, "the file read once, its solids lent to every chain")
        assertAsOnOneProcessor(part, evaluation)
    }

    @Test
    fun aLinkedCopyIsMadeAheadInItsSourcesChain() {
        // The fourth plate's hole (feature 11) again, as a linked copy made as it is, wider: listed last of all.
        val hole = FeatureId("F11")
        val part = plates().let { plates ->
            val wider = (plates.feature(hole).definition as ExtrudeFeature).copy(profile = ProfileDefinition.Circle("4 mm"))
            plates.adding("hole again", wider).let { (added, copy) -> added.updating(copy) { it.copy(link = FeatureLink(hole)) } }
        }
        val evaluator = Evaluator(tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        assertEquals(part.features.size, evaluator.computedAhead, "each step made ahead once, the copy among them")
        assertEquals(0, evaluator.computations - evaluator.computedAhead, "steps the evaluation in order computed anew")
        assertAsOnOneProcessor(part, evaluation)
    }

    @Test
    fun aCutThroughTwoChainsIsMadeWithBothOfThem() {
        // The slot runs from the middle of the first plate into the second: three chains become two.
        val part = plates().adding("slot", slot(10)).first
        val evaluator = Evaluator(tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        assertEquals(0, evaluator.computations - evaluator.computedAhead, "steps the evaluation in order computed anew")
        assertEquals(part.features.size + 1, evaluator.computedAhead, "each step made ahead once, the slot twice")
        assertAsOnOneProcessor(part, evaluation)
    }

    @Test
    fun aPartEvaluatedBeforeIsNotMadeAheadAgain() {
        val part = plates()
        val evaluator = Evaluator(tasks = Backwards)
        evaluator.evaluate(part)
        val (ahead, all) = evaluator.computedAhead to evaluator.computations
        val edited = part.updating(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "11 mm")) }
        assertAsOnOneProcessor(edited, evaluator.evaluate(edited))
        assertEquals(ahead, evaluator.computedAhead, "nothing made ahead for an edit")
        assertEquals(3, evaluator.computations - all, "the plate edited, its hole and its pattern")
    }

    /** [plates], every hole's radius read from the parameter r, [radius]. */
    private fun platesOfRadius(radius: String): Part = plates().withParameter("r", radius).let { part ->
        part.features.filter { (it.definition as? ExtrudeFeature)?.operation is Operation.Cut }.fold(part) { into, hole ->
            into.updating(hole.id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(profile = ProfileDefinition.Circle("r"))) }
        }
    }

    @Test
    fun anEditReachingSeveralChainsMakesThemAgainSideBySide() {
        val evaluator = Evaluator(tasks = Backwards)
        evaluator.evaluate(platesOfRadius("3 mm"))
        val (ahead, all) = evaluator.computedAhead to evaluator.computations
        val wider = platesOfRadius("2.5 mm")
        assertAsOnOneProcessor(wider, evaluator.evaluate(wider))
        assertEquals(8, evaluator.computedAhead - ahead, "every plate's hole and pattern made again ahead, no plate")
        assertEquals(8, evaluator.computations - all, "and the evaluation in order computes none of them anew")
    }

    /**
     * PERF-22: an edit of one of the chains makes that chain again and takes every other from what was made before, again
     * and again, whichever plate it edits: a chain alone has nothing to be made beside.
     */
    @Test
    fun anEditOfOneChainMakesThatChainAloneAndTakesTheOthersAsMade() {
        val part = plates()
        val evaluator = Evaluator(tasks = Backwards)
        evaluator.evaluate(part)
        listOf("F4" to "11 mm", "F4" to "12 mm", "F10" to "11 mm", "F1" to "13 mm").fold(part) { before, (plate, height) ->
            val edited = before.updating(FeatureId(plate)) { step ->
                step.copy(definition = (step.definition as ExtrudeFeature).copy(distance = height))
            }
            val all = evaluator.computations
            assertAsOnOneProcessor(edited, evaluator.evaluate(edited))
            assertEquals(3, evaluator.computations - all, "$plate $height: the plate, its hole and its pattern computed, no other")
            edited
        }
    }

    @Test
    fun anEditOfTwoPlatesMakesTheirChainsAgainAheadAndNoOther() {
        val part = plates()
        val evaluator = Evaluator(tasks = Backwards)
        evaluator.evaluate(part)
        val (ahead, all) = evaluator.computedAhead to evaluator.computations
        val taller = listOf(FeatureId("F1"), FeatureId("F7")).fold(part) { into, plate ->
            into.updating(plate) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "11 mm")) }
        }
        assertAsOnOneProcessor(taller, evaluator.evaluate(taller))
        assertEquals(6, evaluator.computedAhead - ahead, "the two plates, their holes and patterns made ahead")
        assertEquals(6, evaluator.computations - all, "and nothing computed anew in order")
        evaluator.evaluate(taller)
        assertEquals(6, evaluator.computations - all, "evaluated again unchanged, nothing is made")
    }

    @Test
    fun aCutThroughEverythingIsMadeWithEveryChainItRunsThrough() {
        val part = plates().adding("slot", slot(10, Extent.ThroughAll(Direction.BOTH))).first
        val evaluator = Evaluator(tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        assertEquals(0, evaluator.computations - evaluator.computedAhead, "steps the evaluation in order computed anew")
        // The slot, made after the holes of the plates it runs through, once again with them.
        assertEquals(part.features.size + 1, evaluator.computedAhead, "each step made ahead once, the slot twice")
        assertAsOnOneProcessor(part, evaluation)
    }

    @Test
    fun sketchedPocketsCutThroughEverythingAreMadeAheadEachWithItsPlate() {
        val part = sketchedPlates(tall = null)
        val evaluator = Evaluator(tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        // The evaluation in order solves the part's eight sketches itself, and computes no plate or pocket anew.
        assertEquals(8, evaluator.computations - evaluator.computedAhead, "sketches solved and steps computed in order")
        assertAsOnOneProcessor(part, evaluation)
    }

    @Test
    fun aVolumeThatReachesFurtherThanAChainsOwnIsRunThroughToo() {
        // The third plate stands three times as tall: every pocket made after it runs past its top, as in order.
        val part = sketchedPlates(tall = 2)
        val evaluator = Evaluator(tasks = Backwards)
        assertAsOnOneProcessor(part, evaluator.evaluate(part))
        assertTrue(evaluator.computedAhead > 0)
    }

    /** A script's block standing apart from every plate, at x = 100. */
    private val scriptBlock = CodeFeature(
        """val made by volume(box(10.mm, 10.mm, 10.mm))""",
        origin = listOf("100 mm", "0 mm", "0 mm"),
    )

    /** A cutting plane across the first plate alone, at y = 5, listed after every plate. */
    private val acrossTheFirst = ConstructionFeature(Datum.Plane(SketchPlane.XZ, listOf("0 mm", "5 mm", "0 mm")), Cutting())

    @Test
    fun aPartWithAScriptMakesItsOtherChainsAhead() {
        val part = plates().adding("script", scriptBlock).first
        val evaluator = Evaluator(scripts = KotlinScripts(), tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        assertEquals(part.features.size - 1, evaluator.computedAhead, "every plate's step made ahead once")
        assertEquals(1, evaluator.computations - evaluator.computedAhead, "the script alone left to the evaluation in order")
        assertEquals(made(Evaluator(scripts = KotlinScripts()).evaluate(part)), made(evaluation))
    }

    @Test
    fun aPartWithACuttingPlaneMakesItsChainsAheadAndThePlaneInOrder() {
        val part = plates().adding("across", acrossTheFirst).first
        val evaluator = Evaluator(tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        assertEquals(part.features.size - 1, evaluator.computedAhead, "every plate's step made ahead once")
        assertEquals(1, evaluator.computations - evaluator.computedAhead, "the cutting plane alone left to the evaluation in order")
        assertAsOnOneProcessor(part, evaluation)
    }

    @Test
    fun whatIsListedAfterACuttingPlaneIsLeftToTheOrder() {
        // A fifth plate, its hole and its pattern after the plane: the plane may cut whatever it meets, so the steps after it wait for it.
        val part = withPlate(plates().adding("across", acrossTheFirst).first, 4)
        val evaluator = Evaluator(tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        assertEquals(4, evaluator.computations - evaluator.computedAhead, "the plane and the three steps after it")
        assertAsOnOneProcessor(part, evaluation)
    }

    /** [count] elements, each a plate of its own with a hole through it and a pattern of that hole, 30 apart along y. */
    private fun elements(count: Int = 4): Part = (0 until count).fold(Part()) { part, k ->
        val (with, element) = part.addingElement("bracket ${k + 1}")
        val plate = ExtrudeFeature(ProfileDefinition.Rectangle("34 mm", "20 mm"), "10 mm", origin = listOf("0 mm", "${k * 30} mm", "0 mm"))
        val hole = ExtrudeFeature(
            ProfileDefinition.Circle("3 mm"),
            "30 mm",
            origin = listOf("5 mm", "${k * 30 + 10} mm", "-10 mm"),
            operation = Operation.Cut(),
        )
        val (holed, cut) = with.adding("plate", plate, element = element).first.adding("hole", hole, element = element)
        holed.adding("holes", PatternFeature(cut, Placement.Along(Axis.X, "8 mm"), "4", Operation.Cut()), element = element).first
    }

    @Test
    fun elementsAreMadeAheadEachOnItsOwn() {
        val part = elements()
        val evaluator = Evaluator(tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        assertEquals(part.features.size, evaluator.computedAhead, "each step made ahead once")
        assertEquals(0, evaluator.computations - evaluator.computedAhead, "steps the evaluation in order computed anew")
        assertAsOnOneProcessor(part, evaluation)
    }

    @Test
    fun aStepOfThePartItselfIsLeftToTheEvaluationInOrder() {
        val part = elements().adding("slot", slot(10)).first
        val evaluator = Evaluator(tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        assertEquals(1, evaluator.computations - evaluator.computedAhead, "the slot alone")
        assertAsOnOneProcessor(part, evaluation)
    }

    @Test
    fun elementsMovedAndElementsWithinThemAreMadeAheadToo() {
        // Each bracket is moved along x, and holds an element of its own with one more hole.
        val part = elements().let { made ->
            made.elements.fold(made) { part, bracket ->
                val (with, inner) = part.addingElement("more of ${bracket.name}", parent = bracket.id)
                val at = made.elements.indexOf(bracket)
                val hole = ExtrudeFeature(
                    ProfileDefinition.Circle("2 mm"),
                    "30 mm",
                    origin = listOf("17 mm", "${at * 30 + 4} mm", "-10 mm"),
                    operation = Operation.Cut(),
                )
                with.adding("one more", hole, element = inner).first
                    .let {
                        it.copy(
                            elements = it.elements.map { e ->
                                if (e.id ==
                                    bracket.id
                                ) {
                                    e.copy(location = listOf("${at * 50} mm", "0 mm", "0 mm"))
                                } else {
                                    e
                                }
                            },
                        )
                    }
            }
        }
        val evaluator = Evaluator(tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        assertEquals(part.features.size, evaluator.computedAhead, "each step made ahead once")
        assertAsOnOneProcessor(part, evaluation)
        assertEquals(0, evaluator.computations - evaluator.computedAhead, "steps the evaluation in order computed anew")
    }

    /** A closed sketch of lines through [corners] in turn. */
    private fun outline(vararg corners: Pair<Double, Double>): SketchDefinition {
        val points = corners.mapIndexed { i, (x, y) -> SketchPoint(SketchPointId("P${i + 1}"), x, y) }
        val curves = points.indices.map { i ->
            SketchCurve.Line(SketchCurveId("C${points.size + i + 1}"), points[i].id, points[(i + 1) % points.size].id)
        }
        return SketchDefinition(points = points, curves = curves, nextId = 2 * points.size + 1)
    }

    /**
     * Four plates side by side, 60 apart along x, each drawn as a sketch and extruded 10 mm, the one at [tall] 30 mm,
     * with a sketch on its top face cut down through everything, as the window cuts a sketch.
     */
    private fun sketchedPlates(tall: Int?): Part = (0 until 4).fold(Part()) { part, k ->
        val rectangle = outline(0.0 to 0.0, 40.0 to 0.0, 40.0 to 30.0, 0.0 to 30.0).copy(origin = listOf("${k * 60} mm", "0 mm", "0 mm"))
        val (drawn, base) = part.adding("base ${k + 1}", SketchFeature(rectangle))
        val (made, plate) = drawn.adding(
            "plate ${k + 1}",
            ExtrudeFeature(
                ProfileDefinition.Sketched(base),
                if (k ==
                    tall
                ) {
                    "30 mm"
                } else {
                    "10 mm"
                },
            ),
        )
        val square = outline(5.0 to 5.0, 15.0 to 5.0, 15.0 to 15.0, 5.0 to 15.0).copy(face = FaceReference("${plate.value}.top"))
        val (sketched, pocket) = made.adding("pocket sketch ${k + 1}", SketchFeature(square))
        val cut = ExtrudeFeature(
            ProfileDefinition.Sketched(pocket),
            "-5 mm",
            operation = Operation.Cut(),
            extent = Extent.ThroughAll(Direction.AGAINST),
        )
        sketched.adding("pocket ${k + 1}", cut).first
    }
}
