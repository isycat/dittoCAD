package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.LoftFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** docs/ux-standards.md §14: Loft runs one volume through the profiles picked, opened as a tool that takes more by clicks. */
class LoftToolTest {
    private fun disc(height: Int, radius: Double): SketchDefinition {
        val (sketch, centre) = SketchDefinition(origin = listOf("0 mm", "0 mm", "$height mm")).addingPoint(0.0, 0.0)
        return sketch.addingCurve { SketchCurve.Circle(it, centre, radius) }.first
    }

    // A block 20 by 20 by 10, off to the side, and discs 0, 20 and 40 up.
    private val made = Part().adding(
        "block",
        ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf("50 mm", "-10 mm", "0 mm")),
    ).let { (block, id) ->
        var part = block
        val ids = listOf(0 to 10.0, 20 to 5.0, 40 to 10.0).map { (height, radius) ->
            part.adding("disc", SketchFeature(disc(height, radius))).also { part = it.first }.second
        }
        Triple(part, id, ids)
    }
    private val session = Session(made.first, "lofts")
    private val workspace = Workspace(session)
    private val block = made.second
    private val low = made.third[0]
    private val middle = made.third[1]
    private val high = made.third[2]

    private fun face(name: String) = session.scene.faces.first { it.face.name == FaceName("${block.value}.$name") }

    private fun offered() = workspace.offers.now(workspace).map { it.first.id }

    private fun loft(): Pair<FeatureId, LoftFeature> = session.part.features.last().let { it.id to assertIs<LoftFeature>(it.definition) }

    private fun sketchesOf(loft: LoftFeature) = loft.profiles.map { (it as? ProfileDefinition.Sketched)?.sketch }

    private fun select(sketches: List<FeatureId>) = session.view.select(rowsOf(sketches.map(Selection::Feature)))

    private fun assertMade(id: FeatureId) {
        assertIs<FeatureOutcome.Done>(session.evaluation.outcomes[id], "${session.evaluation.outcomes[id]}")
    }

    @Test
    fun twoSketchesPickedOfferItAndItOpensAsAToolThatEnterAppliesInOneUndo() {
        select(listOf(low))
        assertFalse(SketchCommands.LOFT in offered(), "one profile is not enough")
        select(listOf(low, middle))
        assertTrue(SketchCommands.LOFT in offered(), "${offered()}")
        val before = session.part
        assertTrue(workspace.runCommand(SketchCommands.LOFT))
        val (id, _) = loft()
        assertMade(id)
        assertEquals(id, session.view.operation, "open as a tool")
        assertEquals(OPERATION_SAYS, session.openTool()?.says)
        session.applyTool()
        val volume = MassProperties.of(session.evaluation.solids.getValue(BodyId(id.value))).volume
        assertTrue(abs(volume - PI * 20 / 3 * (100 + 25 + 50)) < 1e-6, "a cone frustum: $volume")
        assertEquals(Selection.Feature(id), session.view.selection)
        session.undo()
        assertEquals(before, session.part, "one undo")
    }

    @Test
    fun parallelProfilesAreRunThroughAsTheyLieHoweverTheyWerePicked() {
        select(listOf(low, high, middle))
        workspace.runCommand(SketchCommands.LOFT)
        assertEquals(listOf(low, middle, high), sketchesOf(loft().second))
        session.cancelTool()
        assertTrue(session.part.features.none { it.definition is LoftFeature }, "Escape takes it back")
        select(listOf(high, low, middle))
        workspace.runCommand(SketchCommands.LOFT)
        assertEquals(listOf(high, middle, low), sketchesOf(loft().second), "from the end picked first")
    }

    @Test
    fun regionsAndFacesClickedGoInAndComeOut() {
        select(listOf(low, high))
        workspace.runCommand(SketchCommands.LOFT)
        val (id, _) = loft()
        val region = Input.Region(middle, regionsOf(session.evaluation.sketches.getValue(middle)).single().name)
        assertEquals(region, session.inputAt(id, Under(null, region = region)))
        session.toggleInput(id, region)
        assertEquals(listOf(low, middle, high), sketchesOf(loft().second), "put where it lies")
        assertTrue(session.has(id, region))
        assertMade(id)
        session.toggleInput(id, region)
        assertEquals(listOf(low, high), sketchesOf(loft().second))
        val top = assertNotNull(session.inputAt(id, Under(Pick.OnFace(face("top")))))
        session.toggleInput(id, top)
        assertTrue(session.has(id, top))
        assertIs<ProfileDefinition.Face>(loft().second.profiles[1], "linked to the face, between the two")
        assertTrue(face("top") in session.contextFaces(), "and marked")
        session.toggleInput(id, top)
        assertEquals(listOf(low, high), sketchesOf(loft().second))
        val own = session.scene.faces.first { it.face.name == FaceName("${id.value}.end") }
        assertNull(session.inputAt(id, Under(Pick.OnFace(own))), "never a face of its own")
    }

    @Test
    fun aLastProfileTakenOutSaysWhatItNeedsAndIsNotApplied() {
        select(listOf(low, high))
        workspace.runCommand(SketchCommands.LOFT)
        val (id, _) = loft()
        session.toggleInput(id, Input.Region(high, regionsOf(session.evaluation.sketches.getValue(high)).single().name))
        val failed = assertIs<FeatureOutcome.Failed>(session.evaluation.outcomes[id])
        assertEquals("a loft runs through two profiles or more", failed.problem.message)
        session.applyTool()
        assertEquals(id, session.view.operation, "the tool stays open for another")
    }

    @Test
    fun ofRegionsOneBehindAnotherTheOneInFrontIsPicked() {
        select(listOf(low, high))
        workspace.runCommand(SketchCommands.LOFT)
        val size = 800 to 600
        val above = session.view.camera.copy(target = Vec3.ZERO, pitch = PI / 2)
        val under = regionUnder(session, loft().first, above, size, Offset(size.first / 2f, size.second / 2f))
        assertEquals(high, under?.sketch)
    }

    @Test
    fun aFaceAndASketchLoftAndFacesSharingAnEdgeAreNotOffered() {
        session.view.select(Selection.Feature(high))
        session.view.select(Pick.OnFace(face("top")), adding = true)
        assertTrue(SketchCommands.LOFT in offered())
        assertTrue(workspace.runCommand(SketchCommands.LOFT))
        assertMade(loft().first)
        session.cancelTool()
        session.view.select(Selection.Faces(listOf(face("top"), face("side0"))))
        assertFalse(SketchCommands.LOFT in offered())
        session.view.select(Selection.Faces(listOf(face("top"), face("bottom"))))
        assertTrue(SketchCommands.LOFT in offered())
    }

    @Test
    fun chosenWithNothingPickedItWaitsForTwo() {
        session.view.select(Selection.Empty)
        assertTrue(workspace.runCommand(SketchCommands.LOFT))
        assertTrue(curvesShown(session), "the sketches are there to click")
        session.view.select(session.besideWaiting(Selection.Feature(low)))
        assertNotNull(session.view.waiting, "one is not enough")
        session.view.select(session.besideWaiting(Selection.Feature(middle)))
        assertNull(session.view.waiting)
        assertEquals(listOf(low, middle), sketchesOf(loft().second))
    }
}
