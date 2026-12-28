package dittocad.model

import dittocad.kernel.geometry.Plane
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.ElementLink
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureDefinition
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
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.solvedAs
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Change isolation within a part (PERF-76): an edit beside links made by snapping, or of what a plane on a face or a
 * cutting plane reads, goes through the edited step and those that read what it changed alone, as any other edit does
 * ([EditedStepOnTest]). What it makes is what an evaluation from nothing makes, the links solved and the planes placed
 * alike. Counted, never timed.
 */
class EditsBesideLinksAndPlanesTest {
    private fun block(height: String, at: Int) = ExtrudeFeature(
        ProfileDefinition.Rectangle("20 mm", "20 mm"),
        height,
        origin = listOf("${(at % ROW) * 30} mm", "${(at / ROW) * 30} mm", "0 mm"),
    )

    private fun Part.height(id: FeatureId, height: String): Part =
        updating(id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = height)) }

    /** A closed outline through [corners], in millimetres in its plane. */
    private fun outline(vararg corners: Pair<Double, Double>): SketchDefinition {
        val points = corners.mapIndexed { i, (x, y) -> SketchPoint(SketchPointId("P${i + 1}"), x, y) }
        val curves = points.indices.map { i ->
            SketchCurve.Line(SketchCurveId("C${points.size + i + 1}"), points[i].id, points[(i + 1) % points.size].id)
        }
        return SketchDefinition(points = points, curves = curves, nextId = 2 * points.size + 1)
    }

    /** The steps [evaluator] goes through evaluating [part], which makes what a fresh evaluation makes. */
    private fun Evaluator.stepsOf(part: Part): Int {
        val before = stepsTaken
        val made = evaluate(part)
        val steps = stepsTaken - before
        assertEquals(emptyList(), made.problems)
        Evaluator().evaluate(part).let { fresh -> assertSame(fresh, made).also { assertEquals(fresh.datums, made.datums) } }
        return steps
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
     * [document] as the window takes it after this evaluates it, each feature and element the links put otherwise written
     * where they put it; what this made of it the same as what a fresh evaluation makes.
     */
    private fun Evaluator.solvedLinked(document: Document): Document {
        val evaluation = evaluate(document, document.parts.single().id)
        assertSameLinked(Evaluator().evaluate(document, document.parts.single().id), evaluation)
        return document.updatingPart(document.parts.single().id) { it.solvedAs(evaluation) }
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
                Triple(apart.distinct(), linked.distinct(), held.distinct())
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
        val (snapped, post) = snappedAmong(APART, first)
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

    /** A square from (2, 2) to ([x], 8), drawn on [on] where given, else on the XY plane at [origin]. */
    private fun square(x: Double, on: FeatureId? = null, origin: List<String> = listOf("0 mm", "-100 mm", "0 mm")): SketchDefinition =
        outline(2.0 to 2.0, x to 2.0, x to 8.0, 2.0 to 8.0).copy(on = on, origin = origin)

    /** A plane on the top of block F1, [off] above it. */
    private fun Document.planeOnTop(plane: FeatureId, off: Int): Document {
        val part = parts.single().id
        val top = Anchor.OnFace(part, FaceLink(BodyId("F1"), "F1.top"), listOf(0.0, 0.0))
        val handle = SnappedHandle(part, HandleOwner.Feature(plane), listOf(HandleNames.LOCATION[2]))
        return linkingSnap(SnapLink(handle, top, "$off mm"))
    }

    /** A plane square to X at [x] that cuts what it crosses. */
    private fun cuttingAt(x: Int) = ConstructionFeature(Datum.Plane(SketchPlane.YZ, listOf("$x mm", "0 mm", "0 mm")), Cutting())

    /**
     * A block F1, a plane F2 on its top, a sketch F3 on that plane and a post F4 made from it, then [count] blocks apart and
     * a plane F(count + 5) cutting through the first of them.
     */
    private fun facePlanedAmong(count: Int): Document = Part().adding("block", block("10 mm", 0)).first
        .adding("plane", ConstructionFeature(Datum.Plane())).first
        .adding("on the plane", SketchFeature(square(10.0, on = FeatureId("F2")))).let { (part, sketch) ->
            part.adding("post", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "4 mm")).first
        }
        .let { part -> (1..count).fold(part) { on, i -> on.adding("block ${i + 1}", block("10 mm", i)).first } }
        .adding("cutting plane", cuttingAt(40)).first.let { Document.of(it).planeOnTop(FeatureId("F2"), 5) }

    private fun Document.cuttingPlaneAt(x: Int) = updating(parts.single().features.last().id, cuttingAt(x))

    /**
     * A plane on a block's face, with a post drawn on it, and a plane cutting a block apart, among blocks: an edit of the
     * block goes through it, the plane on its face and the post alone, from the first edit; moving the plane off its face
     * through it and the post alone; moving the cutting plane through its own step alone; and an edit of the block it
     * splits through that block and the cutting plane alone: each from the first edit. Among 40 blocks as among 400.
     */
    @Test
    fun anEditOfAFacesBlockOrOfACuttingPlaneGoesThroughWhatReadsItAlone() {
        val steps = listOf(FEW, MANY).map { count ->
            val part = facePlanedAmong(count)
            val evaluator = Evaluator()
            evaluator.evaluate(part, part.parts.single().id)
            val block = (1..EDITS).map { k -> evaluator.stepsOfLinked(part.height(FeatureId("F1"), "${10 + k} mm")) }
            val plane = (1..EDITS).map { k ->
                evaluator.stepsOfLinked(part.planeOnTop(FeatureId("F2"), 5 + k))
            }
            val cutting = (1..EDITS).map { k -> evaluator.stepsOfLinked(part.cuttingPlaneAt(40 + k)) }
            val split = (1..EDITS).map { k -> evaluator.stepsOfLinked(part.height(FeatureId("F5"), "${10 + k} mm")) }
            listOf(block, plane, cutting, split).map { it.distinct() }
        }
        assertEquals(
            List(2) { listOf(listOf(3), listOf(2), listOf(1), listOf(2)) },
            steps,
            "the block, the plane on it and the post; the plane on the face and the post; the cutting plane alone; " +
                "the block it splits and the cutting plane",
        )
    }

    /**
     * Random edits of [facePlanedAmong]'s part: heights of the extrusions, the plane's place on the block's top and the
     * cutting plane's place. Each makes what an evaluation from nothing makes, the planes placed alike.
     */
    @Test
    fun anyRunOfEditsOfPlanesAndWhatTheyReadMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val start = facePlanedAmong(APART)
        val extrusions = start.parts.single().features.filter { it.definition is ExtrudeFeature }.map { it.id }
        val edits = extrusions.map { id -> { part: Document -> part.height(id, "${4 + random.nextInt(8)} mm") } } + listOf(
            { part: Document -> part.planeOnTop(FeatureId("F2"), 2 + random.nextInt(6)) },
            { part: Document -> part.cuttingPlaneAt(32 + random.nextInt(16)) },
        )
        var edit = edits.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(3) == 0) edit = edits.random(random)
            val part = edit(before)
            val made = evaluator.evaluate(part, part.parts.single().id)
            val fresh = part.evaluated()
            assertSame(fresh, made)
            assertEquals(fresh.datums, made.datums)
            part
        }
    }

    /** A construction point by its numbers, [z] high. */
    private fun pointAt(z: Int) = ConstructionFeature(Datum.Point(listOf("100 mm", "0 mm", "$z mm")))

    /** A sketch with one point, its plane [z] high. */
    private fun sketchAt(z: Int) = SketchFeature(SketchDefinition(origin = listOf("0 mm", "0 mm", "$z mm")).addingPoint(5.0, 5.0).first)

    /**
     * A block F1, a construction point F2, a sketch F3 and a sketch F4 on F1's top, each with a point P1, and posts F5, F6
     * and F7 whose heights links hold to the construction point, to F3's point and to F4's point, a construction point F8
     * held to F4's point, then [count] blocks apart.
     */
    private fun pointReadAmong(count: Int): Document {
        val onTop = SketchDefinition(faceLink = FaceLink(BodyId("F1"), "F1.top"))
        val start = Part().adding("block", block("10 mm", 0)).first
            .adding("point", pointAt(15)).first
            .adding("sketch", sketchAt(12)).first
            .adding("on the block", SketchFeature(onTop.addingPoint(5.0, 5.0).first)).first
            .adding("post on the point", block("7 mm", 1)).first
            .adding("post on the sketch", block("7 mm", 2)).first
            .adding("post on the block's sketch", block("7 mm", 3)).first
            .adding("mark", ConstructionFeature(Datum.Point())).first
        val part = (1..count).fold(start) { on, i -> on.adding("block ${i + 1}", block("10 mm", i + ROW)).first }
        val point = SketchPointId("P1")
        val onBlock = Anchor.Sketched(part.id, FeatureId("F4"), point)
        return listOf(
            Triple(FeatureId("F5"), Anchor.Construction(part.id, FeatureId("F2")), listOf(HandleNames.DISTANCE)),
            Triple(FeatureId("F6"), Anchor.Sketched(part.id, FeatureId("F3"), point), listOf(HandleNames.DISTANCE)),
            Triple(FeatureId("F7"), onBlock, listOf(HandleNames.DISTANCE)),
            Triple(FeatureId("F8"), onBlock, HandleNames.LOCATION),
        ).fold(Document.of(part)) { document, (held, to, names) ->
            document.linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(held), names), to))
        }
    }

    private fun Document.updating(id: FeatureId, definition: FeatureDefinition): Document =
        updatingPart(parts.single().id) { part -> part.updating(id) { it.copy(definition = definition) } }

    /**
     * Links reading a construction point or a sketch's point no longer send every edit through every step: an edit of a
     * block apart goes through it alone, moving the point or the sketch through the post held to it alone, and an edit
     * of the block a sketch with held points lies on through it, the post and the construction point held to them. Among
     * 40 blocks as among 400.
     */
    @Test
    fun anEditBesideALinkReadingAConstructionOrASketchGoesThroughWhatReadsItAlone() {
        val steps = listOf(FEW, MANY).map { count ->
            val document = pointReadAmong(count)
            val evaluator = Evaluator()
            evaluator.evaluate(document, document.parts.single().id)
            val apart = (1..EDITS).map { k -> evaluator.stepsOfLinked(document.height(FeatureId("F${9 + count / 2}"), "${10 + k} mm")) }
            val point = (1..EDITS).map { k -> evaluator.stepsOfLinked(document.updating(FeatureId("F2"), pointAt(15 + k))) }
            val sketch = (1..EDITS).map { k -> evaluator.stepsOfLinked(document.updating(FeatureId("F3"), sketchAt(12 + k))) }
            val under = (1..EDITS).map { k ->
                val edited = document.height(FeatureId("F1"), "${10 + k} mm")
                evaluator.stepsOfLinked(edited).also {
                    val made = evaluator.evaluate(edited, edited.parts.single().id)
                    assertEquals(10.0 + k, made.bodies.getValue(BodyId("F7")).bounds.maxZ, 1e-9, "the post on the block's sketch")
                    assertEquals(10.0 + k, assertIs<DatumGeometry.Point>(made.datums[FeatureId("F8")]).at.z, 1e-9, "the point on it")
                }
            }
            listOf(apart, point, sketch, under).map { it.distinct() }
        }
        assertEquals(
            List(2) { listOf(listOf(1), listOf(1), listOf(1), listOf(3)) },
            steps,
            "a block apart alone; the post on the point; the post on the sketch; the block, the post and the point on its sketch",
        )
    }

    /**
     * Random edits of [pointReadAmong]'s part: heights of the extrusions, the construction point's height and the
     * sketch's. Each, and an evaluation of the part unchanged after it, makes what an evaluation from nothing makes, the
     * links solved and held alike.
     */
    @Test
    fun anyRunOfEditsBesideLinksReadingAConstructionOrASketchMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val start = pointReadAmong(APART)
        val extrusions = start.parts.single().features.filter { it.definition is ExtrudeFeature }.map { it.id }
        val edits = extrusions.map { id -> { document: Document -> document.height(id, "${4 + random.nextInt(8)} mm") } } + listOf(
            { document: Document -> document.updating(FeatureId("F2"), pointAt(8 + random.nextInt(12))) },
            { document: Document -> document.updating(FeatureId("F3"), sketchAt(8 + random.nextInt(12))) },
        )
        var edit = edits.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(3) == 0) edit = edits.random(random)
            edit(before).also {
                evaluator.stepsOfLinked(it)
                evaluator.stepsOfLinked(it)
            }
        }
    }

    /**
     * A block F1, an element holding a post F2 whose height a link holds to F1's top, an element holding a block F3 whose
     * place along Z a link holds to F1's top, a block F4 and an element cutting it with a pin F5 whose height a link
     * holds to F1's top, each standing where its link puts it, then [count] blocks apart.
     */
    private fun heldWithinAmong(count: Int): Document {
        val (holding, holder) = Part().adding("block", block("10 mm", 0)).first.addingElement("holder")
        val (rising, riser) = holding.adding("post", block("10 mm", 1), element = holder).first.addingElement("riser")
        val raised = rising.copy(
            elements = rising.elements.map { if (it.id == riser) it.copy(location = listOf("0 mm", "0 mm", "10 mm")) else it },
        )
        val (cutting, cutter) = raised.adding("raised block", block("5 mm", 2), element = riser).first
            .adding("base", block("12 mm", 4)).first.addingElement("cutter")
        val pin = ExtrudeFeature(ProfileDefinition.Rectangle("6 mm", "6 mm"), "10 mm", origin = listOf("127 mm", "7 mm", "0 mm"))
        val start = cutting.copy(elements = cutting.elements.map { if (it.id == cutter) it.copy(operation = Operation.Cut()) else it })
            .adding("pin", pin, element = cutter).first
        val part = (1..count).fold(start) { on, i -> on.adding("block ${i + 1}", block("10 mm", i + ROW)).first }
        val top = topOf(part, Evaluator().evaluate(part), FeatureId("F1"))
        return Document.of(part)
            .linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(FeatureId("F2")), listOf(HandleNames.DISTANCE)), top))
            .linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Element(riser), listOf(HandleNames.LOCATION[2])), top))
            .linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(FeatureId("F5")), listOf(HandleNames.DISTANCE)), top))
    }

    /** [document] with block F1 [width] wide, its top where it was. */
    private fun Document.widened(width: Int): Document = updatingPart(parts.single().id) { part ->
        part.updating(FeatureId("F1")) { feature ->
            val definition = feature.definition as ExtrudeFeature
            feature.copy(definition = definition.copy(profile = ProfileDefinition.Rectangle("$width mm", "20 mm")))
        }
    }

    /**
     * Links holding a feature within an element, or an element, no longer send every edit through every step: an edit
     * of a block apart goes through it alone, and widening the block the links read through it and the three elements
     * taken in anew, and an edit of a block within an element through the taking in of that element alone, among 40
     * blocks as among 400, the links still holding.
     */
    @Test
    fun anEditBesideALinkHoldingAnElementOrWhatIsWithinOneGoesThroughTheEditedStepAlone() {
        val steps = listOf(FEW, MANY).map { count ->
            val document = heldWithinAmong(count)
            val evaluator = Evaluator()
            evaluator.evaluate(document, document.parts.single().id).also { made ->
                assertEquals(3, made.links.held.size, "the links hold")
                assertEquals(12.0 * 400 - 36.0 * 10, made.solids.getValue(BodyId("F4")).properties.volume, 1e-6, "the pin cuts the base")
            }
            val apart = (1..EDITS).map { k -> evaluator.stepsOfLinked(document.height(FeatureId("F${6 + count / 2}"), "${10 + k} mm")) }
            val wide = (1..EDITS).map { k -> evaluator.stepsOfLinked(document.widened(20 + k)) }
            val within = (1..EDITS).map { k -> evaluator.stepsOfLinked(document.height(FeatureId("F3"), "${5 + k} mm")) }
            listOf(apart.distinct(), wide.distinct(), within.distinct())
        }
        assertEquals(
            List(2) { listOf(listOf(1), listOf(4), listOf(1)) },
            steps,
            "a block apart alone; the block read and the elements; the element a block within is edited of",
        )
    }

    /**
     * An edit of the block the links of [heldWithinAmong] read, moving its top, no longer sends the part through every
     * step until the window writes back where the links put what they hold: the block and the three elements are taken
     * up alone, then again with all their links place or make anew, and so is the edit written back, among 40 blocks
     * as among 400.
     */
    @Test
    fun anEditMovingWhatALinkWithinAnElementHoldsGoesThroughTheElementsItMovesAlone() {
        val steps = listOf(FEW, MANY).map { count ->
            val evaluator = Evaluator()
            val start = heldWithinAmong(count).also { evaluator.evaluate(it, it.parts.single().id) }
            (1..EDITS).map { k ->
                val edited = start.height(FeatureId("F1"), "${10 + k} mm")
                val before = evaluator.stepsTaken
                val written = evaluator.solvedLinked(edited)
                val moved = evaluator.stepsTaken - before
                moved to evaluator.stepsOfLinked(written)
            }.distinct()
        }
        assertEquals(List(2) { listOf(MOVED_WITHIN to 4) }, steps, "the block and the elements it moves, then those written back")
    }

    /**
     * A block F1, an element holding a plane F2 placed by its numbers, a sketch F3 on it and a post F4 made from that, a
     * sketch F5 of its own and a post F6 made from that, then [count] blocks apart.
     */
    private fun sketchedWithinAmong(count: Int): Document {
        val (holding, holder) = Part().adding("block", block("10 mm", 0)).first.addingElement("holder")
        val plane = ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "12 mm")))
        val start = holding.adding("plane", plane, element = holder).first
            .adding("on the plane", SketchFeature(square(10.0, on = FeatureId("F2"))), element = holder).let { (part, sketch) ->
                part.adding("post on the plane", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "4 mm"), element = holder).first
            }
            .adding("sketch", SketchFeature(square(8.0, origin = listOf("40 mm", "-100 mm", "0 mm"))), element = holder)
            .let { (part, sketch) ->
                part.adding("post", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "6 mm"), element = holder).first
            }
        return Document.of((1..count).fold(start) { on, i -> on.adding("block ${i + 1}", block("10 mm", i + ROW)).first })
    }

    /** [document] with its element E1 standing [x] along X. */
    private fun Document.movedTo(x: Int): Document = updatingPart(parts.single().id) { part ->
        part.copy(
            elements = part.elements.map {
                if (it.id ==
                    ElementId("E1")
                ) {
                    it.copy(location = listOf("$x mm", "0 mm", "0 mm"))
                } else {
                    it
                }
            },
        )
    }

    /**
     * Moving an element that holds a plane placed by its numbers and sketches no longer sends the part through every
     * step: only its taking in is taken up, among 40 blocks as among 400.
     */
    @Test
    fun movingAnElementHoldingASketchOrAPlaneGoesThroughItAlone() {
        val steps = listOf(FEW, MANY).map { count ->
            val document = sketchedWithinAmong(count)
            val evaluator = Evaluator()
            evaluator.evaluate(document, document.parts.single().id)
            (1..EDITS).map { k -> evaluator.stepsOfLinked(document.movedTo(5 * k)) }.distinct()
        }
        assertEquals(List(2) { listOf(1) }, steps, "the element moved alone")
    }

    /**
     * Random moves of [sketchedWithinAmong]'s element, and edits of the height of any extrusion and of where its sketches
     * and plane stand. Each, and an evaluation of the part unchanged after it, makes what an evaluation from nothing makes.
     */
    @Test
    fun anyRunOfMovesOfAnElementHoldingSketchesMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val start = sketchedWithinAmong(APART)
        val extrusions = start.parts.single().features.filter { it.definition is ExtrudeFeature }.map { it.id }
        val edits = extrusions.map { id -> { document: Document -> document.height(id, "${4 + random.nextInt(8)} mm") } } +
            { document: Document -> document.movedTo(random.nextInt(40) - 20) } +
            { document: Document ->
                document.updating(
                    FeatureId("F2"),
                    ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "${10 + random.nextInt(6)} mm"))),
                )
            } +
            { document: Document ->
                document.updating(
                    FeatureId("F5"),
                    SketchFeature(square(4.0 + random.nextInt(6), origin = listOf("40 mm", "-100 mm", "0 mm"))),
                )
            }
        var edit = edits.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(3) == 0) edit = edits.random(random)
            edit(before).also {
                evaluator.stepsOfLinked(it)
                evaluator.stepsOfLinked(it)
            }
        }
    }

    /**
     * Random edits of [heldWithinAmong]'s part, of the height of any extrusion, within the elements too, and of the width
     * of the block the links read, some written back where the links put what they hold. Each, and an evaluation of the
     * part unchanged after it, makes what an evaluation from nothing makes, the links solved and held alike.
     */
    @Test
    fun anyRunOfEditsBesideLinksHoldingAnElementOrWhatIsWithinOneMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val start = heldWithinAmong(APART)
        val extrusions = start.parts.single().features.filter { it.definition is ExtrudeFeature }.map { it.id }
        val edits = extrusions.map { id -> { document: Document -> document.height(id, "${4 + random.nextInt(8)} mm") } } +
            { document: Document -> document.widened(16 + random.nextInt(10)) }
        var edit = edits.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(3) == 0) edit = edits.random(random)
            edit(before).let { edited ->
                // Now and then written back as the window writes back where the links put what they hold.
                if (random.nextBoolean()) {
                    evaluator.solvedLinked(edited)
                } else {
                    edited.also {
                        evaluator.stepsOfLinked(it)
                        evaluator.stepsOfLinked(it)
                    }
                }
            }
        }
    }

    /**
     * A block F1, a construction point F2, a sketch F3 with a point P1, a plane F4 5 mm over F1's top, and an element
     * holding posts F5, F6 and F7 whose heights links hold to the point, to the sketch's point and to the plane, each
     * standing where its link puts it, then [count] blocks apart.
     */
    private fun constructionReadWithinAmong(count: Int): Document {
        val (started, holder) = Part().adding("block", block("10 mm", 0)).first
            .adding("point", pointAt(15)).first
            .adding("sketch", sketchAt(12)).first
            .adding("plane", ConstructionFeature(Datum.Plane())).first
            .addingElement("holder")
        val start = started.adding("post on the point", block("15 mm", 1), element = holder).first
            .adding("post on the sketch", block("12 mm", 2), element = holder).first
            .adding("post on the plane", block("15 mm", 3), element = holder).first
        val part = (1..count).fold(start) { on, i -> on.adding("block ${i + 1}", block("10 mm", i + ROW)).first }
        return listOf(
            FeatureId("F5") to Anchor.Construction(part.id, FeatureId("F2")),
            FeatureId("F6") to Anchor.Sketched(part.id, FeatureId("F3"), SketchPointId("P1")),
            FeatureId("F7") to Anchor.Construction(part.id, FeatureId("F4")),
        ).fold(Document.of(part).planeOnTop(FeatureId("F4"), 5)) { document, (post, to) ->
            document.linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(post), listOf(HandleNames.DISTANCE)), to))
        }
    }

    /**
     * Links within an element reading a construction or a sketch's point no longer send every edit through every step:
     * moving the point, the sketch, or the block the plane stands on, with the held post's height written where its
     * link puts it, as the window writes it, goes through the element's taking in, and the block and the plane on it;
     * an edit of a block apart through it alone. Among 40 blocks as among 400.
     */
    @Test
    fun anEditBesideALinkWithinAnElementReadingAConstructionOrASketchGoesThroughWhatReadsItAlone() {
        val steps = listOf(FEW, MANY).map { count ->
            val document = constructionReadWithinAmong(count)
            val evaluator = Evaluator()
            evaluator.evaluate(document, document.parts.single().id).also { assertEquals(document.snapLinks.toSet(), it.links.held) }
            val apart = (1..EDITS).map { k -> evaluator.stepsOfLinked(document.height(FeatureId("F${8 + count / 2}"), "${10 + k} mm")) }
            val point = (1..EDITS).map { k ->
                evaluator.stepsOfLinked(document.updating(FeatureId("F2"), pointAt(15 + k)).height(FeatureId("F5"), "${15 + k} mm"))
            }
            val sketch = (1..EDITS).map { k ->
                evaluator.stepsOfLinked(document.updating(FeatureId("F3"), sketchAt(12 + k)).height(FeatureId("F6"), "${12 + k} mm"))
            }
            val under = (1..EDITS).map { k ->
                evaluator.stepsOfLinked(document.height(FeatureId("F1"), "${10 + k} mm").height(FeatureId("F7"), "${15 + k} mm"))
            }
            listOf(apart, point, sketch, under).map { it.distinct() }
        }
        assertEquals(
            List(2) { listOf(listOf(1), listOf(1), listOf(1), listOf(3)) },
            steps,
            "a block apart alone; the element; the element; the block, the plane on it and the element",
        )
    }

    /**
     * Random edits of [constructionReadWithinAmong]'s part: heights of the extrusions, within the element too, the point's
     * and the sketch's heights and the plane's place over the block. Each, and an evaluation of the part unchanged after
     * it, makes what an evaluation from nothing makes, the links solved and held alike.
     */
    @Test
    fun anyRunOfEditsBesideLinksWithinAnElementReadingAConstructionOrASketchMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val start = constructionReadWithinAmong(APART)
        val extrusions = start.parts.single().features.filter { it.definition is ExtrudeFeature }.map { it.id }
        val edits = extrusions.map { id -> { document: Document -> document.height(id, "${4 + random.nextInt(12)} mm") } } + listOf(
            { document: Document -> document.updating(FeatureId("F2"), pointAt(8 + random.nextInt(12))) },
            { document: Document -> document.updating(FeatureId("F3"), sketchAt(8 + random.nextInt(12))) },
            { document: Document -> document.planeOnTop(FeatureId("F4"), 2 + random.nextInt(6)) },
        )
        var edit = edits.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(3) == 0) edit = edits.random(random)
            edit(before).also {
                evaluator.stepsOfLinked(it)
                evaluator.stepsOfLinked(it)
            }
        }
    }

    /**
     * A block F1, an element E1 holding a block F2, an element E2 that is a linked instance of E1 standing apart, and an
     * element E3 holding a sketch F3 drawn on F1's top and a post F4 made from it, then [count] blocks apart.
     */
    private fun instancedAndReachingAmong(count: Int): Part {
        val (bossed, boss) = Part().adding("block", block("10 mm", 0)).first.addingElement("boss")
        val (instancing, instance) = bossed.adding("boss block", block("10 mm", 1), element = boss).first.addingElement("instance")
        val (reaching, onTop) = instancing.copy(
            elements = instancing.elements.map {
                if (it.id == instance) it.copy(link = ElementLink(boss), location = listOf("0 mm", "-60 mm", "0 mm")) else it
            },
        ).addingElement("on top")
        val drawn = outline(2.0 to 2.0, 8.0 to 2.0, 8.0 to 8.0, 2.0 to 8.0).copy(faceLink = FaceLink(BodyId("F1"), "F1.top"))
        val (sketched, sketch) = reaching.adding("on the block", SketchFeature(drawn), element = onTop)
        val start = sketched.adding("post", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "3 mm"), element = onTop).first
        return (1..count).fold(start) { on, i -> on.adding("block ${i + 1}", block("10 mm", i + ROW)).first }
    }

    /**
     * An element a linked instance reads, and one holding a sketch drawn on a face around it, are taken in anew alone
     * like any other: an edit of the block within the first goes through it and its instance, an edit of the block the
     * sketch lies on through it and the element on it, an edit of a block apart through it alone. Among 40 blocks as
     * among 400.
     */
    @Test
    fun anEditOfAnInstancedElementOrOfWhatAnElementReadsAroundItGoesThroughWhatReadsItAlone() {
        val steps = listOf(FEW, MANY).map { count ->
            val part = instancedAndReachingAmong(count)
            val evaluator = Evaluator()
            evaluator.evaluate(part)
            val apart = (1..EDITS).map { k -> evaluator.stepsOf(part.height(FeatureId("F${5 + count / 2}"), "${10 + k} mm")) }
            val boss = (1..EDITS).map { k ->
                val edited = part.height(FeatureId("F2"), "${20 + k} mm")
                evaluator.stepsOf(edited).also {
                    val tops = evaluator.evaluate(edited).solids.values.map { it.bounds.maxZ }.count { abs(it - (20.0 + k)) <= 1e-9 }
                    assertEquals(2, tops, "the block within and its instance as tall")
                }
            }
            val under = (1..EDITS).map { k -> evaluator.stepsOf(part.height(FeatureId("F1"), "${10 + k} mm")) }
            listOf(apart, boss, under).map { it.distinct() }
        }
        assertEquals(
            List(2) { listOf(listOf(1), listOf(2), listOf(2)) },
            steps,
            "a block apart alone; the element and its instance; the block and the element on it",
        )
    }

    /**
     * Random edits of [instancedAndReachingAmong]'s part, of the height of any extrusion, within the elements too. Each
     * makes what an evaluation from nothing makes.
     */
    @Test
    fun anyRunOfEditsOfInstancedElementsAndWhatElementsReadAroundThemMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val start = instancedAndReachingAmong(APART)
        val extrusions = start.features.filter { it.definition is ExtrudeFeature }.map { it.id }
        var edited = extrusions.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(3) == 0) edited = extrusions.random(random)
            before.height(edited, "${4 + random.nextInt(8)} mm").also {
                evaluator.stepsOf(it)
                evaluator.stepsOf(it)
            }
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

    private companion object {
        const val FEW = 40
        const val MANY = 400
        const val ROW = 20
        const val EDITS = 4
        const val SEED = 29
        const val RANDOM_EDITS = 40
        const val APART = 12

        // The block and the three elements it moves, then again with all they place or make anew: 4 + 4.
        const val MOVED_WITHIN = 8
    }
}
