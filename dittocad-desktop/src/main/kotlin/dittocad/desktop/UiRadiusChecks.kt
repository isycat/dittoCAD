package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.ui.DRAG_HANDLE
import dittocad.ui.HandleName
import dittocad.ui.Selection
import dittocad.ui.change
import dittocad.ui.newDocument
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal const val RADIUS_ARROW_CHECK = "radius-arrow"

/**
 * `radius-arrow` (regression case 582: a round face's arrow stands where its radius ends): a new document's cylinder,
 * 10 mm round and 40 mm tall, picked: its radius arrow is drawn from the rim of one of its ends, not halfway down its side.
 */
internal fun UiRun.radiusArrow(): String {
    val session = step("a new document with a cylinder") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        session.change(session.part.adding(ROUND_NAME, ExtrudeFeature(ProfileDefinition.Circle("$ROUND mm"), "$HEIGHT_MM mm")).first)
        session
    }
    settled(session, "the cylinder made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    step("the cylinder picked") { session.view.select(Selection.Feature(session.part.features.first().id)) }
    fun arrow() = nodesTagged("$DRAG_HANDLE:", prefix = true).firstOrNull { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.substringAfter(':')?.contains(HandleName.RADIUS) == true
    }?.boundsInRoot?.center
    if (!settles("the radius arrow drawn") { arrow() != null }) fail("$name: the picked cylinder shows no radius arrow")
    val at = step("the radius arrow") { arrow()!! }
    val (low, high) = step("the cylinder's ends") { session.evaluation.bodies.values.single().bounds.let { it.min to it.max } }
    val middle = (low + high) / 2.0
    fun nearest(z: Double) = (0 until RIM_POINTS).mapNotNull { i ->
        val turn = 2 * PI * i / RIM_POINTS
        pixelOf(session, Vec3(middle.x + ROUND * cos(turn), middle.y + ROUND * sin(turn), z))
    }.minOf { (it - at).getDistance() }
    val onEnd = minOf(nearest(low.z), nearest(high.z))
    val halfway = nearest(middle.z)
    if (onEnd > NEAR_PX || onEnd >= halfway) {
        fail("$name: the radius arrow is $onEnd px from the ends' rims and $halfway px from the rim halfway down")
    }
    return "a picked cylinder's radius arrow stands on its end's rim, pressed ${"%.1f".format(onEnd)} px out from it"
}

private const val ROUND_NAME = "Cylinder"
private const val ROUND = 10.0
private const val HEIGHT_MM = 40.0
private const val RIM_POINTS = 180

// The arrow starts on the rim and is pressed at its middle: half an arrow out, an arrow at most.
private const val NEAR_PX = 34.0f
