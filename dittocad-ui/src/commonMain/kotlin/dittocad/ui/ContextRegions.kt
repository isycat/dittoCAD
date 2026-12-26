package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.LoftFeature
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.lifted
import dittocad.model.evaluation.loopPoints
import dittocad.model.evaluation.swept
import dittocad.viewport.Camera

/** The regions of a sketch [definition] sweeps, where it sweeps a sketch's: an extrusion's, a revolve's, a sweep's. */
internal fun profileOf(definition: FeatureDefinition): ProfileDefinition.Sketched? = when (definition) {
    is ExtrudeFeature -> definition.profile
    is RevolveFeature -> definition.profile
    is SweepFeature -> definition.profile
    else -> null
} as? ProfileDefinition.Sketched

/** The regions [profile] names: those it lists, by their names now, or the regions its sketch fills where it lists none. */
internal fun Session.regionsIn(profile: ProfileDefinition.Sketched): List<String> =
    evaluation.sketches[profile.sketch]?.let(::regionsOf)?.swept(profile.regions)?.map { it.name }.orEmpty()
        .ifEmpty { profile.regions.orEmpty() }

internal fun withProfile(definition: FeatureDefinition, profile: ProfileDefinition.Sketched): FeatureDefinition = when (definition) {
    is ExtrudeFeature -> definition.copy(profile = profile)
    is RevolveFeature -> definition.copy(profile = profile)
    is SweepFeature -> definition.copy(profile = profile)
    else -> definition
}

internal fun Session.toggled(profile: ProfileDefinition.Sketched, region: String, on: Boolean): ProfileDefinition.Sketched {
    val now = regionsIn(profile)
    val next = if (on) now - region else (now + region).distinct()
    return if (next.isEmpty()) profile else profile.copy(regions = next)
}

/**
 * The region of the sketch [feature] sweeps under [pixel], as [camera] shows the view [size] pixels; null where it
 * sweeps no sketch's regions or the pointer is in none, or a face it takes too lies in front ([Covering]).
 */
fun regionUnder(
    session: Session,
    feature: FeatureId,
    camera: Camera,
    size: Pair<Int, Int>,
    pixel: Offset,
    face: Covering? = null,
): Input.Region? = session.definitionOf(feature)
    ?.let { regionsUnder(session, session.regionSketchesOf(it), camera, size, pixel, face) }?.firstOrNull()

/** The sketches whose regions a click picks for [definition]: the one it sweeps, or for a loft every sketch shown. */
internal fun Session.regionSketchesOf(definition: FeatureDefinition): List<FeatureId> =
    if (definition is LoftFeature) loftSketches(definition) else listOfNotNull(profileOf(definition)?.sketch)

/** The regions of [sketch] that [definition] sweeps or runs through. */
internal fun Session.sweptRegions(definition: FeatureDefinition, sketch: FeatureId): List<String> = if (definition is LoftFeature) {
    loftedRegions(definition, sketch)
} else {
    profileOf(definition)?.takeIf { it.sketch == sketch }?.let(::regionsIn).orEmpty()
}

/** Whether [RegionsOverlay] draws: a tool waits for a sketch, or a feature that sweeps a sketch's regions is open in its context. */
fun regionsShown(session: Session): Boolean {
    if (session.awaitsSketches) return true
    val definition = session.view.inContext?.let { session.definitionOf(it.feature) } ?: return false
    return definition is LoftFeature || profileOf(definition) != null
}

/**
 * In the edit context of a feature that sweeps a sketch's regions, each region of that sketch, or for a loft or a tool
 * waiting for a sketch of every sketch, drawn over the model: those picked filled in the picked colour, the others faint,
 * the one under the pointer bold; the profiles of a loft numbered in the order it runs through them.
 */
@Composable
fun RegionsOverlay(session: Session, camera: () -> Camera, width: Int, height: Int) {
    val context = session.view.inContext
    val definition = context?.let { session.definitionOf(it.feature) }
    val waits = session.awaitsSketches
    if (definition == null && !waits) return
    val sketches = when {
        waits -> (session.sketchesShown + selectedSketches(session)).distinct()
        else -> session.regionSketchesOf(checkNotNull(definition))
    }.filter { it in session.evaluation.sketches }
    val swept = if (waits) {
        regionsPicked(session.view.selection) + session.view.selection.rows.filterIsInstance<Selection.Feature>().flatMap { whole ->
            session.regionsIn(ProfileDefinition.Sketched(whole.id)).map { Input.Region(whole.id, it) }
        }
    } else {
        sketches.flatMap { sketch -> session.sweptRegions(checkNotNull(definition), sketch).map { Input.Region(sketch, it) } }.toSet()
    }
    val hovered = if (waits) session.view.regionHovered else context?.hovered
    val colours = MaterialTheme.colorScheme
    val regions = sketches.flatMap { sketch ->
        val solved = session.evaluation.sketches.getValue(sketch)
        regionsOf(solved).map { region ->
            val loops = (listOf(region.profile.outer) + region.profile.holes).map { loop ->
                loopPoints(loop).mapNotNull { point ->
                    camera().project(lifted(solved.frame, point), width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
                }
            }
            Input.Region(sketch, region.name) to loops
        }
    }
    val order = context?.let { loftOrder(session, it.feature) }.orEmpty()
    val measurer = rememberTextMeasurer()
    val number = MaterialTheme.typography.labelLarge.copy(color = colours.onPrimary)
    Canvas(Modifier.fillMaxSize()) {
        regions.forEach { (region, loops) ->
            val outline = Path().apply {
                fillType = PathFillType.EvenOdd
                loops.filter { it.size > 2 }.forEach { loop ->
                    moveTo(loop.first().x, loop.first().y)
                    loop.drop(1).forEach { lineTo(it.x, it.y) }
                    close()
                }
            }
            val lit = region == hovered
            val picked = region in swept
            drawPath(outline, if (picked) Picked.copy(alpha = FILL) else colours.primary.copy(alpha = FAINT_FILL))
            drawPath(outline, if (picked) Picked else colours.primary, style = Stroke((if (lit) BOLD else THIN).toPx()))
        }
        // Each profile a loft runs through, numbered in its order at the top of its outline, which no other shares.
        order.forEachIndexed { index, outline ->
            val top = outline.mapNotNull { camera().project(it, width, height)?.pixel }.minByOrNull { it.y } ?: return@forEachIndexed
            val at = Offset(top.x.toFloat(), top.y.toFloat())
            val words = measurer.measure(valueText("${index + 1}"), number)
            drawCircle(colours.primary, NUMBER.toPx(), at)
            drawText(words, topLeft = at - Offset(words.size.width / 2f, words.size.height / 2f))
        }
    }
}

// How a profile's regions are drawn in its feature's context: filled lightly, picked or not, outlined bold where lit.
private const val FILL = 0.35f
private const val FAINT_FILL = 0.08f
private val THIN = 1.dp
private val BOLD = 3.dp
private val NUMBER = 11.dp
