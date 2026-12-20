package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Interference
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.addingAssembly
import dittocad.viewport.Annotation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Parts placed into each other's space: warned of, and drawn in the warning colour where they overlap, out of the pointer's reach. */
class CollisionTest {
    private val p2 = PartId("P2")

    // Two 10 mm cubes, the second placed half into the first.
    private val document = Document().updatingPart(PartId("P1")) {
        it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
    }.addingPart("Other").let { (two, other) ->
        two.updatingPart(other) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
    }.let { Joining.placing(it, mapOf(p2 to Transform.translation(Vec3(5.0, 0.0, 0.0)))) }

    // Tests evaluate on their own thread, with nothing beside it: the collisions are searched for when asked.
    private val session = Session(document, "colliding").also {
        it.view.enterPart(null)
        it.searchCollisions()
    }

    /**
     * Opening a document waits for no collision: where nothing runs beside the engine, as in the browser or a check that
     * evaluates as it asks, the search is left until asked, and the opening runs no intersection of two parts. Wabeco,
     * opened as 58 parts, waited minutes on its touching parts' intersections, one of them 65 s.
     */
    @Test
    fun anOpeningRunsNoIntersectionOfItsParts() {
        val before = Booleans.runs
        val opened = Session(document, "opened")
        assertEquals(before, Booleans.runs, "no Boolean run to open the document")
        assertEquals(emptyList(), opened.collisions(), "none found yet")
        opened.searchCollisions()
        assertEquals(1, opened.collisions().size, "found when asked")
    }

    /**
     * A part deleted before the search for collisions runs again: the warnings, the collisions and the pairs not compared are
     * of the parts the document still has. A warning of the collision found before named the deleted part and failed the
     * window's composition, which froze the window ("no part P10", deleting assemblies in Support Wabeco).
     */
    @Test
    fun aPartDeletedBeforeTheNextSearchIsNamedByNoWarning() {
        val three = document.addingPart("Third").let { (more, third) ->
            more.updatingPart(third) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
                .let { Joining.placing(it, mapOf(third to Transform.translation(Vec3(0.0, 5.0, 0.0)))) }
        }
        val crowded = Session(three, "crowded").also {
            it.view.enterPart(null)
            it.searchCollisions()
        }
        assertEquals(3, crowded.collisions().size, "found before the delete")
        // As in the window, the collisions found before stand until the search behind the engine ends again.
        val found = crowded.colliding
        crowded.changeDocument(crowded.document.removingPart(p2))
        crowded.colliding = found
        assertTrue(crowded.collisions().none { p2 in setOf(it.a, it.b) }, "none of a part deleted")
        assertTrue(crowded.uncompared().none { p2 in setOf(it.a, it.b) }, "no pair of a part deleted")
        assertTrue(crowded.warnings().none { "Other" in it.words }, "no warning of a part deleted: ${crowded.warnings().map { it.words }}")
    }

    @Test
    fun aCollisionPickedFromTheWarningsPicksItsTwoPartsFramesThemAndDrawsItsOverlapAlone() {
        // A third cube placed half into the first the other way: three pairs collision.
        val three = document.addingPart("Third").let { (more, third) ->
            more.updatingPart(third) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
                .let { Joining.placing(it, mapOf(third to Transform.translation(Vec3(0.0, 5.0, 0.0)))) }
        }
        val crowded = Session(three, "crowded").also {
            it.view.enterPart(null)
            it.searchCollisions()
        }
        assertEquals(3, crowded.collisions().size)
        assertEquals(emptyList(), crowded.collisionBodies(), "no overlap drawn while no warning is picked")
        val first = crowded.collisions().single { setOf(it.a, it.b) == setOf(PartId("P1"), p2) }
        val warning = crowded.warnings().single { it.words == crowded.collisionInWords(first) }
        assertEquals(crowded.collisionInWords(first), "Part 1 and Other overlap by ${Units.shown.volume(500.0)}")
        val before = crowded.view.camera
        assertNotNull(warning.pick).invoke()
        assertEquals(first, crowded.pickedCollision())
        assertTrue(crowded.view.camera != before, "framed")
        val drawn = crowded.collisionBodies()
        assertTrue(
            drawn.isNotEmpty() && drawn.all {
                it.id.startsWith("$COLLISION${crowded.colliding?.collisions?.indexOf(first)}.")
            },
            "its overlap alone",
        )
    }

    @Test
    fun cubesPlacedHalfIntoEachOtherCollideAndTheOverlapIsDrawnOnlyPickedAndNeverPicked() {
        assertEquals(listOf("Part 1 and Other overlap by ${Units.shown.volume(500.0)}"), session.collisionsOf(p2))
        assertTrue(session.view.shown.faces.none { colliding(it.body) }, "not drawn while not picked")
        session.showCollision(session.collisions().single())
        val overlap = session.view.shown.faces.filter { colliding(it.body) }
        assertTrue(overlap.isNotEmpty(), "drawn once picked")
        assertTrue(overlap.none { session.view.reaches(it) }, "not picked")
        assertFalse(session.view.inPart)
    }

    /**
     * The kernel's intersections run on the evaluation's worker alone: drawing the parts whole, their collisions said and
     * drawn, hovering and asking what can move run no Boolean (Wabeco, opened as parts, froze the window in them).
     */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun noBooleanRunsOnTheInterfaceThread() = uiTest {
        val before = Booleans.runs
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val view = onNodeWithContentDescription("model view")
        val centre = view.fetchSemanticsNode().size.let { Offset(it.width / 2f, it.height / 2f) }
        repeat(FRAMES) {
            view.performMouseInput { moveTo(centre + Offset(it * STEP, 0f)) }
            mainClock.advanceTimeByFrame()
            session.view.shown
            session.collisionsOf(null)
        }
        waitForIdle()
        assertEquals(1, session.collisions().size, "the collision found as the parts were made")
        assertEquals(before, Booleans.runs, "no Boolean run as the window drew, hovered and asked")
    }

    // A third cube placed half into the first the other way: three pairs collision.
    private val three = document.addingPart("Third").let { (more, third) ->
        more.updatingPart(third) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
            .let { Joining.placing(it, mapOf(third to Transform.translation(Vec3(0.0, 5.0, 0.0)))) }
    }

    /**
     * The search runs once for each change of the model, then stops: a pair of two parts unchanged, standing where they
     * stood, keeps its answer. Moving one part of three asks its two pairs and not the third; moving it clear asks none;
     * turning the view asks none. On Wabeco the search began again whole at every edit and kept most of a core busy
     * for minutes, the view turning meanwhile.
     */
    @Test
    fun onlyThePairsOfWhatChangedAreAskedAgainAndTurningTheViewAsksNone() {
        val crowded = Session(three, "crowded").also {
            it.view.enterPart(null)
            it.searchCollisions()
        }
        val third = crowded.document.parts.last().id
        assertEquals(3, crowded.collisions().size)
        val found = crowded.colliding
        val settled = Booleans.runs

        crowded.view.turning = Vec3(1.0, 1.0, 0.0)
        crowded.view.shown
        assertNull(crowded.collisionSearch, "no search left by a view turned")
        assertEquals(settled, Booleans.runs, "turning the view runs no Boolean")
        assertSame(found, crowded.colliding)

        crowded.changeDocument(Joining.placing(crowded.document, mapOf(third to Transform.translation(Vec3(0.0, 6.0, 0.0)))))
        crowded.searchCollisions()
        assertEquals(settled + 2, Booleans.runs, "the moved part's two pairs, and not the pair that stood")
        assertEquals(3, crowded.collisions().size)

        crowded.changeDocument(Joining.placing(crowded.document, mapOf(third to Transform.translation(Vec3(0.0, 60.0, 0.0)))))
        assertNull(crowded.collisionSearch, "moved clear, no pair is left to ask")
        assertEquals(settled + 2, Booleans.runs)
        assertEquals(listOf("Part 1 and Other overlap by ${Units.shown.volume(500.0)}"), crowded.collisionsOf(null))
    }

    /**
     * A pair the kernel needs long for does not hold up the pairs after it: the pairs are asked in the order of the work
     * each is likely to take, read from their faces before any is asked, the least first, and each once, to its end. A
     * pair given a budget of the kernel's work and asked again to its end after the others did its first work twice.
     */
    @Test
    fun theCheapestPairsAreAskedFirstAndEachOnce() {
        // A prism of many sides placed into both cubes: its two pairs meet many more faces than the cubes' pair does.
        val crowded = document.addingPart("Prism").let { (more, prism) ->
            more.updatingPart(prism) { it.adding("prism", ExtrudeFeature(ProfileDefinition.Polygon("6 mm", "48"), "10 mm")).first }
                .let { Joining.placing(it, mapOf(prism to Transform.translation(Vec3(5.0, 5.0, 5.0)))) }
        }
        val opened = Session(crowded, "cheapest first")
        val evaluationOf = { id: PartId -> opened.resultOf(id).evaluation }
        val placing = assertNotNull(opened.placing)
        val candidates = Interference.candidates(opened.document, { evaluationOf(it).bodies.values }, placing.joined.placements)
        val likely = candidates.pairs.associateWith(candidates::likelyWork)
        val cubes = PartId("P1") to p2
        assertEquals(3, likely.size)
        assertTrue(likely.all { (pair, work) -> pair == cubes || work > likely.getValue(cubes) }, "the cubes' pair the least: $likely")
        val search = Colliding.Search(opened.document, evaluationOf, placing, before = null)
        search.step()
        assertEquals(listOf(cubes), search.found().collisions.map { it.a to it.b }, "the cubes' pair answered first")
        while (!search.done) search.step()
        assertEquals(3, search.asked, "each pair asked once")
        assertEquals(3, search.found().collisions.size)
        assertEquals(emptyList(), search.found().uncompared)
    }

    /**
     * A search made finds nothing until its first step, which runs behind the engine: the window that makes it as an
     * evaluation comes in finds no pair (the RC buggy's took a gigabyte in that frame), and one dropped first never does.
     */
    @Test
    fun aSearchFindsItsPairsAtItsFirstStepNotWhereItIsMade() {
        val opened = Session(three, "behind")
        val search = Colliding.Search(opened.document, { opened.resultOf(it).evaluation }, assertNotNull(opened.placing), before = null)
        assertFalse(search.begun, "nothing found where it is made")
        assertNull(search.soFar(), "and what it began from handed on")
        search.step()
        assertTrue(search.begun, "its pairs found at its first step")
        val dropped = Colliding.Search(opened.document, { opened.resultOf(it).evaluation }, assertNotNull(opened.placing), before = null)
        dropped.drop()
        dropped.step()
        assertFalse(dropped.begun, "nor ever, dropped first")
    }

    /** A collision shows as soon as its pair is answered, before the other pairs are asked; a pair answered clear shows nothing anew. */
    @Test
    fun aCollisionShowsAsSoonAsItIsFound() {
        val opened = Session(three, "at once")
        val search = Colliding.Search(opened.document, { opened.resultOf(it).evaluation }, assertNotNull(opened.placing), before = null)
        search.step()
        assertTrue(!search.settling, "two pairs still to ask")
        val first = assertNotNull(search.toShow(null), "the first collision, shown at once")
        assertEquals(1, first.collisions.size)
        assertNull(search.toShow(first), "nothing new to show for what is shown")
        // Asked again with no pair answered since, it looks over no pair's answer: the window asks after each pair.
        val looked = search.looked
        repeat(3) { assertNull(search.toShow(first), "still nothing new") }
        assertEquals(looked, search.looked, "nothing found since: what is found is not made again")
        search.step()
        assertEquals(2, assertNotNull(search.toShow(first), "the second collision, shown once found").collisions.size)
    }

    /** A search dropped stops, the pair it is in the middle of included, and a later one stands for it. */
    @Test
    fun aSearchDroppedAsksNoMore() {
        val opened = Session(three, "dropped")
        val search = Colliding.Search(opened.document, { opened.resultOf(it).evaluation }, assertNotNull(opened.placing), before = null)
        search.step()
        search.drop()
        assertTrue(search.done)
        val before = Booleans.runs
        search.step()
        assertEquals(before, Booleans.runs, "no pair asked once dropped")
        assertEquals(1, search.found().collisions.size, "what was found before it was dropped")
    }

    /**
     * An edit made while the search runs drops it, but not what it found: the next search starts from the pairs it had
     * answered, of parts unchanged and standing where they stood. Before, it started from the collisions last shown, so
     * every pair answered since was asked again, and edits made faster than the search finished kept it from finishing.
     */
    @Test
    fun anEditWhileTheSearchRunsKeepsThePairsItAnswered() {
        val behind = Behind()
        val crowded = Session(three, "edited midway", evaluations = behind).also { it.view.enterPart(null) }
        val start = Booleans.runs
        behind.waiting.removeFirst()()
        assertEquals(
            1,
            crowded.collisionPairsAsked + (crowded.collisionSearch?.asked ?: 0),
            "one pair answered",
        )
        val answered = crowded.collisions().single().let { setOf(it.a, it.b) }
        // The part of no pair answered is moved: the edit leaves the pair answered be.
        val third = crowded.document.parts.single { it.id !in answered }.id
        val at = assertNotNull(crowded.placing).joined.placements[third] ?: Transform.IDENTITY
        crowded.changeDocument(Joining.placing(crowded.document, mapOf(third to (Transform.translation(Vec3(0.0, 1.0, 0.0)) after at))))
        while (behind.waiting.isNotEmpty()) behind.waiting.removeFirst()()
        // Each collision is told from the meshes, then measured: the pair told before the edit is only measured.
        assertEquals(1 + 2 + 3, crowded.collisionPairsAsked, "the moved part's two pairs, and not the pair answered before the edit")
        assertEquals(start + 3, Booleans.runs, "each collision measured once")
        assertEquals(3, crowded.collisions().size)
    }

    /** The collisions a drag keeps while it goes on are found again once it ends: parts dragged apart collision no longer. */
    @Test
    fun collisionsAreFoundAgainOnceADragEnds() {
        val drag = { to: Double ->
            session.beginGesture()
            session.changeDocument(Joining.placing(session.document, mapOf(p2 to Transform.translation(Vec3(to, 0.0, 0.0)))))
            assertEquals(emptyList(), session.collisions(), "none said while the drag goes on")
            session.endGesture()
            session.searchCollisions()
        }
        drag(20.0)
        assertEquals(emptyList(), session.collisions(), "dragged clear")
        drag(5.0)
        assertEquals(listOf("Part 1 and Other overlap by ${Units.shown.volume(500.0)}"), session.collisionsOf(p2), "dragged back")
    }

    private companion object {
        const val FRAMES = 8
        const val STEP = 9f
    }

    /** A collision is a warning, never written on the model: with nothing picked, its part picked, or its two parts (regression case 573). */
    @Test
    fun aCollisionIsNeverWrittenOnTheModel() {
        val words = session.collisionInWords(session.collisions().single())
        listOf(
            Selection.Empty,
            Selection.Part(p2),
            Selection.Rows(listOf(Selection.Part(PartId("P1")), Selection.Part(p2))),
        ).forEach { picked ->
            session.view.select(picked)
            assertTrue(
                annotationsOf(session).filterIsInstance<Annotation.Note>().none {
                    it.text == words
                },
                "not written with $picked picked",
            )
        }
        assertEquals(listOf(words), session.warnings().map { it.words })
    }

    /**
     * A part whose overlaps are meant, a press fit or a spring, is left out of the check for overlaps: none of its pairs
     * is looked for, so it costs nothing, and none is warned of; the setting is one step to undo and is kept in the file,
     * and an instance follows its source.
     */
    @Test
    fun aPartLeftOutOfTheOverlapCheckIsNeverLookedFor() {
        session.ignoreOverlaps(p2, true)
        session.searchCollisions()
        assertEquals(emptyList(), session.warnings())
        assertTrue(session.colliding?.collisions.orEmpty().none { p2 == it.a || p2 == it.b }, "never looked for")
        assertEquals("Skip overlaps of Other", session.undoSteps.first())
        val reopened = Session(DocumentFormat.decode(DocumentFormat.encode(session.document)), "reopened").also {
            it.view.enterPart(null)
            it.searchCollisions()
        }
        assertTrue(reopened.document.part(p2).ignoreOverlaps, "kept in the file")
        assertEquals(emptyList(), reopened.collisions())
        session.undo()
        session.searchCollisions()
        assertEquals(1, session.warnings().size, "undone, looked for and warned of again")
        // An instance of the part follows it.
        session.instancePart(p2)
        val instance = session.document.parts.single { it.link?.source == p2 }.id
        session.ignoreOverlaps(p2, true)
        assertTrue(session.ignoresOverlaps(instance))
    }

    /**
     * The check for overlaps switched off in the settings, or on the document, looks for none and warns of none; on
     * again, it looks again. The document's switch is one step to undo and is kept in the file (owner, 2026-12-01).
     */
    @Test
    fun theOverlapCheckSwitchedOffLooksForNone() {
        assertEquals(1, session.warnings().size, "warned of while on")
        session.checksCollisions = false
        assertEquals(null, session.colliding, "off in the settings: none looked for")
        assertEquals(emptyList(), session.warnings())
        session.checksCollisions = true
        session.searchCollisions()
        assertEquals(1, session.warnings().size, "on again, looked for again")
        session.checkOverlaps(false)
        session.searchCollisions()
        assertEquals(null, session.colliding, "off on the document: none looked for")
        assertEquals("Skip overlap check", session.undoSteps.first())
        assertTrue(DocumentFormat.decode(DocumentFormat.encode(session.document)).ignoreOverlaps, "kept in the file")
        session.undo()
        session.searchCollisions()
        assertEquals(1, session.warnings().size, "undone, looked for again")
    }

    /** Work behind the engine, kept to be run a step at a time as the window would between frames. */
    private class Behind : Evaluations {
        val waiting = ArrayDeque<() -> Unit>()

        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = done(Result.success(work()))

        override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) {
            waiting.addLast { done(work()) }
        }

        override val hasBesides: Boolean get() = true
    }

    /**
     * A search going on behind the engine makes no drawing anew: on Support Wabeco each pair asked made the view's
     * drawing again, frame after frame, while its heavy pairs ran. Only the overlap of the collision picked is drawn, made
     * again where it changed.
     */
    @Test
    fun aSearchGoingOnMakesNoDrawingAnew() {
        val behind = Behind()
        val crowded = Session(three, "searching", evaluations = behind).also { it.view.enterPart(null) }
        val first = crowded.view.drawing
        var steps = 0
        while (behind.waiting.isNotEmpty()) {
            behind.waiting.removeFirst()()
            steps++
            assertSame(first, crowded.view.drawing, "step $steps made the drawing anew")
        }
        assertTrue(steps >= 3, "each pair asked a step at a time")
        assertEquals(3, crowded.collisions().size)
        // Its overlap drawn once a collision is picked, and the same drawing while nothing changes.
        crowded.showCollision(crowded.collisions().first())
        val picked = crowded.view.drawing
        assertTrue(picked !== first && picked.scene.bodies.any { colliding(it.id) })
        assertSame(picked, crowded.view.drawing)
    }

    /**
     * The document's overlap warning threshold, typed in its inspector as a length: the half-cube overlap, 2.5 mm thick
     * on average, is no warning under a threshold of 2.6 mm, but counted at the list's foot; one step to undo.
     */
    @Test
    fun anOverlapNoThickerThanTheThresholdIsNoWarningButIsCounted() {
        assertEquals(1, session.warnings().size, "at 0 mm, every overlap")
        session.setOverlapThreshold("2.6 mm")
        session.searchCollisions()
        assertEquals(emptyList(), session.warnings().map { it.words })
        assertEquals(1, session.thinnerCollisions())
        assertEquals("Set overlap warning threshold to 2.6 mm", session.undoSteps.first())
        session.undo()
        session.searchCollisions()
        assertEquals(1, session.warnings().size, "undone")
        assertEquals(0, session.thinnerCollisions())
    }

    /**
     * An overlap no thicker than the threshold is listed at the warnings' foot by its two parts, as a warning is, and
     * picking it picks the two parts, frames them and draws their overlap, though it is no warning.
     */
    @Test
    fun anOverlapNoThickerThanTheThresholdIsListedByItsPartsAndPicked() {
        session.setOverlapThreshold("2.6 mm")
        session.searchCollisions()
        val thinner = session.thinnerOverlaps().single()
        val row = session.thinnerRows().single()
        assertEquals("Part 1 and Other overlap by ${Units.shown.volume(500.0)}", row.words)
        assertEquals(emptyList(), session.collisionBodies(), "nothing drawn before it is picked")
        // Panned off the two parts, which the view frames as it opens, so framing them shows.
        session.view.camera = session.view.camera.panned(400.0, 0.0, 800)
        val before = session.view.camera
        assertNotNull(row.pick).invoke()
        assertEquals(thinner, session.pickedCollision())
        assertTrue(session.view.camera != before, "framed")
        assertTrue(session.collisionBodies().isNotEmpty(), "its overlap drawn")
    }

    /**
     * An assembly with Skip overlap check on leaves out the overlaps of every part in it, at any depth (regression case 624),
     * one step to undo, and kept through a file.
     */
    @Test
    fun anAssemblysIgnoreOverlapsCoversEveryPartInItAtAnyDepth() {
        val (outer, outerId) = session.document.addingAssembly("Outer", null)
        val (inner, innerId) = outer.addingAssembly("Inner", outerId)
        session.changeDocument(inner.updatingPart(p2) { it.copy(assembly = innerId) })
        session.searchCollisions()
        assertEquals(1, session.warnings().size)
        session.ignoreOverlaps(outerId, true)
        session.searchCollisions()
        assertEquals(emptyList(), session.warnings().map { it.words })
        assertEquals(outerId, session.ignoringAssemblyOf(p2))
        assertTrue(session.colliding?.collisions.orEmpty().none { p2 == it.a || p2 == it.b }, "never looked for")
        assertEquals("Skip overlaps of Outer", session.undoSteps.first())
        val read = DocumentFormat.decode(DocumentFormat.encode(session.document))
        assertTrue(read.assemblies.single { it.id == outerId }.ignoreOverlaps, "kept in the file")
        session.undo()
        session.searchCollisions()
        assertEquals(1, session.warnings().size, "undone")
    }
}
