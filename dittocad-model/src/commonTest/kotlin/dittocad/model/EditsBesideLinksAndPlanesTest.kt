package dittocad.model

import dittocad.kernel.geometry.Plane
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Document
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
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
import dittocad.model.evaluation.facePointAt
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
    private fun planeOnTop(off: Int) =
        ConstructionFeature(Datum.OnFace(FaceLink(BodyId("F1"), "F1.top"), listOf("0 mm", "0 mm", "$off mm")))

    /** A plane square to X at [x] that cuts what it crosses. */
    private fun cuttingAt(x: Int) = ConstructionFeature(Datum.Plane(SketchPlane.YZ, listOf("$x mm", "0 mm", "0 mm")), Cutting())

    /**
     * A block F1, a plane F2 on its top, a sketch F3 on that plane and a post F4 made from it, then [count] blocks apart and
     * a plane F(count + 5) cutting through the first of them.
     */
    private fun facePlanedAmong(count: Int): Part = Part().adding("block", block("10 mm", 0)).first
        .adding("plane", planeOnTop(5)).first
        .adding("on the plane", SketchFeature(square(10.0, on = FeatureId("F2")))).let { (part, sketch) ->
            part.adding("post", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "4 mm")).first
        }
        .let { part -> (1..count).fold(part) { on, i -> on.adding("block ${i + 1}", block("10 mm", i)).first } }
        .adding("cutting plane", cuttingAt(40)).first

    private fun Part.cuttingPlaneAt(x: Int) = updating(FeatureId("F${features.size}")) { it.copy(definition = cuttingAt(x)) }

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
            evaluator.evaluate(part)
            val block = (1..EDITS).map { k -> evaluator.stepsOf(part.height(FeatureId("F1"), "${10 + k} mm")) }
            val plane = (1..EDITS).map { k ->
                evaluator.stepsOf(part.updating(FeatureId("F2")) { it.copy(definition = planeOnTop(5 + k)) })
            }
            val cutting = (1..EDITS).map { k -> evaluator.stepsOf(part.cuttingPlaneAt(40 + k)) }
            val split = (1..EDITS).map { k -> evaluator.stepsOf(part.height(FeatureId("F5"), "${10 + k} mm")) }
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
        val extrusions = start.features.filter { it.definition is ExtrudeFeature }.map { it.id }
        val edits = extrusions.map { id -> { part: Part -> part.height(id, "${4 + random.nextInt(8)} mm") } } + listOf(
            { part: Part -> part.updating(FeatureId("F2")) { it.copy(definition = planeOnTop(2 + random.nextInt(6))) } },
            { part: Part -> part.cuttingPlaneAt(32 + random.nextInt(16)) },
        )
        var edit = edits.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(3) == 0) edit = edits.random(random)
            val part = edit(before)
            val made = evaluator.evaluate(part)
            val fresh = Evaluator().evaluate(part)
            assertSame(fresh, made)
            assertEquals(fresh.datums, made.datums)
            part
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
    }
}
