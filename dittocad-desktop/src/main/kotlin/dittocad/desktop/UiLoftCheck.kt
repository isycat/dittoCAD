package dittocad.desktop

import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.LoftFeature
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.FeatureOutcome
import dittocad.ui.Session
import dittocad.ui.SketchCommands
import dittocad.ui.change
import dittocad.ui.newDocument
import java.awt.event.KeyEvent

internal const val LOFT_CHECK = "loft-profiles"

/**
 * `loft-profiles` (OWN-02): a new document of three discs one over another; Loft chosen with nothing picked, the lowest
 * and the highest clicked by their outlines: a volume through both, open as a tool. The middle disc clicked, it runs
 * through all three in the order they lie; Enter keeps it.
 */
internal fun UiRun.loftProfiles(): String {
    val session = step("a new document") {
        workspace.newDocument()
        workspace.front ?: fail("$name: a new document opened no part")
    }
    val discs = step("three discs one over another") {
        var part = session.part
        val ids = DISCS.map { (height, radius) -> part.adding("disc", SketchFeature(disc(height, radius))).also { part = it.first }.second }
        session.change(part)
        ids
    }
    stands(session, "the sketches made")
    framedWhole()
    if (!step("Loft with nothing picked") { workspace.runCommand(SketchCommands.LOFT) }) {
        fail("$name: Loft is not offered with nothing picked")
    }
    listOf(DISCS.first(), DISCS.last()).forEach { (height, radius) ->
        // Where the outline comes nearest the eye, off to one side of the others.
        val away = session.view.camera.facing.let { Vec3(it.x, it.y, 0.0).normalized() }
        clickAt(pixelOf(session, away * radius + Vec3(0.0, 0.0, height)) ?: fail("$name: a disc is out of view"), "a disc's outline")
    }
    if (!settles("a loft through both") { lofted(session) == listOf(discs.first(), discs.last()) }) {
        fail("$name: two outlines clicked made ${lofted(session)}, not a loft through $discs")
    }
    stands(session, "the loft made")
    val (height, _) = DISCS[1]
    clickAt(pixelOf(session, Vec3(0.0, 0.0, height)) ?: fail("$name: the middle disc is out of view"), "the middle disc")
    if (!settles("the middle disc in the loft") { lofted(session) == discs }) {
        fail("$name: the middle disc clicked, the loft runs through ${lofted(session)}, not $discs")
    }
    stands(session, "the middle disc added")
    key(KeyEvent.VK_ENTER, '\n', "Enter")
    settled(session, "the loft kept")
    val loft = step("the loft") { session.part.features.last() }
    if (step("the tool") { session.view.operation } != null) fail("$name: Enter left the loft's tool open")
    if (session.evaluation.outcomes[loft.id] !is FeatureOutcome.Done) fail("$name: the loft is ${session.evaluation.outcomes[loft.id]}")
    return "Loft chosen, two discs clicked by their outlines and a third between them added by a click: one volume through all three"
}

/** Waits for [what] to be evaluated, and fails where that left a problem. */
private fun UiRun.stands(session: Session, what: String) {
    val problems = settled(session, what)
    if (problems.isNotEmpty()) fail("$name: ${problems.joinToString("; ")}")
}

private fun lofted(session: Session): List<FeatureId?>? =
    (session.part.features.lastOrNull()?.definition as? LoftFeature)?.profiles?.map { (it as? ProfileDefinition.Sketched)?.sketch }

private fun disc(height: Double, radius: Double): SketchDefinition {
    val (sketch, centre) = SketchDefinition(origin = listOf("0 mm", "0 mm", "$height mm")).addingPoint(0.0, 0.0)
    return sketch.addingCurve { SketchCurve.Circle(it, centre, radius) }.first
}

// Each disc's height and radius: the higher the narrower, so that every one is in sight past those over it.
private val DISCS = listOf(0.0 to 20.0, 30.0 to 12.0, 60.0 to 8.0)
