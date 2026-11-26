package dittocad.model

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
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
import dittocad.model.document.withParameterDrivable
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.solvedAs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A link made by snapping is solved by the evaluation as it reaches the feature it holds: one evaluation after what the
 * link reaches changes leaves what it holds on it, with no second evaluation and no window.
 */
class LinkSolvingTest {
    private val plate = FeatureId("F1")
    private val post = FeatureId("F2")
    private val second = FeatureId("F3")

    /** A plate [thickness] thick, a post beside it and a second post beside that, each 10 mm tall, [height] the post's. */
    private fun part(height: String = "10 mm"): Part = Part().withParameter("thickness", "20 mm").withParameter("height", "10 mm")
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")).first
        .adding(
            "post",
            ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), height, origin = listOf("-30 mm", "0 mm", "0 mm")),
        ).first
        .adding("second", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "10 mm", origin = listOf("-50 mm", "5 mm", "0 mm"))).first

    /** The place on the top of [maker]'s volume, among [evaluation]'s bodies, at its middle. */
    private fun topOf(part: Part, evaluation: Evaluation, maker: FeatureId): Anchor.OnFace {
        val body = BodyId(maker.value)
        val solid = evaluation.bodies.getValue(body)
        val top = solid.faces.first { it.surface is Plane && it.normalAt(it.edges.first().startVertex.position).z > 0.99 }
        val middle = (solid.bounds.min + solid.bounds.max) * 0.5
        return assertIs(facePointAt(part.id, body, top, middle.copy(z = solid.bounds.max.z), evaluation.bodies))
    }

    private fun heightOf(evaluation: Evaluation, maker: FeatureId) = evaluation.bodies.getValue(BodyId(maker.value)).bounds.max.z

    /** [document] with [held]'s size [name] linked to the top of [to], standing [offset] off it. */
    private fun linking(
        document: Document,
        held: FeatureId,
        to: FeatureId,
        offset: String = "",
        name: String = HandleNames.DISTANCE,
    ): Document {
        val part = document.parts.single()
        val anchor = topOf(part, Evaluator().evaluate(part), to)
        return document.linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(held), listOf(name)), anchor, offset))
    }

    private fun thick(document: Document, thickness: String): Document =
        document.updatingPart(document.parts.single().id) { it.withParameter("thickness", thickness) }

    @Test
    fun aPostLinkedToThePlatesTopIsOnItAfterOneEvaluation() {
        val evaluator = Evaluator()
        val document = thick(linking(Document.of(part()), post, plate), "26 mm")
        val evaluation = evaluator.evaluate(document, document.parts.single().id)
        assertEquals(26.0, heightOf(evaluation, plate), 1e-9)
        assertEquals(26.0, heightOf(evaluation, post), 1e-9, "the post's top on the plate's")
        assertEquals("26 mm", (evaluation.solved.getValue(post).definition as ExtrudeFeature).distance, "written as a drag writes it")
    }

    @Test
    fun aChainOfLinksIsSolvedInOneEvaluation() {
        val linked = linking(linking(Document.of(part()), post, plate), second, post)
        val document = thick(linked, "23.5 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(23.5, heightOf(evaluation, post), 1e-9)
        assertEquals(23.5, heightOf(evaluation, second), 1e-9, "the second post on the first's top")
        assertEquals(setOf(post, second), evaluation.solved.keys)
    }

    @Test
    fun aLinkAtADistanceStandsOffItsPlace() {
        val document = thick(linking(Document.of(part()), post, plate, offset = "2 mm"), "25 mm")
        assertEquals(27.0, heightOf(Evaluator().evaluate(document, document.parts.single().id), post), 1e-9)
    }

    @Test
    fun aLinkAlreadyHeldSolvesNothing() {
        val document = linking(Document.of(part()), post, plate)
        val evaluator = Evaluator()
        val first = evaluator.evaluate(document, document.parts.single().id)
        val held = document.updatingPart(document.parts.single().id) { part ->
            part.updating(post) { first.solved.getValue(it.id) }
        }
        assertTrue(evaluator.evaluate(held, held.parts.single().id).solved.isEmpty(), "nothing to solve once written")
    }

    /** A part whose post's height is written as parameter [height], [drivable] or locked. */
    private fun postSizedBy(height: String, drivable: Boolean): Document =
        Document.of(part(height = height).withParameterDrivable(height, drivable))

    @Test
    fun aHeightWrittenAsADrivableParameterOfItsOwnSetsTheParameterInOneEvaluation() {
        val document = thick(linking(postSizedBy("height", drivable = true), post, plate), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, heightOf(evaluation, post), 1e-9, "the post's top on the plate's")
        assertEquals(mapOf("height" to "26 mm"), evaluation.links.parameters, "the parameter set as a drag sets it")
        val written = document.parts.single().solvedAs(evaluation)
        assertEquals("26 mm", written.parameters.single { it.name == "height" }.expression)
        assertEquals("height", (written.feature(post).definition as ExtrudeFeature).distance, "still written as the parameter")
        assertTrue(Evaluator().evaluate(document.updatingPart(written.id) { written }, written.id).links.changedNone, "held once written")
    }

    @Test
    fun aHeightWrittenAsALockedParameterIsLeftAsItIs() {
        val document = thick(linking(postSizedBy("height", drivable = false), post, plate), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertTrue(evaluation.links.changedNone, "only an edit of the parameter itself changes it")
        assertEquals(10.0, heightOf(evaluation, post), 1e-9)
    }

    @Test
    fun aHeightWrittenAsASharedDrivableParameterIsWrittenAsTheFeaturesOwnNumber() {
        // The post is as tall as the plate is thick: the thickness is shared, so it stays, and the post gets a number.
        val document = thick(linking(postSizedBy("thickness", drivable = true), post, plate, offset = "2 mm"), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertTrue(evaluation.links.parameters.isEmpty(), "no parameter set")
        assertEquals(26.0, heightOf(evaluation, plate), 1e-9, "the plate as written")
        assertEquals(28.0, heightOf(evaluation, post), 1e-9)
        assertEquals("28 mm", (evaluation.solved.getValue(post).definition as ExtrudeFeature).distance)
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
     * The plate, a base [base] tall beside it, and a post sketched on the base's top and swept 10 mm up from it: the
     * post's feature.
     */
    private fun sketchedPost(): Pair<Part, FeatureId> {
        val (withBase, base) = Part().withParameter("thickness", "20 mm").withParameter("base", "5 mm")
            .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")).first
            .adding(
                "base",
                ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "base", origin = listOf("-40 mm", "0 mm", "0 mm")),
            )
        val square = outline(5.0 to 5.0, 15.0 to 5.0, 15.0 to 15.0, 5.0 to 15.0).copy(face = FaceReference("${base.value}.top"))
        val (sketched, sketch) = withBase.adding("post sketch", SketchFeature(square))
        return sketched.adding("post", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm"))
    }

    @Test
    fun aSketchedPostLinkedToThePlatesTopIsOnItAfterOneEvaluation() {
        val (part, sketchedPost) = sketchedPost()
        val document = thick(linking(Document.of(part), sketchedPost, plate), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, heightOf(evaluation, sketchedPost), 1e-9, "the post's top on the plate's")
        assertEquals("21 mm", (evaluation.solved.getValue(sketchedPost).definition as ExtrudeFeature).distance, "from the base's top")
    }

    @Test
    fun aSketchOnAFaceThatMovesIsSolvedWhereItsFaceIs() {
        val (part, sketchedPost) = sketchedPost()
        val linked = linking(Document.of(part), sketchedPost, plate)
        val document = linked.updatingPart(linked.parts.single().id) { it.withParameter("base", "8 mm") }
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(20.0, heightOf(evaluation, sketchedPost), 1e-9, "still on the plate's top")
        assertEquals("12 mm", (evaluation.solved.getValue(sketchedPost).definition as ExtrudeFeature).distance)
    }

    /** The parts with the post's top moved [distance] out by an extension: the part and the move. */
    private fun extended(distance: String = "2 mm"): Pair<Part, FeatureId> =
        part().adding("extension", FaceMoveFeature(FaceReference("${post.value}.top"), distance))

    @Test
    fun anExtensionLinkedToThePlatesTopBringsItsFaceThereInOneEvaluation() {
        val (part, extension) = extended()
        val document = thick(linking(Document.of(part), extension, plate), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, heightOf(evaluation, post), 1e-9, "the post's moved top on the plate's")
        assertEquals("16 mm", (evaluation.solved.getValue(extension).definition as FaceMoveFeature).distance)
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun aCutLinkedBelowItsFaceMovesItIn() {
        val (part, extension) = extended()
        val document = thick(linking(Document.of(part), extension, plate, offset = "-15 mm"), "21 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(6.0, heightOf(evaluation, post), 1e-9)
        assertEquals("-4 mm", (evaluation.solved.getValue(extension).definition as FaceMoveFeature).distance)
    }

    @Test
    fun aRectanglesHeightLinkedToAPlaceIsSolvedInOneEvaluation() {
        val document = thick(linking(Document.of(part()), post, plate, name = HandleNames.HEIGHT), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        val height = (evaluation.solved.getValue(post).definition as ExtrudeFeature).profile as ProfileDefinition.Rectangle
        assertEquals("20 mm", height.height, "its far side, along y, through the middle of the plate's top")
    }

    @Test
    fun aRectanglesNearSideLinkedToAPlaceMovesItsOriginWithIt() {
        val document = linking(Document.of(part()), post, second, name = HandleNames.WIDTH_START)
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        val solved = evaluation.solved.getValue(post).definition as ExtrudeFeature
        assertEquals("30 mm", (solved.profile as ProfileDefinition.Rectangle).width, "its far side stays at -20")
        assertEquals(listOf("-50 mm", "0 mm", "0 mm"), solved.origin, "its near side at the second's middle, x -50")
        assertEquals(-50.0, evaluation.bodies.getValue(BodyId(post.value)).bounds.min.x, 1e-9)
    }

    @Test
    fun aRadiusLinkedToAPlaceReachesItFromItsAxis() {
        val document = thick(linking(Document.of(part()), second, plate, name = HandleNames.RADIUS), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        val circle = (evaluation.solved.getValue(second).definition as ExtrudeFeature).profile as ProfileDefinition.Circle
        assertEquals("86.3134 mm", circle.radius, "from the axis at (-50, 5) out to the top's middle at (35, 20)")
    }

    @Test
    fun aPostStandingRaisedAndTurnedByItsOwnLocationIsSolvedWhereItStands() {
        val raised = part().updating(post) {
            it.copy(
                location = listOf("-30 mm", "0 mm", "5 mm"),
                origin = listOf("-30 mm", "0 mm", "0 mm"),
                rotation = listOf("0 deg", "0 deg", "90 deg"),
            )
        }
        val document = thick(linking(Document.of(raised), post, plate), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, heightOf(evaluation, post), 1e-9, "its top on the plate's, 5 mm up from where it is drawn")
        assertEquals("21 mm", (evaluation.solved.getValue(post).definition as ExtrudeFeature).distance)
    }

    /** The post given a place of its own: drawn at its origin, standing [location], turned by [rotation]. */
    private fun placed(location: List<String>, rotation: List<String> = listOf("0 deg", "0 deg", "0 deg")): Part = part().updating(post) {
        it.copy(location = location, origin = listOf("-30 mm", "0 mm", "0 mm"), rotation = rotation)
    }

    @Test
    fun aGrownPostsHeightLinkedToThePlatesTopIsOnItAfterOneEvaluation() {
        // Grown twice about its foot: each millimetre of its distance stands two millimetres tall, as does the offset.
        val grown = placed(listOf("-30 mm", "0 mm", "0 mm")).updating(post) { it.copy(scale = "2") }
        val document = thick(linking(Document.of(grown), post, plate, offset = "2 mm"), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(28.0, heightOf(evaluation, post), 1e-9, "its top 2 mm over the plate's")
        assertEquals("14 mm", (evaluation.solved.getValue(post).definition as ExtrudeFeature).distance)
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun aGrownPostsNearSideMovesItsOriginAsFarAsItIsMade() {
        // Grown twice about (-30, 0, 0): its near side at x -30, its far side at -10; the second's middle is at x -50.
        val grown = placed(listOf("-30 mm", "0 mm", "0 mm")).updating(post) { it.copy(scale = "2") }
        val document = linking(Document.of(grown), post, second, name = HandleNames.WIDTH_START)
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        val solved = evaluation.solved.getValue(post).definition as ExtrudeFeature
        assertEquals("20 mm", (solved.profile as ProfileDefinition.Rectangle).width)
        assertEquals(listOf("-40 mm", "0 mm", "0 mm"), solved.origin, "10 mm out as it is made, 20 mm where it stands")
        assertEquals(-50.0, evaluation.bodies.getValue(BodyId(post.value)).bounds.min.x, 1e-9)
    }

    /** [document] with [held]'s location along its own axes [names] linked to the top of [to], at the point [from] its origin. */
    private fun locating(
        document: Document,
        held: FeatureId,
        to: FeatureId,
        names: List<String>,
        from: List<Double> = emptyList(),
    ): Document {
        val part = document.parts.single()
        val anchor = topOf(part, Evaluator().evaluate(part), to)
        return document.linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(held), names, from), anchor))
    }

    @Test
    fun aPostsLocationLinkedToThePlatesTopBringsItThereInOneEvaluation() {
        val linked = locating(Document.of(placed(listOf("-30 mm", "0 mm", "5 mm"))), post, plate, listOf(HandleNames.LOCATION[2]))
        val document = thick(linked, "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, evaluation.bodies.getValue(BodyId(post.value)).bounds.min.z, 1e-9, "its origin, its foot, on the plate's top")
        assertEquals(listOf("-30 mm", "0 mm", "26 mm"), evaluation.solved.getValue(post).location, "only its z moved, as written")
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun aGrownOrReflectedPostsLocationIsSolvedAsAnyPostsIs() {
        val grown = placed(listOf("-30 mm", "0 mm", "5 mm")).updating(post) { it.copy(scale = "2") }
        val reflected = placed(listOf("-30 mm", "0 mm", "5 mm")).updating(post) {
            it.copy(mirroredIn = PlaneReference.Principal(SketchPlane.XY))
        }
        // Grown about its origin, its foot stays there; reflected in XY, it hangs from there.
        listOf(grown to 26.0, reflected to 16.0).forEach { (part, foot) ->
            val document = thick(locating(Document.of(part), post, plate, listOf(HandleNames.LOCATION[2])), "26 mm")
            val evaluation = Evaluator().evaluate(document, document.parts.single().id)
            assertEquals(foot, evaluation.bodies.getValue(BodyId(post.value)).bounds.min.z, 1e-9, "its origin on the plate's top")
            assertEquals(listOf("-30 mm", "0 mm", "26 mm"), evaluation.solved.getValue(post).location)
            assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
        }
    }

    @Test
    fun aPointOfATurnedPostHeldOnAllThreeAxesIsBroughtToItsPlace() {
        val turned = placed(listOf("-30 mm", "0 mm", "5 mm"), listOf("0 deg", "0 deg", "90 deg"))
        // The middle of its top, from its origin in its own axes as they are turned.
        val linked = locating(Document.of(turned), post, plate, HandleNames.LOCATION, from = listOf(5.0, 5.0, 10.0))
        val document = thick(linked, "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        val box = evaluation.bodies.getValue(BodyId(post.value)).bounds
        val top = Vec3((box.min.x + box.max.x) * 0.5, (box.min.y + box.max.y) * 0.5, box.max.z)
        assertTrue((top - Vec3(35.0, 20.0, 26.0)).length <= 1e-9, "the middle of its top at the plate top's, not $top")
        assertEquals(listOf("40 mm", "15 mm", "16 mm"), evaluation.solved.getValue(post).location)
    }

    @Test
    fun aPostStandingAsItWasMadeIsGivenItsMiddleAndBroughtToItsPlaceInOneEvaluation() {
        val document = thick(locating(Document.of(part()), post, plate, listOf(HandleNames.LOCATION[2])), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        val placed = evaluation.solved.getValue(post)
        // Drawn from (-30, 0, 0) 10 mm each way: its handle at its middle, (-25, 5, 5), brought onto the top.
        assertEquals(listOf("-25 mm", "5 mm", "5 mm"), placed.origin, "its middle its own origin")
        assertEquals(listOf("-25 mm", "5 mm", "26 mm"), placed.location)
        assertEquals(31.0, heightOf(evaluation, post), 1e-9)
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun aGrownPostStandingAsMadeHasItsLocationSolvedFromWhereItGrowsAbout() {
        val grown = part().updating(post) { it.copy(scale = "2") }
        val document = thick(locating(Document.of(grown), post, plate, listOf(HandleNames.LOCATION[2])), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(listOf("0 mm", "0 mm", "26 mm"), evaluation.solved.getValue(post).location, "its origin, the part's zero, on the top")
        assertEquals(46.0, heightOf(evaluation, post), 1e-9, "grown to 20 mm tall about its origin")
    }

    /** The plate, and a post held by an element standing at [location], drawn at the element's origin, (-30, 0, 0). */
    private fun heldByElement(location: List<String>): Pair<Part, ElementId> {
        val (withElement, element) = Part().withParameter("thickness", "20 mm")
            .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")).first
            .addingElement("holder")
        val placed = withElement.copy(
            elements = withElement.elements.map {
                if (it.id == element) it.copy(location = location, origin = listOf("-30 mm", "0 mm", "0 mm")) else it
            },
        )
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val post = ExtrudeFeature(square, "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm"))
        return placed.adding("post", post, element = element).first to element
    }

    /** [document] with [element]'s location along z linked to the top of the plate. */
    private fun elementOnPlate(document: Document, element: ElementId): Document {
        val part = document.parts.single()
        val anchor = topOf(part, Evaluator().evaluate(part), plate)
        val handle = SnappedHandle(part.id, HandleOwner.Element(element), listOf(HandleNames.LOCATION[2]))
        return document.linkingSnap(SnapLink(handle, anchor))
    }

    @Test
    fun anElementsLocationLinkedToThePlatesTopBringsWhatItHoldsThereInOneEvaluation() {
        val (part, element) = heldByElement(listOf("-30 mm", "0 mm", "5 mm"))
        val document = thick(elementOnPlate(Document.of(part), element), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, evaluation.bodies.getValue(BodyId(post.value)).bounds.min.z, 1e-9, "the post's foot on the plate's top")
        assertEquals(listOf("-30 mm", "0 mm", "26 mm"), evaluation.links.elements.getValue(element).location)
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
        val written = document.parts.single().solvedAs(evaluation)
        assertEquals(listOf("-30 mm", "0 mm", "26 mm"), written.elementsById.getValue(element).location, "written into the part")
    }

    @Test
    fun placingAnElementAnewComputesNoMoreThanEvaluatingItWhereItEndsUp() {
        val (part, element) = heldByElement(listOf("-30 mm", "0 mm", "5 mm"))
        val linked = elementOnPlate(Document.of(part), element)
        val id = linked.parts.single().id
        fun computed(next: Document): Int {
            val evaluator = Evaluator()
            evaluator.evaluate(linked, id)
            val before = evaluator.computations
            evaluator.evaluate(next, id)
            return evaluator.computations - before
        }
        val thickened = thick(linked, "26 mm")
        val solved = computed(thickened)
        val alreadyThere = thickened.updatingPart(id) { held ->
            held.copy(elements = held.elements.map { if (it.id == element) it.copy(location = listOf("-30 mm", "0 mm", "26 mm")) else it })
        }
        assertEquals(computed(alreadyThere), solved, "the run placing it anew takes what came before it from the caches")
    }

    @Test
    fun anElementStandingAsItWasMadeIsGivenItsMiddleAndBroughtToItsPlaceInOneEvaluation() {
        val (part, element) = heldByElement(listOf("-30 mm", "0 mm", "5 mm"))
        val asMade = part.copy(
            elements = part.elements.map {
                it.copy(location = listOf("0 mm", "0 mm", "0 mm"), origin = listOf("0 mm", "0 mm", "0 mm"))
            },
        )
        val document = thick(elementOnPlate(Document.of(asMade), element), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        // What it holds, drawn from (-30, 0, 0) 10 mm each way: its handle at the middle, (-25, 5, 5), brought onto the top.
        val placed = evaluation.links.elements.getValue(element)
        assertEquals(listOf("-25 mm", "5 mm", "5 mm"), placed.origin, "its middle its own origin")
        assertEquals(listOf("-25 mm", "5 mm", "26 mm"), placed.location)
        assertEquals(21.0, evaluation.bodies.getValue(BodyId(post.value)).bounds.min.z, 1e-9)
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    /** [heldByElement]'s part with its element turned by [rotation] about its origin, and the second post beside it, outside it. */
    private fun turnedHolder(rotation: List<String>): Part {
        val (part, element) = heldByElement(listOf("-30 mm", "0 mm", "0 mm"))
        val turned = part.copy(elements = part.elements.map { if (it.id == element) it.copy(rotation = rotation) else it })
        return turned.adding(
            "second",
            ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "10 mm", origin = listOf("-50 mm", "5 mm", "0 mm")),
        ).first
    }

    @Test
    fun aPostWithinATurnedElementLinkedToThePlatesTopIsOnItAfterOneEvaluation() {
        val document = thick(linking(Document.of(turnedHolder(listOf("0 deg", "0 deg", "90 deg"))), post, plate), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, heightOf(evaluation, post), 1e-9, "the post's top on the plate's")
        assertEquals("26 mm", (evaluation.solved.getValue(post).definition as ExtrudeFeature).distance)
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun aNearSideWithinATurnedElementMovesTheOriginAlongTheElementsOwnAxis() {
        // Turned a quarter about Z, the post's own x runs along the part's y: its near side, at y 0, faces -y.
        val document = linking(Document.of(turnedHolder(listOf("0 deg", "0 deg", "90 deg"))), post, second, name = HandleNames.WIDTH_START)
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        val solved = evaluation.solved.getValue(post).definition as ExtrudeFeature
        assertEquals("5 mm", (solved.profile as ProfileDefinition.Rectangle).width, "its far side stays at y 10")
        assertEquals(listOf("-25 mm", "0 mm", "0 mm"), solved.origin, "its near side at the second's middle, y 5")
        assertEquals(5.0, evaluation.bodies.getValue(BodyId(post.value)).bounds.min.y, 1e-9)
    }

    @Test
    fun aPostWithinAnElementTurnedOnItsSideIsSolvedAlongWhereItsSweepPoints() {
        // Turned a quarter about X, the post's sweep runs along the part's -y: its height, its own y, runs up z.
        val document =
            thick(linking(Document.of(turnedHolder(listOf("90 deg", "0 deg", "0 deg"))), post, plate, name = HandleNames.HEIGHT), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        val solved = evaluation.solved.getValue(post).definition as ExtrudeFeature
        assertEquals("26 mm", (solved.profile as ProfileDefinition.Rectangle).height, "its far side on the plate's top")
        assertEquals(26.0, heightOf(evaluation, post), 1e-9)
    }

    @Test
    fun aPostWithinAnElementLinkedToThePlatesTopIsOnItAfterOneEvaluationAtEachStep() {
        val (part, _) = heldByElement(listOf("-30 mm", "0 mm", "5 mm"))
        val linked = linking(Document.of(part), post, plate)
        val evaluator = Evaluator()
        // The same evaluator at each step, as a drag is: what the element makes is kept by where the place is, too.
        listOf("24 mm", "26 mm", "24 mm").forEach { thickness ->
            val document = thick(linked, thickness)
            val evaluation = evaluator.evaluate(document, document.parts.single().id)
            val top = thickness.removeSuffix(" mm").toDouble()
            assertEquals(top, heightOf(evaluation, post), 1e-9, "the post's top on the plate's at $thickness")
            assertEquals("${(top - 5).toInt()} mm", (evaluation.solved.getValue(post).definition as ExtrudeFeature).distance)
            assertEquals(1, evaluation.links.held.size)
        }
    }

    @Test
    fun aFacesLocationHeldByItsExtensionIsBroughtToThePlatesTopInOneEvaluation() {
        val (part, extension) = extended("0 mm")
        val top = FaceReference("${post.value}.top")
        val document = Document.of(part).let { held ->
            val anchor = topOf(part, Evaluator().evaluate(part), plate)
            val handle = SnappedHandle(part.id, HandleOwner.Face(top), listOf(HandleNames.LOCATION[2]))
            thick(held.linkingSnap(SnapLink(handle, anchor)), "26 mm")
        }
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, heightOf(evaluation, post), 1e-9, "the post's top carried onto the plate's")
        val moved = evaluation.solved.getValue(extension).definition as FaceMoveFeature
        assertEquals(listOf(FaceLocation(top, listOf("0 mm", "0 mm", "16 mm"))), moved.locations)
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    /** [part] with the post's top linked by [names] of its own place to the plate's top as it is first made. */
    private fun postTopLinked(part: Part, names: List<String>): Document {
        val handle = SnappedHandle(part.id, HandleOwner.Face(postTop), names)
        return Document.of(part).linkingSnap(SnapLink(handle, topOf(part, Evaluator().evaluate(part), plate)))
    }

    private val postTop = FaceReference("${post.value}.top")

    @Test
    fun aFacesLocationHeldByWhatMadeItIsBroughtToThePlatesTopInOneEvaluation() {
        val document = thick(postTopLinked(part(), listOf(HandleNames.LOCATION[2])), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, heightOf(evaluation, post), 1e-9, "the post's top carried onto the plate's")
        val located = evaluation.solved.getValue(post)
        assertEquals(listOf(FaceLocation(postTop, listOf("0 mm", "0 mm", "16 mm"))), located.faceLocations, "held by the post itself")
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
        assertEquals(part().features.size, document.parts.single().solvedAs(evaluation).features.size, "no feature added")
    }

    @Test
    fun locatingAFaceByWhatMadeItComputesOnlyThatFeatureTwice() {
        val linked = postTopLinked(part(), listOf(HandleNames.LOCATION[2]))
        val id = linked.parts.single().id
        fun computed(next: Document): Int {
            val evaluator = Evaluator()
            evaluator.evaluate(linked, id)
            val before = evaluator.computations
            evaluator.evaluate(next, id)
            return evaluator.computations - before
        }
        val thickened = thick(linked, "26 mm")
        val alreadyThere = thickened.updatingPart(id) { held ->
            held.updating(post) { it.copy(faceLocations = listOf(FaceLocation(postTop, listOf("0 mm", "0 mm", "16 mm")))) }
        }
        // The post made as written, then where the link puts it; as written it may still be kept from the evaluation before.
        val more = computed(thickened) - computed(alreadyThere)
        assertTrue(more in 0..1, "the post computed $more times more than where it is already where the link puts it")
    }

    /** The post standing upside down, turned half about X, its top 30 mm up facing down, its foot at 40 mm. */
    private fun upsideDown(part: Part = part()): Part = part.updating(post) {
        it.copy(
            location = listOf("-30 mm", "0 mm", "40 mm"),
            origin = listOf("-30 mm", "0 mm", "0 mm"),
            rotation = listOf("180 deg", "0 deg", "0 deg"),
        )
    }

    private fun footOf(evaluation: Evaluation, maker: FeatureId) = evaluation.bodies.getValue(BodyId(maker.value)).bounds.min.z

    @Test
    fun aFacesLocationHeldByAPostTurnedByItsOwnRotationIsBroughtToThePlatesTopInOneEvaluation() {
        val document = thick(postTopLinked(upsideDown(), listOf(HandleNames.LOCATION[2])), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, footOf(evaluation, post), 1e-9, "the post's top, facing down, carried onto the plate's")
        // Written where the post makes it: down 4 mm as it stands is up 4 mm as it is made.
        assertEquals(listOf(FaceLocation(postTop, listOf("0 mm", "0 mm", "4 mm"))), evaluation.solved.getValue(post).faceLocations)
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun aFaceOfAPostTurnedByItsOwnRotationLinkedParallelTurnsInOneEvaluation() {
        val linked = postTopLinked(upsideDown(tilted()), listOf(HandleNames.FACING))
        val document = linked.updatingPart(linked.parts.single().id) { it.withParameter("tilt", "5 deg") }
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(0.0, (normalOf(evaluation, post, "top") cross normalOf(evaluation, plate, "top")).length, 1e-9, "parallel")
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    /** The plate and a post held by an element standing upside down, turned half about X, the post's top 30 mm up facing down. */
    private fun upsideDownElement(): Part {
        val (part, element) = heldByElement(listOf("-30 mm", "0 mm", "40 mm"))
        return part.copy(
            elements = part.elements.map {
                if (it.id ==
                    element
                ) {
                    it.copy(rotation = listOf("180 deg", "0 deg", "0 deg"))
                } else {
                    it
                }
            },
        )
    }

    @Test
    fun aFacesLocationHeldByItsExtensionWithinATurnedElementIsBroughtToThePlatesTopInOneEvaluation() {
        val (held, extension) = upsideDownElement().let { part ->
            part.adding("extension", FaceMoveFeature(postTop, "0 mm"), element = part.features.last().element)
        }
        val document = thick(postTopLinked(held, listOf(HandleNames.LOCATION[2])), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, footOf(evaluation, post), 1e-9, "the post's top, facing down, carried onto the plate's")
        val moved = evaluation.solved.getValue(extension).definition as FaceMoveFeature
        assertEquals(listOf(FaceLocation(postTop, listOf("0 mm", "0 mm", "4 mm"))), moved.locations, "in the element's own coordinates")
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun aPostsLocationWithinATurnedElementIsSolvedAlongItsOwnAxes() {
        val placed = upsideDownElement().updating(post) {
            it.copy(location = listOf("-30 mm", "0 mm", "0 mm"), origin = listOf("-30 mm", "0 mm", "0 mm"))
        }
        val document = thick(locating(Document.of(placed), post, plate, listOf(HandleNames.LOCATION[2])), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        // Its own z runs down: its origin, at its foot 40 mm up, brought down onto the top, 14 mm along it.
        assertEquals(listOf("-30 mm", "0 mm", "14 mm"), evaluation.solved.getValue(post).location)
        assertEquals(26.0, heightOf(evaluation, post), 1e-9)
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    /** The part with the plate's top turned by the parameter tilt about a line along Y across its middle. */
    private fun tilted(): Part = part().withParameter("tilt", "0 deg").let { part ->
        val turn =
            FaceRotation(FaceReference("${plate.value}.top"), RotationAxis.Fixed(listOf(35.0, 0.0, 20.0), listOf(0.0, 1.0, 0.0)), "tilt")
        part.updating(plate) { it.copy(faceRotations = listOf(turn)) }
    }

    private fun normalOf(evaluation: Evaluation, maker: FeatureId, face: String): Vec3 =
        evaluation.bodies.getValue(BodyId(maker.value)).faces.single { it.name.value == "${maker.value}.$face" }.let { found ->
            found.normalAt(found.edges.first().startVertex.position).normalized()
        }

    @Test
    fun aFaceLinkedParallelTurnsWithTheFaceItFacesInOneEvaluation() {
        val linked = postTopLinked(tilted(), listOf(HandleNames.FACING))
        val document = linked.updatingPart(linked.parts.single().id) { it.withParameter("tilt", "5 deg") }
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        val plateTop = normalOf(evaluation, plate, "top")
        assertTrue(plateTop.z < 0.999, "the plate's top turned")
        assertEquals(0.0, (normalOf(evaluation, post, "top") cross plateTop).length, 1e-9, "the post's top parallel to it")
        assertEquals(1, evaluation.solved.getValue(post).faceRotations.size, "the turn held by the post itself")
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun aFaceLinkedParallelAndParallelAlreadyChangesNothing() {
        val document = postTopLinked(tilted(), listOf(HandleNames.FACING))
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertTrue(evaluation.solved.isEmpty(), "nothing to turn")
        assertEquals(1, evaluation.links.held.size, "held as it stands")
    }

    @Test
    fun aFaceLinkedParallelHeldByItsExtensionTurnsInOneEvaluation() {
        val (part, extension) = extended("2 mm")
        val tilt =
            FaceRotation(FaceReference("${plate.value}.top"), RotationAxis.Fixed(listOf(35.0, 0.0, 20.0), listOf(0.0, 1.0, 0.0)), "tilt")
        val turnable = part.withParameter("tilt", "0 deg").updating(plate) { it.copy(faceRotations = listOf(tilt)) }
        val linked = postTopLinked(turnable, listOf(HandleNames.FACING))
        val document = linked.updatingPart(linked.parts.single().id) { it.withParameter("tilt", "-7 deg") }
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(0.0, (normalOf(evaluation, post, "top") cross normalOf(evaluation, plate, "top")).length, 1e-9)
        assertEquals(1, (evaluation.solved.getValue(extension).definition as FaceMoveFeature).rotations.size, "held by the extension")
        assertEquals(1, evaluation.links.held.size)
    }
}
