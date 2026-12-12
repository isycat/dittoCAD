package dittocad.model

import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Document
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.extrudingFace
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.linkTo
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Change isolation within a part (PERF-29): an edit of one step goes through that step and those after it in the order,
 * never again through those before it, which the evaluation before made as they are made now. What it makes is what an
 * evaluation from nothing makes. Counted, never timed.
 */
class EditedStepOnTest {
    private fun block(height: String, at: Int) = ExtrudeFeature(
        ProfileDefinition.Rectangle("20 mm", "20 mm"),
        height,
        origin = listOf("${(at % ROW) * 30} mm", "${(at / ROW) * 30} mm", "0 mm"),
    )

    /** [count] blocks side by side, apart from each other, each a volume of its own. */
    private fun blocks(count: Int): Part =
        (0 until count).fold(Part()) { part, i -> part.adding("block ${i + 1}", block("10 mm", i)).first }

    private fun outline(vararg corners: Pair<Double, Double>): SketchDefinition {
        val points = corners.mapIndexed { i, (x, y) -> SketchPoint(SketchPointId("P${i + 1}"), x, y) }
        val curves = points.indices.map { i ->
            SketchCurve.Line(SketchCurveId("C${points.size + i + 1}"), points[i].id, points[(i + 1) % points.size].id)
        }
        return SketchDefinition(points = points, curves = curves, nextId = 2 * points.size + 1)
    }

    /**
     * [count] brackets side by side, each a sketch, a plate extruded from it, a sketch on the plate's top, a cut of that
     * sketch through everything and a chamfer of the plate: bracket k's are features 5k + 1 to 5k + 5.
     */
    private fun brackets(count: Int): Part = (0 until count).fold(Part()) { part, k ->
        val rectangle = outline(0.0 to 0.0, 40.0 to 0.0, 40.0 to 30.0, 0.0 to 30.0)
        val (drawn, base) = part.adding("base ${k + 1}", SketchFeature(rectangle.copy(origin = listOf("${k * 60} mm", "0 mm", "0 mm"))))
        val (made, plate) = drawn.adding("plate ${k + 1}", ExtrudeFeature(ProfileDefinition.Sketched(base), "10 mm"))
        val square = outline(5.0 to 5.0, 15.0 to 5.0, 15.0 to 15.0, 5.0 to 15.0)
        val on = square.copy(faceLink = linkTo(BodyId(plate.value), FaceName("${plate.value}.top")))
        val (sketched, pocket) = made.adding("pocket sketch ${k + 1}", SketchFeature(on))
        val cut =
            ExtrudeFeature(
                ProfileDefinition.Sketched(pocket),
                "-5 mm",
                operation = Operation.Cut(),
                extent = Extent.ThroughAll(Direction.AGAINST),
            )
        val (pocketed, _) = sketched.adding("pocket ${k + 1}", cut)
        pocketed.adding(
            "chamfer ${k + 1}",
            BlendFeature(emptyList(), "0.5 mm", BlendShape.CHAMFER, bodies = listOf(BodyId(plate.value))),
        ).first
    }

    private fun Part.height(id: FeatureId, height: String): Part =
        updating(id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = height)) }

    /** The steps [evaluator] goes through evaluating [part]. */
    private fun Evaluator.stepsOf(part: Part): Int {
        val before = stepsTaken
        assertEquals(emptyList(), evaluate(part).problems)
        return stepsTaken - before
    }

    @Test
    fun anEditOfTheLastOfManyBlocksGoesThroughThatStepAlone() {
        val steps = listOf(FEW, MANY).map { count ->
            val evaluator = Evaluator()
            val last = FeatureId("F$count")
            val part = blocks(count)
            evaluator.evaluate(part)
            // The first edit of a step goes through every step once more, and keeps what was made before it.
            evaluator.evaluate(part.height(last, "11 mm"))
            (2..EDITS).map { k ->
                val edited = part.height(last, "${10 + k} mm")
                evaluator.stepsOf(edited).also { assertSame(Evaluator().evaluate(edited), evaluator.evaluate(edited)) }
            }.distinct()
        }
        assertEquals(listOf(listOf(1), listOf(1)), steps, "the edited block's step alone, among $FEW blocks and among $MANY")
    }

    @Test
    fun anEditOfTheFirstOfManyBlocksGoesThroughThatStepAlone() {
        val steps = listOf(FEW, MANY).map { count ->
            val evaluator = Evaluator()
            val first = FeatureId("F1")
            val part = blocks(count)
            evaluator.evaluate(part)
            evaluator.evaluate(part.height(first, "11 mm"))
            (2..EDITS).map { k ->
                val edited = part.height(first, "${10 + k} mm")
                evaluator.stepsOf(edited).also { assertSame(Evaluator().evaluate(edited), evaluator.evaluate(edited)) }
            }.drop(1).distinct()
        }
        // The first edit again goes through every step after it once more; from then on nothing after it reads what it makes.
        assertEquals(listOf(listOf(1), listOf(1)), steps, "the edited block's step alone, among $FEW blocks and among $MANY")
    }

    /**
     * An edit of a plate, of the cut through it and of the sketch on the plate's top the cut is drawn from, among
     * brackets: the first edit of a step goes through it and every step after it, the next notes what each reads; from
     * then on the edited step, or the cut made from the sketch, and those reading what it changed alone, the cut and the
     * chamfer of the plate edited, though the chamfer changes after them both what they read. Among 4 brackets as among 40.
     */
    @Test
    fun anEditGoesThroughTheEditedStepAndThoseReadingWhatItChanged() {
        val edits = listOf<Triple<String, Int, (Part, Int) -> Part>>(
            Triple("F7", 3) { part, k -> part.height(FeatureId("F7"), "${10 + k} mm") },
            Triple("F9", 2) { part, k -> part.height(FeatureId("F9"), "-${5 + k} mm") },
            Triple("F8", 2) { part, k -> part.pointAt(FeatureId("F8"), 15.0 + k) },
        )
        for ((edited, reading, edit) in edits) {
            val steps = listOf(BRACKETS, MANY_BRACKETS).map { count ->
                val part = brackets(count)
                val evaluator = Evaluator()
                evaluator.evaluate(part)
                (1..EDITS + 1).map { k ->
                    val changed = edit(part, k)
                    evaluator.stepsOf(changed).also { assertSame(Evaluator().evaluate(changed), evaluator.evaluate(changed)) }
                }.drop(2).distinct()
            }
            assertEquals(List(2) { listOf(reading) }, steps, "$edited: the step and those reading what it changed alone")
        }
    }

    /**
     * A block with [LINKED] volumes extruded from its sides, and [count] blocks apart from them: the linked volumes just
     * after the block where [first], else after all the other blocks.
     */
    private fun linkedAmong(count: Int, first: Boolean): Part {
        val block = Part().adding("block", block("10 mm", 0)).first
        val linked = { part: Part ->
            (0 until LINKED).fold(part) { on, side -> on.extrudingFace(linkTo(BodyId("F1"), FaceName("F1.side$side")), "5 mm").first }
        }
        val apart = { part: Part -> (1..count).fold(part) { on, i -> on.adding("block ${i + 1}", block("10 mm", i + ROW)).first } }
        return if (first) apart(linked(block)) else linked(apart(block))
    }

    @Test
    fun anEditOfAVolumeOthersLinkToGoesThroughItAndThoseLinkedAlone() {
        for (first in listOf(true, false)) {
            val steps = listOf(FEW, MANY).map { count ->
                val evaluator = Evaluator()
                val block = FeatureId("F1")
                val part = linkedAmong(count, first)
                evaluator.evaluate(part)
                evaluator.evaluate(part.height(block, "11 mm"))
                (2..EDITS).map { k ->
                    val edited = part.height(block, "${10 + k} mm")
                    evaluator.stepsOf(edited).also { assertSame(Evaluator().evaluate(edited), evaluator.evaluate(edited)) }
                }.drop(1).distinct()
            }
            // The first edit again goes through every step after it once more, noting what each reads.
            val where = if (first) "just after it" else "after the rest"
            assertEquals(listOf(listOf(1 + LINKED), listOf(1 + LINKED)), steps, "the block and the volumes linked to it $where alone")
        }
    }

    /**
     * [linkedAmong]'s block and the volumes linked to it, with a cut through the block just after them where [first],
     * else after all the other blocks: the cut looks past every volume it does not reach, and where [throughAll], reads how
     * far all of them reach.
     */
    private fun cutAmong(count: Int, first: Boolean, throughAll: Boolean = false): Part {
        val cut = ExtrudeFeature(
            ProfileDefinition.Rectangle("6 mm", "6 mm"),
            "-40 mm",
            operation = Operation.Cut(),
            origin = listOf("7 mm", "7 mm", "30 mm"),
            extent = if (throughAll) Extent.ThroughAll(Direction.AGAINST) else Extent.Distance,
        )
        val block = Part().adding("block", block("10 mm", 0)).first
        val linked = (0 until LINKED).fold(block) { on, side ->
            on.extrudingFace(linkTo(BodyId("F1"), FaceName("F1.side$side")), "5 mm").first
        }
        val apart = { part: Part -> (1..count).fold(part) { on, i -> on.adding("block ${i + 1}", block("10 mm", i + ROW)).first } }
        return if (first) apart(linked.adding("cut", cut).first) else apart(linked).adding("cut", cut).first
    }

    @Test
    fun anEditOfAVolumeACutReachesGoesThroughItThoseLinkedAndTheCutAlone() = editsReachingACut(throughAll = false)

    @Test
    fun anEditOfAVolumeACutThroughAllReachesGoesThroughItThoseLinkedAndTheCutAlone() = editsReachingACut(throughAll = true)

    private fun editsReachingACut(throughAll: Boolean) {
        for (first in listOf(true, false)) {
            val steps = listOf(FEW, MANY).map { count ->
                val evaluator = Evaluator()
                val block = FeatureId("F1")
                val part = cutAmong(count, first, throughAll)
                evaluator.evaluate(part)
                evaluator.evaluate(part.height(block, "11 mm"))
                (2..EDITS).map { k ->
                    val edited = part.height(block, "${10 + k} mm")
                    evaluator.stepsOf(edited).also { assertSame(Evaluator().evaluate(edited), evaluator.evaluate(edited)) }
                }.drop(1).distinct()
            }
            val where = if (first) "just after them" else "after the rest"
            assertEquals(listOf(listOf(2 + LINKED), listOf(2 + LINKED)), steps, "the block, those linked and the cut $where alone")
        }
    }

    /**
     * [linkedAmong]'s part with a composite of two crossing bars just after the volumes linked to the block where [first],
     * else after all the rest, acting as [operation] where it stands at [at] (x and y, mm).
     */
    private fun compositeAmong(count: Int, first: Boolean, operation: Operation, at: Pair<Int, Int>): Part {
        val block = Part().adding("block", block("10 mm", 0)).first
        val linked = (0 until LINKED).fold(block) { on, side ->
            on.extrudingFace(linkTo(BodyId("F1"), FaceName("F1.side$side")), "5 mm").first
        }
        val apart = { part: Part -> (1..count).fold(part) { on, i -> on.adding("block ${i + 1}", block("10 mm", i + ROW)).first } }
        return if (first) apart(linked.withComposite(operation, at)) else apart(linked).withComposite(operation, at)
    }

    /** This part with a composite of two crossing bars added last, acting as [operation] where it stands at [at] (x and y, mm). */
    private fun Part.withComposite(operation: Operation, at: Pair<Int, Int>): Part {
        val bar = { width: Int, depth: Int ->
            ExtrudeFeature(
                ProfileDefinition.Rectangle("$width mm", "$depth mm"),
                "40 mm",
                origin = listOf("${at.first} mm", "${at.second} mm", "-10 mm"),
            )
        }
        val (holding, cross) = addingElement("cross")
        val built = holding.adding("bar", bar(4, 12), element = cross).first.adding("other bar", bar(12, 4), element = cross).first
        return built.copy(elements = built.elements.map { if (it.id == cross) it.copy(operation = operation) else it })
    }

    @Test
    fun anEditOfAVolumeBeforeACompositeApartGoesThroughItAndThoseLinkedAlone() {
        val cases = listOf(Operation.NewBody to (500 to 500), Operation.Cut() to (66 to 36))
        for ((operation, at) in cases) {
            for (first in listOf(true, false)) {
                val steps = listOf(FEW, MANY).map { count ->
                    val evaluator = Evaluator()
                    val block = FeatureId("F1")
                    val part = compositeAmong(count, first, operation, at)
                    evaluator.evaluate(part)
                    evaluator.evaluate(part.height(block, "11 mm"))
                    (2..EDITS).map { k ->
                        val edited = part.height(block, "${10 + k} mm")
                        evaluator.stepsOf(edited).also { assertSame(Evaluator().evaluate(edited), evaluator.evaluate(edited)) }
                    }.drop(1).distinct()
                }
                val where = if (first) "just after them" else "after the rest"
                assertEquals(
                    listOf(listOf(1 + LINKED), listOf(1 + LINKED)),
                    steps,
                    "$operation composite apart $where: block and linked alone",
                )
            }
        }
    }

    /** This part with a composite added last holding a volume extruded from face [face] of [body], around it. */
    private fun Part.withLinkedComposite(body: String, face: String): Part {
        val (holding, element) = addingElement("linked out")
        return holding.extrudingFace(linkTo(BodyId(body), FaceName("$body.$face")), "3 mm", element = element).first
    }

    @Test
    fun anEditOfAVolumeBeforeACompositeLinkedElsewhereGoesThroughItAndThoseLinkedAlone() {
        val steps = listOf(FEW, MANY).map { count ->
            val evaluator = Evaluator()
            val block = FeatureId("F1")
            val part = compositeAmong(
                count,
                first = false,
                Operation.NewBody,
                500 to 500,
            ).withLinkedComposite("F${1 + LINKED + count}", "side1")
            evaluator.evaluate(part)
            evaluator.evaluate(part.height(block, "11 mm"))
            (2..EDITS).map { k ->
                val edited = part.height(block, "${10 + k} mm")
                evaluator.stepsOf(edited).also { assertSame(Evaluator().evaluate(edited), evaluator.evaluate(edited)) }
            }.drop(1).distinct()
        }
        assertEquals(listOf(listOf(1 + LINKED), listOf(1 + LINKED)), steps, "a composite linked to a block apart stands")
    }

    /**
     * Random edits of a part with composites after the edited volumes: one cutting through the first block, one cutting
     * a block apart and one of volumes of its own. Each edit makes what an evaluation from nothing makes.
     */
    @Test
    fun anyRunOfEditsBeforeCompositesMakesWhatAFreshEvaluationMakes() = randomEdits(
        compositeAmong(LINKED_APART, first = true, Operation.Cut(), 8 to 4)
            .withComposite(Operation.Cut(), 66 to 36)
            .withComposite(Operation.NewBody, 500 to 500),
    )

    /**
     * Random edits of a part with composites holding volumes extruded from faces around them, the first block's and a
     * block apart's, after the edited volumes. Each edit makes what an evaluation from nothing makes.
     */
    @Test
    fun anyRunOfEditsBeforeCompositesLinkedOutMakesWhatAFreshEvaluationMakes() = randomEdits(
        compositeAmong(LINKED_APART, first = true, Operation.NewBody, 500 to 500)
            .withLinkedComposite("F1", "top")
            .withLinkedComposite("F${2 + LINKED}", "side2"),
    )

    /** Random heights of the extrusions of [start] not within an element, most of them of the one edited last, each against a fresh evaluation. */
    private fun randomEdits(start: Part) {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val extrusions = start.features.filter { it.element == null && it.definition is ExtrudeFeature }.map { it.id }
        var edited = extrusions.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(3) == 0) edited = extrusions.random(random)
            val part = before.height(edited, "${2 + random.nextInt(11)} mm")
            assertSame(Evaluator().evaluate(part), evaluator.evaluate(part))
            part
        }
    }

    /**
     * The first edit of a step after a part is evaluated whole, and the first of another step after it, go through the
     * steps edited since and those that read them alone (PERF-75): among 40 blocks as among 400.
     */
    @Test
    fun theFirstEditOfAStepAndOfAnotherAfterItGoThroughThoseEditedAndTheirReadersAlone() {
        for (first in listOf(true, false)) {
            val steps = listOf(FEW, MANY).map { count ->
                val evaluator = Evaluator()
                val part = linkedAmong(count, first)
                evaluator.evaluate(part)
                val block = part.height(FeatureId("F1"), "11 mm")
                val firstEdit = evaluator.stepsOf(block).also { assertSame(Evaluator().evaluate(block), evaluator.evaluate(block)) }
                val apart = FeatureId(if (first) "F${2 + LINKED}" else "F2")
                val other = block.height(apart, "13 mm")
                val otherEdit = evaluator.stepsOf(other).also { assertSame(Evaluator().evaluate(other), evaluator.evaluate(other)) }
                firstEdit to otherEdit
            }
            val where = if (first) "just after it" else "after the rest"
            assertEquals(List(2) { 1 + LINKED to 2 + LINKED }, steps, "linked $where: the block and those linked, then a block apart too")
        }
    }

    /** Random edits, most of them again of the step edited last, each evaluated on from the last: each makes what an evaluation from nothing does. */
    @Test
    fun anyRunOfEditsMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val start = brackets(BRACKETS)
        val extrusions = start.features.filter { it.definition is ExtrudeFeature }.map { it.id }
        var edited = extrusions.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(4) == 0) edited = extrusions.random(random)
            val definition = before.feature(edited).definition as ExtrudeFeature
            val sign = if (definition.distance.startsWith("-")) "-" else ""
            val part = before.height(edited, "$sign${4 + random.nextInt(8)} mm")
            assertSame(Evaluator().evaluate(part), evaluator.evaluate(part))
            part
        }
    }

    /**
     * Random edits of a part whose volumes read each other: a block, volumes extruded from its sides, one added onto its
     * top, blocks apart, a cut through the first block and a volume extruded from a far block's side. Each edit, most of
     * them again of the step edited last, makes what an evaluation from nothing makes.
     */
    @Test
    fun anyRunOfEditsOfVolumesOthersReadMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val linked = linkedAmong(LINKED_APART, first = true)
        val (added, _) = linked.extrudingFace(linkTo(BodyId("F1"), FaceName("F1.top")), "2 mm", Operation.Add())
        val cut =
            ExtrudeFeature(
                ProfileDefinition.Rectangle("6 mm", "6 mm"),
                "-4 mm",
                operation = Operation.Cut(),
                origin = listOf("7 mm", "7 mm", "12 mm"),
            )
        val (cutting, _) = added.adding("cut", cut)
        val far = FeatureId("F${2 + LINKED + LINKED_APART / 2}")
        val start = cutting.extrudingFace(linkTo(BodyId(far.value), FaceName("${far.value}.side1")), "3 mm").first
        val extrusions = start.features.filter { it.definition is ExtrudeFeature }.map { it.id }
        var edited = extrusions.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(3) == 0) edited = extrusions.random(random)
            val definition = before.feature(edited).definition as ExtrudeFeature
            val sign = if (definition.distance.startsWith("-")) "-" else ""
            val part = before.height(edited, "$sign${2 + random.nextInt(9)} mm")
            assertSame(Evaluator().evaluate(part), evaluator.evaluate(part))
            part
        }
    }

    /**
     * Random edits of a part with cuts that look past volumes: [cutAmong]'s through all, a shallow cut over every block
     * and a cut up through all, both after half of the blocks apart, so an edit grows a block made before them or after
     * them into a cut's box or out of it, and changes or keeps how far a cut through all runs.
     * Each edit makes what an evaluation from nothing makes.
     */
    @Test
    fun anyRunOfEditsOfVolumesCutsLookPastMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val shallow = ExtrudeFeature(
            ProfileDefinition.Rectangle("2000 mm", "2000 mm"),
            "-22 mm",
            operation = Operation.Cut(),
            origin = listOf("0 mm", "0 mm", "30 mm"),
        )
        // Up through all from under a block apart: how far it runs follows the tallest volume before it.
        val upward = ExtrudeFeature(
            ProfileDefinition.Rectangle("4 mm", "4 mm"),
            "5 mm",
            operation = Operation.Cut(),
            origin = listOf("68 mm", "38 mm", "-5 mm"),
            extent = Extent.ThroughAll(Direction.ALONG),
        )
        val start = cutAmong(LINKED_APART, first = true, throughAll = true).let { part ->
            val at = part.features.size - LINKED_APART / 2
            val (cut, _) = part.adding("shallow cut", shallow).first.adding("up through all", upward)
            // The two cuts moved to stand among the blocks apart: the order follows the features' order.
            cut.copy(features = cut.features.take(at) + cut.features.takeLast(2) + cut.features.drop(at).dropLast(2))
        }
        val extrusions = start.features.filter { (it.definition as? ExtrudeFeature)?.operation !is Operation.Cut }
            .filter { it.definition is ExtrudeFeature }.map { it.id }
        var edited = extrusions.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(3) == 0) edited = extrusions.random(random)
            val part = before.height(edited, "${2 + random.nextInt(11)} mm")
            assertSame(Evaluator().evaluate(part), evaluator.evaluate(part))
            part
        }
    }

    /** The point on the top of [maker]'s volume at its middle, as [evaluation] made it. */
    private fun topOf(part: Part, evaluation: Evaluation, maker: FeatureId): Anchor.OnFace {
        val body = BodyId(maker.value)
        val solid = evaluation.solids.getValue(body)
        val top = solid.faces.first { it.surface is Plane && it.normalAt(it.edges.first().startVertex.position).z > 0.0 }
        val middle = (solid.bounds.min + solid.bounds.max) * 0.5
        return assertIs(facePointAt(part.id, body, top, middle.copy(z = solid.bounds.maxZ), evaluation.solids))
    }

    /** [document] with the height of [held], or the place its [names] give, linked to the top of [to], as snapping links it. */
    private fun Document.linking(
        held: FeatureId,
        to: FeatureId,
        offset: String = "",
        names: List<String> = listOf(HandleNames.DISTANCE),
    ): Document {
        val part = parts.single()
        val anchor = topOf(part, Evaluator().evaluate(part), to)
        return linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(held), names), anchor, offset))
    }

    /**
     * A block F1, [count] blocks apart and a post whose height a link holds to F1's top: the post just after F1 where
     * [first], else after the rest. The post is feature F2 or F(count + 2).
     */
    private fun snappedAmong(count: Int, first: Boolean): Pair<Document, FeatureId> {
        val block = Part().adding("block", block("10 mm", 0)).first
        val apart = { part: Part -> (1..count).fold(part) { on, i -> on.adding("block ${i + 1}", block("10 mm", i + ROW)).first } }
        val post = { part: Part -> part.adding("post", block("7 mm", 1)) }
        val (part, held) = if (first) post(block).let { (on, id) -> apart(on) to id } else post(apart(block))
        return Document.of(part).linking(held, FeatureId("F1")) to held
    }

    private fun Document.height(id: FeatureId, height: String): Document = updatingPart(parts.single().id) { it.height(id, height) }

    /** The steps [evaluator] goes through evaluating [document]'s part, which makes what an evaluation from nothing makes. */
    private fun Evaluator.stepsOfLinked(document: Document): Int {
        val before = stepsTaken
        val evaluation = evaluate(document, document.parts.single().id)
        val steps = stepsTaken - before
        assertSameLinked(Evaluator().evaluate(document, document.parts.single().id), evaluation)
        return steps
    }

    /**
     * A link made by snapping anywhere in a part no longer sends every edit through every step: an edit of a block apart
     * goes through that block's step alone, an edit of the block the link reads through it and the post the link
     * holds, which follows its top, and an edit of the post's width through the post alone. Among 40 blocks as among 400,
     * the post just after the block or after the rest.
     */
    @Test
    fun anEditBesideALinkGoesThroughTheEditedStepAndWhatTheLinkHoldsAlone() {
        for (first in listOf(true, false)) {
            val steps = listOf(FEW, MANY).map { count ->
                val (document, post) = snappedAmong(count, first)
                val evaluator = Evaluator()
                evaluator.evaluate(document, document.parts.single().id)
                val middle = FeatureId("F${2 + count / 2}")
                val apart = (1..EDITS).map { k -> evaluator.stepsOfLinked(document.height(middle, "${10 + k} mm")) }
                val linked = (1..EDITS).map { k ->
                    val edited = document.height(FeatureId("F1"), "${10 + k} mm")
                    evaluator.stepsOfLinked(edited).also {
                        val made = evaluator.evaluate(edited, edited.parts.single().id)
                        assertEquals(10.0 + k, made.bodies.getValue(BodyId(post.value)).bounds.maxZ, 1e-9, "the post on the block's top")
                    }
                }
                val held = (1..EDITS).map { k ->
                    val edited = document.updatingPart(document.parts.single().id) { part ->
                        part.updating(post) { feature ->
                            val definition = feature.definition as ExtrudeFeature
                            feature.copy(definition = definition.copy(profile = ProfileDefinition.Rectangle("${10 + k} mm", "20 mm")))
                        }
                    }
                    evaluator.stepsOfLinked(edited)
                }
                Triple(apart.drop(1).distinct(), linked.drop(1).distinct(), held.drop(1).distinct())
            }
            val where = if (first) "just after it" else "after the rest"
            assertEquals(
                List(2) { Triple(listOf(1), listOf(2), listOf(1)) },
                steps,
                "post $where: a block apart alone; the block linked to and the post; the post alone",
            )
        }
    }

    /**
     * Random edits of a part with links made by snapping: a post held to a block's top, a second post held 2 mm above the
     * first's and a construction point held to the second's top, among blocks apart, the post just after the block or
     * after the rest, and a cut through all after them. Each edit of any extrusion, the held posts too, and an evaluation
     * of the part unchanged after it, makes what an evaluation from nothing makes: the links solved and held alike, the
     * point placed where its link puts it.
     */
    @Test
    fun anyRunOfEditsBesideLinksMakesWhatAFreshEvaluationMakes() = listOf(true, false).forEach { first ->
        val random = Random(SEED)
        val evaluator = Evaluator()
        val (snapped, post) = snappedAmong(LINKED_APART, first)
        val cut = ExtrudeFeature(
            ProfileDefinition.Rectangle("4 mm", "4 mm"),
            "5 mm",
            operation = Operation.Cut(),
            origin = listOf("8 mm", "8 mm", "-5 mm"),
            extent = Extent.ThroughAll(Direction.ALONG),
        )
        val (withSecond, second) = snapped.parts.single().adding("second post", block("5 mm", 2))
        val (marked, mark) = withSecond.adding("cut", cut).first.adding("mark", ConstructionFeature(Datum.Point()))
        val start = Document.of(marked).copy(snapLinks = snapped.snapLinks).linking(second, post, "2 mm")
            .let { it.linking(mark, second, names = HandleNames.LOCATION) }
        val extrusions = start.parts.single().features.filter { it.definition is ExtrudeFeature }.map { it.id }
        var edited = extrusions.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(3) == 0) edited = extrusions.random(random)
            val definition = before.parts.single().feature(edited).definition as ExtrudeFeature
            val sign = if (definition.distance.startsWith("-")) "-" else ""
            val document = before.height(edited, "$sign${4 + random.nextInt(8)} mm")
            evaluator.stepsOfLinked(document)
            evaluator.stepsOfLinked(document)
            document
        }
    }

    /** As [assertSame], the construction placed alike, and the links made by snapping solved and held alike. */
    private fun assertSameLinked(expected: Evaluation, actual: Evaluation) {
        assertSame(expected, actual)
        assertEquals(expected.datums, actual.datums)
        assertEquals(expected.links.features, actual.links.features)
        assertEquals(expected.links.held, actual.links.held)
        assertEquals(expected.links.parameters, actual.links.parameters)
    }

    /**
     * [count] blocks and a sketched plate: its sketch and its extrusion before the blocks where [first], else after them.
     * The sketch is feature F1 or F(count + 1).
     */
    private fun sketchedAmong(count: Int, first: Boolean): Part {
        val sketched = { part: Part ->
            val outline = outline(0.0 to 0.0, 40.0 to 0.0, 40.0 to 30.0, 0.0 to 30.0).copy(origin = listOf("0 mm", "-100 mm", "0 mm"))
            val (drawn, sketch) = part.adding("plate sketch", SketchFeature(outline))
            drawn.adding("plate", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm")).first
        }
        val apart = { part: Part -> (0 until count).fold(part) { on, i -> on.adding("block ${i + 1}", block("10 mm", i)).first } }
        return if (first) apart(sketched(Part())) else sketched(apart(Part()))
    }

    /** This part with point P2 of sketch [sketch] at x = [x] mm. */
    private fun Part.pointAt(sketch: FeatureId, x: Double): Part = updating(sketch) { feature ->
        val definition = (feature.definition as SketchFeature).sketch
        feature.copy(
            definition = SketchFeature(
                definition.copy(points = definition.points.map { if (it.id == SketchPointId("P2")) it.copy(x = x) else it }),
            ),
        )
    }

    @Test
    fun anEditOfASketchGoesThroughItAndWhatIsMadeFromItAlone() {
        for (first in listOf(true, false)) {
            val steps = listOf(FEW, MANY).map { count ->
                val evaluator = Evaluator()
                val sketch = FeatureId(if (first) "F1" else "F${count + 1}")
                val part = sketchedAmong(count, first)
                evaluator.evaluate(part)
                evaluator.evaluate(part.pointAt(sketch, 41.0))
                (2..EDITS).map { k ->
                    val edited = part.pointAt(sketch, 40.0 + k)
                    evaluator.stepsOf(edited).also { assertSame(Evaluator().evaluate(edited), evaluator.evaluate(edited)) }
                }.drop(1).distinct()
            }
            val where = if (first) "before the blocks" else "after them"
            assertEquals(List(2) { listOf(1) }, steps, "the sketch $where and the plate made from it alone")
        }
    }

    /**
     * [count] blocks and a plate drawn on a construction plane: the plane, its sketch and the plate before the blocks
     * where [first], else after them. The plane is feature F1 or F(count + 1).
     */
    private fun planedAmong(count: Int, first: Boolean): Part {
        val planed = { part: Part ->
            val (placed, plane) = part.adding("deck", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "40 mm"))))
            val outline = outline(0.0 to 0.0, 40.0 to 0.0, 40.0 to 30.0, 0.0 to 30.0).copy(on = plane)
            val (drawn, sketch) = placed.adding("plate sketch", SketchFeature(outline))
            drawn.adding("plate", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm")).first
        }
        val apart = { part: Part -> (0 until count).fold(part) { on, i -> on.adding("block ${i + 1}", block("10 mm", i)).first } }
        return if (first) apart(planed(Part())) else planed(apart(Part()))
    }

    /** This part with construction plane [plane] [z] mm high. */
    private fun Part.planeAt(plane: FeatureId, z: Int): Part = updating(plane) { feature ->
        feature.copy(definition = ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "$z mm"))))
    }

    @Test
    fun anEditOfAConstructionPlaneGoesThroughWhatIsDrawnOnItAlone() {
        // From its third edit, as any step's: the first goes through every step, the second notes what those after read.
        for (first in listOf(true, false)) {
            val steps = listOf(FEW, MANY).map { count ->
                val evaluator = Evaluator()
                val plane = FeatureId(if (first) "F1" else "F${count + 1}")
                val part = planedAmong(count, first)
                evaluator.evaluate(part)
                (1..EDITS + 1).map { k ->
                    val edited = part.planeAt(plane, 40 + k)
                    evaluator.stepsOf(edited).also { assertSame(Evaluator().evaluate(edited), evaluator.evaluate(edited)) }
                }.drop(2).distinct()
            }
            val where = if (first) "before the blocks" else "after them"
            // Placed before any step, the plane is carried with the steps before the plate as it stands now.
            assertEquals(List(2) { listOf(1) }, steps, "the plane $where: the plate drawn on it alone")
        }
    }

    /** [count] blocks, then a sketch at height 0 with a sketch drawn in it that a plate is made from: features F(count + 1) on. */
    private fun nestedAfter(count: Int): Part {
        val apart = (0 until count).fold(Part()) { on, i -> on.adding("block ${i + 1}", block("10 mm", i)).first }
        val corner = outline(0.0 to 0.0, 1.0 to 0.0, 1.0 to 1.0).copy(origin = listOf("0 mm", "-100 mm", "0 mm"))
        val (holding, outer) = apart.adding("outer", SketchFeature(corner))
        val inner = outline(0.0 to 0.0, 40.0 to 0.0, 40.0 to 30.0, 0.0 to 30.0).copy(parent = outer)
        val (drawn, sketch) = holding.adding("inner", SketchFeature(inner))
        return drawn.adding("plate", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm")).first
    }

    @Test
    fun anEditOfASketchAnotherIsDrawnInGoesThroughWhatIsMadeFromThatAlone() {
        val steps = listOf(FEW, MANY).map { count ->
            val evaluator = Evaluator()
            val outer = FeatureId("F${count + 1}")
            val part = nestedAfter(count)
            evaluator.evaluate(part)
            (1..EDITS + 1).map { k ->
                val edited = part.updating(outer) { feature ->
                    val sketch = (feature.definition as SketchFeature).sketch
                    feature.copy(definition = SketchFeature(sketch.copy(origin = listOf("0 mm", "-100 mm", "$k mm"))))
                }
                evaluator.stepsOf(edited).also { assertSame(Evaluator().evaluate(edited), evaluator.evaluate(edited)) }
            }.drop(2).distinct()
        }
        assertEquals(List(2) { listOf(1) }, steps, "the plate made from the sketch drawn in the one edited alone")
    }

    /**
     * Random edits of [brackets]: points of their sketches moved, the base sketches' and those drawn on the plates' tops,
     * and their extrusions' heights. Each edit, most of them again of what was edited last, makes what an evaluation from
     * nothing makes.
     */
    @Test
    fun anyRunOfSketchEditsMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val start = brackets(BRACKETS)
        val edits = start.features.filter { it.definition is ExtrudeFeature || it.definition is SketchFeature }.map { it.id }
        var edited = edits.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(3) == 0) edited = edits.random(random)
            val part = when (val definition = before.feature(edited).definition) {
                is SketchFeature -> before.pointAt(edited, definition.sketch.points[0].x + 6.0 + random.nextInt(8))
                else -> {
                    val sign = if ((definition as ExtrudeFeature).distance.startsWith("-")) "-" else ""
                    before.height(edited, "$sign${4 + random.nextInt(8)} mm")
                }
            }
            assertSame(Evaluator().evaluate(part), evaluator.evaluate(part))
            part
        }
    }

    /** [actual] made what [expected], an evaluation from nothing, made: the same volumes in the same order, outcomes and problems. */
    private fun assertSame(expected: Evaluation, actual: Evaluation) {
        assertEquals(expected.order, actual.order)
        assertEquals(expected.solids.keys.toList(), actual.solids.keys.toList())
        assertEquals(expected.solids.mapValues { it.value.properties.volume }, actual.solids.mapValues { it.value.properties.volume })
        assertEquals(expected.outcomes, actual.outcomes)
        assertEquals(expected.problems.map { "${it.feature}: ${it.said}" }, actual.problems.map { "${it.feature}: ${it.said}" })
        assertEquals(expected.featureBodies.mapValues { it.value.keys.toList() }, actual.featureBodies.mapValues { it.value.keys.toList() })
        assertEquals(expected.tools.keys, actual.tools.keys)
    }

    private companion object {
        const val FEW = 40
        const val MANY = 400
        const val ROW = 20
        const val EDITS = 4
        const val BRACKETS = 4
        const val MANY_BRACKETS = 40
        const val SEED = 29
        const val RANDOM_EDITS = 40
        const val LINKED = 4
        const val LINKED_APART = 12
    }
}
