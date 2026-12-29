package dittocad.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.kernel.check.MassProperties
import dittocad.model.document.Anchor
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchFeature
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.alone
import dittocad.model.document.linkingSnap
import dittocad.model.document.relinked
import dittocad.model.document.rotationsHeld
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.notHolding
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The brief: a failure says what failed, where, why when that is known, and what may fix it, one click where that is
 * safe. Each case here is a gap the brief's failure section was checked for (implementation-plan §7).
 */
@OptIn(ExperimentalTestApi::class)
class FailureFixesTest {
    /** A line held both level and upright: its two constraints cannot both hold. */
    private val leaning = Part().adding(
        "outline",
        SketchFeature(
            lines(listOf(0.0 to 0.0, 30.0 to 10.0)).let { drawn ->
                val line = drawn.curves.single().id
                drawn.copy(constraints = listOf(SketchConstraint.Horizontal(line), SketchConstraint.Vertical(line)))
            },
        ),
    ).first

    @Test
    fun aSketchWhoseConstraintsCannotAllHoldNamesThemAndDeletesOneInAClick() {
        val session = Session(leaning, "outline")
        val failure = assertNotNull(session.failures().firstOrNull { it.why?.contains("cannot all hold") == true }, "${session.failures()}")
        assertTrue("1. " in failure.why!! && "2. " in failure.why!!, "each named, not numbered alone: ${failure.why}")
        val labels = failure.fixes.map { it.label }
        assertTrue("Open outline" in labels, "$labels")
        val delete = assertNotNull(failure.fixes.firstOrNull { it.label.startsWith("Delete 2. ") }, "$labels")
        delete.apply()
        assertEquals(emptyList(), session.evaluation.problems, "the one left holds")
        assertEquals(1, (session.part.features.single().definition as SketchFeature).sketch.constraints.size)
    }

    @Test
    fun openingTheSketchFromItsFailureOpensIt() {
        val session = Session(leaning, "outline")
        session.failures().first { it.why?.contains("cannot all hold") == true }.fixes.first { it.label == "Open outline" }.apply()
        assertEquals(session.part.features.single().id, session.view.sketch.feature)
    }

    @Test
    fun aFaceMovedThroughItsBlockMovesAsFarAsItGoesInAClick() {
        val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        val session = Session(block.adding("sunk", FaceMoveFeature(FaceReference("F1.top"), "-25 mm")).first, "block")
        val failure = session.failures().single { it.feature == session.part.features.last().id }
        failure.fixes.single { it.label == FARTHEST }.apply()
        assertEquals(emptyList(), session.evaluation.problems, "moved as far down as it goes, it holds")
        val moved = (session.part.features.last().definition as FaceMoveFeature).distance
        val volume = MassProperties.of(session.evaluation.solids.values.single()).volume
        assertTrue(volume > 0.0 && volume < 40.0 * 30.0 * 1.0, "$moved left a thin block: $volume")
    }

    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first

    private fun Session.fixing(label: String): Fix =
        failures().single { it.feature == part.features.last().id }.fixes.single { it.label == label }

    @Test
    fun aFilletTooLargeIsMadeAsLargeAsFitsInAClick() {
        val edge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))
        val session = Session(block.adding("round", BlendFeature(listOf(edge), "300 mm")).first, "block")
        session.fixing(LARGEST).apply()
        assertEquals(emptyList(), session.evaluation.problems, "as large as fits, it holds")
        val size = (session.part.features.last().definition as BlendFeature).size
        val mm = size.removeSuffix(" mm").toDouble()
        assertTrue(mm > 10.0 && mm < 300.0, "smaller than asked, as large as holds: $size")
        assertEquals(SIZE_FOUND, session.view.announced?.name, "the fix says what it did")
    }

    /** A fix that searches says so as it is pressed, before any size is tried: it never looks as if it did nothing. */
    @Test
    fun aFixThatSearchesSaysSoAtOnce() {
        val edge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))
        val said = ArrayList<String?>()
        var watched: Session? = null
        val watching = object : Evaluations by EvaluateNow {
            override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) {
                said += watched?.view?.announced?.name
                done(work())
            }
        }
        val session = Session(block.adding("round", BlendFeature(listOf(edge), "300 mm")).first, "block", evaluations = watching)
        watched = session
        said.clear()
        session.fixing(LARGEST).apply()
        assertEquals(SIZE_SEARCHING, said.firstOrNull(), "said as it starts")
    }

    /**
     * A fix searching aside says so on its own button for as long as the search runs, and cannot be pressed again
     * meanwhile; the button is itself again once the size is found (owner, 2026-12-02: no response for a minute).
     */
    @Test
    fun aFixsButtonSaysItIsWorkingUntilItsSearchEnds() {
        val edge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))
        val held = ArrayList<() -> Unit>()
        val holding = object : Evaluations by EvaluateNow {
            override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) {
                held += { done(work()) }
            }
        }
        val session = Session(block.adding("round", BlendFeature(listOf(edge), "300 mm")).first, "block", evaluations = holding)
        val fix = session.fixing(LARGEST)
        assertEquals(null, fix.working(), "the button is itself before it is pressed")
        fix.apply()
        assertEquals(SIZE_SEARCHING, session.fixing(LARGEST).working(), "the button says it is searching at once")
        held.single()()
        assertEquals(emptyList(), session.evaluation.problems, "as large as fits, it holds")
        assertEquals(null, session.view.fixWorking, "searched, no fix is working")
    }

    @Test
    fun aFaceTurnedTooFarTurnsAsFarAsItGoesInAClick() {
        val hinge = RotationAxis.Edge(EdgeReference(FaceReference("F1.top"), FaceReference("F1.side0")))
        val session = Session(block.adding("tilt", FaceRotation(FaceReference("F1.top"), hinge, "-80 deg").alone()).first, "block")
        session.fixing(FARTHEST_TURN).apply()
        assertEquals(emptyList(), session.evaluation.problems, "turned as far as it goes, it holds")
        val angle = session.part.features.last().rotationsHeld.single().angle
        assertTrue(angle != "-80 deg" && angle != "0 deg", "turned some of the way: $angle")
    }

    @Test
    fun aFaceGoneWithWhatMadeItIsReplacedByOnePicked() {
        val session = Session(block.adding("raise", FaceMoveFeature(FaceReference("F9.top"), "5 mm")).first, "block")
        val raise = session.part.features.last().id
        val fix = session.failureOf(
            session.evaluation.problems.single {
                it.feature == raise
            },
        ).fixes.single { it.label.startsWith("Pick a face in place of") }
        fix.apply()
        assertEquals(raise, session.view.pickingFace, "waiting for the face to read instead")
        session.facePicked(raise, session.view.shown.faces.single { it.face.name.value == "F1.top" })
        assertEquals("F1.top", (session.part.feature(raise).definition as FaceMoveFeature).face.value)
        assertEquals(emptyList(), session.evaluation.problems, "the block's top raised instead")
        assertEquals(null, session.view.pickingFace)
    }

    @Test
    fun aFeatureWhoseFaceIsGoneIsPausedNotFailed() {
        val session = Session(block.adding("raise", FaceMoveFeature(FaceReference("F9.top"), "5 mm")).first, "block")
        val raise = session.part.features.last()
        val why = assertNotNull(session.pausedWhy(raise), "its row says it is paused")
        assertTrue(why.startsWith("paused: ") && why.endsWith(" is gone"), why)
        assertNull(session.pausedWhy(session.part.features.first()), "a feature that holds is not paused")
    }

    @Test
    fun aFaceLinkedToThatIsGoneIsFollowedToOnePicked() {
        val gone = FaceLink(BodyId("F9"), "F9.top")
        val session = Session(block.adding("boss", ExtrudeFeature(ProfileDefinition.Face(gone), "5 mm")).first, "block")
        val boss = session.part.features.last().id
        val fix = session.failureOf(
            session.evaluation.problems.single {
                it.feature == boss
            },
        ).fixes.single { it.label.startsWith("Pick a face in place of") }
        fix.apply()
        assertEquals(boss, session.view.pickingFace, "waiting for the face to follow instead")
        assertEquals(gone, session.view.replacingLink)
        session.facePicked(boss, session.view.shown.faces.single { it.face.name.value == "F1.top" })
        val profile = (session.part.feature(boss).definition as ExtrudeFeature).profile as ProfileDefinition.Face
        assertEquals("F1.top", profile.link.made, "linked to the block's top")
        assertEquals(emptyList(), session.evaluation.problems, "extruded from the block's top instead")
        assertEquals(null, session.view.pickingFace)
        assertEquals(null, session.view.replacingLink)
    }

    @Test
    fun aCornerAPointLiesBetweenFollowsAFacePickedInPlaceOfOneGone() {
        val body = BodyId("F1")
        val bodies = Session(block, "block").evaluation.solids
        val bounds = bodies.getValue(body).bounds
        val corners = listOf(bounds.min, bounds.max).map { assertNotNull(cornerAt(block.id, body, it, bodies)) }
        val top = corners.last().faces.single { it.made == "F1.top" }
        val gone = FaceLink(BodyId("F9"), "F9.top")
        val between = Anchor.Between(block.id, corners.map { it.relinked(top, gone) })
        val (part, point) = block.adding("point", ConstructionFeature(Datum.Point()))
        val link = SnapLink(SnappedHandle(part.id, HandleOwner.Feature(point), HandleNames.LOCATION), between)
        val session = Session(Document.of(part).linkingSnap(link), "block")
        assertNotNull(link.notHolding(session.evaluation.solids))
        session.replaceFaceFixes(part.feature(point)).single { it.label.startsWith("Pick a face in place of") }.apply()
        assertEquals(gone, session.view.replacingLink)
        session.facePicked(point, session.view.shown.faces.single { it.face.name.value == "F1.top" })
        assertEquals(Anchor.Between(block.id, corners), session.document.snapLinks.single().to, "the corner found anew")
        assertTrue(session.document.snapLinks.single() in session.evaluation.links.held)
        assertEquals(emptyList(), session.evaluation.problems, "midway between the corners again")
    }

    @Test
    fun aFaultOfDittocadsOwnIsReportedFromItsCardInAClick() = uiTest {
        var reported = 0
        val fault = Failure("probe failed", "dittoCAD stopped on a fault of its own", fault = true)
        setContent { DittoTheme { CompositionLocalProvider(LocalReportFault provides { reported++ }) { FailureCard(fault) } } }
        onNodeWithText(REPORT_IT).performClick()
        assertEquals(1, reported, "a bug report started")
    }
}
