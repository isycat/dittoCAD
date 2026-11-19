package dittocad.desktop

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.ui.Commands
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.viewport.EdgeKey
import java.awt.event.KeyEvent

internal const val CORNER_BLENDS_CHECK = "corner-blends"

/**
 * `corner-blends` (M4, corner blends): a new document's box, the three edges meeting at one top corner picked and
 * Fillet, Enter: one fillet of all three, nothing wrong, the volume smaller and a face of the fillet's own rounding the
 * corner beside the three along the edges. The three edges at the opposite top corner picked and Chamfer, Enter: one
 * chamfer of all three, nothing wrong, the volume smaller again.
 */
internal fun UiRun.cornerBlends(): String {
    val (session, box) = boxDocument()
    val start = volumeOf(session)
    val fillet = blendCorner(session, box, FILLET_CORNER, Commands.FILLET, BlendShape.FILLET)
    val filleted = volumeOf(session)
    if (filleted >= start) fail("$name: the corner filleted left the volume at $filleted mm³, from $start")
    val filletFaces = facesMadeBy(session, box, fillet)
    if (filletFaces <= CORNER_EDGES) fail("$name: the corner fillet made $filletFaces faces, none rounding the corner")
    val chamfer = blendCorner(session, box, CHAMFER_CORNER, Commands.CHAMFER, BlendShape.CHAMFER)
    val chamfered = volumeOf(session)
    if (chamfered >= filleted) fail("$name: the corner chamfered left the volume at $chamfered mm³, from $filleted")
    return "a box's three edges at a corner filleted as one fillet of $filletFaces faces, the corner rounded, and at the " +
        "opposite corner chamfered as one chamfer of ${facesMadeBy(session, box, chamfer)} faces; the volume went from " +
        "$start to $filleted to $chamfered mm³, nothing wrong"
}

/** Picks the three edges where the top and the two [sides] meet, runs [command] and Enter: the one blend it made. */
private fun UiRun.blendCorner(session: Session, box: BodyId, sides: Pair<String, String>, command: String, shape: BlendShape): FeatureId {
    val what = shape.name.lowercase()
    val before = step("the features before the $what") { session.part.features.size }
    step("picking the three edges at the corner of the top, ${sides.first} and ${sides.second}") {
        val body = bodyOf(session, box)
        val maker = box.creator.value
        val (top, a, b) = listOf("top", sides.first, sides.second).map { FaceName("$maker.$it") }
        val edges = listOf(top to a, top to b, a to b).map { (one, other) ->
            val edge = Blends.edgesBetween(body, one, other).singleOrNull()
                ?: fail("$name: no single edge between ${one.value} and ${other.value}")
            EdgeKey(box.value, edge, setOf(one, other))
        }
        session.view.select(Selection.Edges(edges))
    }
    if (!step(shape.name) { workspace.runCommand(command) }) fail("$name: ${shape.name} is not offered for three edges at a corner")
    key(KeyEvent.VK_ENTER, '\n', "Enter, Apply")
    settled(session, "the $what made").takeIf { it.isNotEmpty() }?.let { fail("$name: the corner $what: ${it.joinToString("; ")}") }
    val added = step("the features after the $what") { session.part.features.drop(before) }
    val blend = added.singleOrNull()?.takeIf { (it.definition as? BlendFeature)?.shape == shape }
        ?: fail("$name: ${shape.name} on three edges at a corner added ${added.map { it.name }}")
    val edges = (blend.definition as BlendFeature).edges.size
    if (edges != CORNER_EDGES) fail("$name: the corner $what holds $edges edges, not $CORNER_EDGES")
    return blend.id
}

private fun UiRun.facesMadeBy(session: Session, box: BodyId, feature: FeatureId) =
    step("the faces the blend made") { bodyOf(session, box).faces.count { it.name.value.startsWith("${feature.value}[") } }

private fun volumeOf(session: Session) = session.evaluation.bodies.values.sumOf { MassProperties.of(it).volume }

private const val CORNER_EDGES = 3
private val FILLET_CORNER = "side0" to "side1"
private val CHAMFER_CORNER = "side2" to "side3"
