package dittocad.desktop

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.LoftFeature
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.FeatureOutcome
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.SketchCommands
import dittocad.ui.SketchTool
import dittocad.ui.change
import dittocad.ui.newDocument
import java.awt.event.KeyEvent

internal const val LOFT_CHECK = "loft-profiles"

/**
 * `loft-profiles` (OWN-02): a new document of three sketches one over another, the lowest two circles one inside the
 * other, with a slab over it; Loft chosen with nothing picked, the inner circle's region clicked through the slab, then
 * the highest: a volume through those two regions alone, open as a tool. The middle one clicked, it runs through all
 * three in the order they lie; Enter keeps it.
 */
internal fun UiRun.loftProfiles(): String {
    val session = step("a new document") {
        workspace.newDocument()
        workspace.front ?: fail("$name: a new document opened no part")
    }
    val discs = step("three sketches one over another, and a slab") {
        var part = session.part
        val ids = DISCS.map { (height, radii) -> part.adding("disc", SketchFeature(discs(height, radii))).also { part = it.first }.second }
        val corner = "-${SLAB / 2} mm"
        val slab = ExtrudeFeature(ProfileDefinition.Rectangle("$SLAB mm", "$SLAB mm"), "4 mm", origin = listOf(corner, corner, "10 mm"))
        session.change(part.adding("slab", slab).first)
        ids
    }
    stands(session, "the sketches made")
    framedWhole()
    if (!step("Loft with nothing picked") { workspace.runCommand(SketchCommands.LOFT) }) {
        fail("$name: Loft is not offered with nothing picked")
    }
    clickAt(middleOf(session, 0), "the region inside the lowest sketch, under the slab")
    val inner = step("the region picked") { (session.view.selection as? Selection.Regions)?.takeIf { it.sketch == discs.first() }?.regions }
    if (inner?.size != 1) fail("$name: one region clicked picked ${session.view.selection}")
    clickAt(middleOf(session, DISCS.lastIndex), "the highest disc")
    if (!settles("a loft through both") { lofted(session) == listOf(discs.first(), discs.last()) }) {
        fail("$name: two regions clicked made ${lofted(session)}, not a loft through $discs")
    }
    stands(session, "the loft made")
    val first = step("its first profile") { (session.part.features.last().definition as LoftFeature).profiles.first() }
    if (first != ProfileDefinition.Sketched(discs.first(), inner)) fail("$name: the loft starts at $first, not at the region clicked")
    clickAt(middleOf(session, 1), "the middle disc")
    if (!settles("the middle disc in the loft") { lofted(session) == discs }) {
        fail("$name: the middle disc clicked, the loft runs through ${lofted(session)}, not $discs")
    }
    stands(session, "the middle disc added")
    key(KeyEvent.VK_ENTER, '\n', "Enter")
    settled(session, "the loft kept")
    val loft = step("the loft") { session.part.features.last() }
    if (step("the tool") { session.view.operation } != null) fail("$name: Enter left the loft's tool open")
    if (session.evaluation.outcomes[loft.id] !is FeatureOutcome.Done) fail("$name: the loft is ${session.evaluation.outcomes[loft.id]}")
    return "Loft chosen, one region of a sketch under a slab clicked, then a disc and a third between them: one volume through all three"
}

internal const val LOFT_FOLLOWS_CHECK = "loft-follows"

/**
 * `loft-follows` (CAD-115): a loft from a square's region up to a disc, the square's sketch opened and two of its corners
 * rounded with the sketch's own Fillet, each clicked: the loft still runs through the region, smaller by the corners.
 */
internal fun UiRun.loftFollows(): String {
    val session = step("a new document") {
        workspace.newDocument()
        workspace.front ?: fail("$name: a new document opened no part")
    }
    val (sketch, loft) = step("a square, a disc and a loft") {
        val (square, region) = square()
        val (one, low) = session.part.adding("square", SketchFeature(square))
        val (two, high) = one.adding("disc", SketchFeature(discs(DISCS.last().first, DISCS.last().second)))
        val profiles = listOf(ProfileDefinition.Sketched(low, listOf(region)), ProfileDefinition.Sketched(high))
        val (made, loft) = two.adding("loft", LoftFeature(profiles))
        session.change(made)
        low to loft
    }
    stands(session, "the loft made")
    framedWhole()
    fun volume() = step("the loft's volume") { MassProperties.of(session.evaluation.solids.getValue(BodyId(loft.value))).volume }
    val whole = volume()
    step("the square's sketch opened") { session.view.sketch.open(sketch) }
    settles("the view turned to the sketch") { session.view.turning == null }
    var last = whole
    listOf(CORNER to -CORNER, -CORNER to CORNER).forEach { (x, y) ->
        step("the fillet tool") { session.view.sketch.use(SketchTool.FILLET) }
        clickAt(pixelOf(session, Vec3(x, y, 0.0)) ?: fail("$name: the square's corner is out of view"), "a corner of the square")
        if (!settles("the loft's corner rounded") { session.evaluation.problems.isEmpty() && volume() < last }) {
            fail("$name: a corner rounded left the loft at ${volume()} mm3 of $last: ${session.evaluation.outcomes[loft]}")
        }
        last = volume()
    }
    step("the sketch closed") { session.view.sketch.open(null) }
    stands(session, "the loft following")
    return "two corners of a square rounded in its sketch: the loft through its region followed, from $whole to $last mm3"
}

/** A square about the origin, with the name of its region. */
private fun square(): Pair<SketchDefinition, String> {
    var sketch = SketchDefinition()
    val corners = listOf(-CORNER to -CORNER, CORNER to -CORNER, CORNER to CORNER, -CORNER to CORNER).map { (x, y) ->
        sketch.addingPoint(x, y).also { sketch = it.first }.second
    }
    corners.indices.forEach { at ->
        sketch = sketch.addingCurve { SketchCurve.Line(it, corners[at], corners[(at + 1) % corners.size]) }.first
    }
    return sketch to corners.map { it.value }.sorted().joinToString("+")
}

/** Where on the screen the middle of the sketch [at] among [DISCS] is. */
private fun UiRun.middleOf(session: Session, at: Int) =
    pixelOf(session, Vec3(0.0, 0.0, DISCS[at].first)) ?: fail("$name: the sketch ${DISCS[at].first} mm up is out of view")

/** Waits for [what] to be evaluated, and fails where that left a problem. */
private fun UiRun.stands(session: Session, what: String) {
    val problems = settled(session, what)
    if (problems.isNotEmpty()) fail("$name: ${problems.joinToString("; ")}")
}

private fun lofted(session: Session): List<FeatureId?>? =
    (session.part.features.lastOrNull()?.definition as? LoftFeature)?.profiles?.map { (it as? ProfileDefinition.Sketched)?.sketch }

private fun discs(height: Double, radii: List<Double>): SketchDefinition {
    val (sketch, centre) = SketchDefinition(origin = listOf("0 mm", "0 mm", "$height mm")).addingPoint(0.0, 0.0)
    return radii.fold(sketch) { drawn, radius -> drawn.addingCurve { SketchCurve.Circle(it, centre, radius) }.first }
}

// Each sketch's height and the radii of its circles: the higher the narrower, so that every one is in sight past those
// over it; and how far across the slab over the lowest is.
private val DISCS = listOf(0.0 to listOf(20.0, 12.0), 30.0 to listOf(10.0), 60.0 to listOf(8.0))
private const val SLAB = 60

// How far from the origin the corners of a square to loft from are.
private const val CORNER = 20.0
