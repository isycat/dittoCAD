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
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec2
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.LoftFeature
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.lifted
import dittocad.model.evaluation.swept
import dittocad.viewport.Camera

/** The regions of a sketch [definition] sweeps, where it sweeps a sketch's: an extrusion's, a revolve's, a sweep's. */
internal fun profileOf(definition: FeatureDefinition): ProfileDefinition.Sketched? = when (definition) {
    is ExtrudeFeature -> definition.profile
    is RevolveFeature -> definition.profile
    is SweepFeature -> definition.profile
    else -> null
} as? ProfileDefinition.Sketched

/** The regions [profile] names: those it lists, or the regions its sketch fills where it lists none. */
internal fun Session.regionsIn(profile: ProfileDefinition.Sketched): List<String> =
    profile.regions ?: evaluation.sketches[profile.sketch]?.let(::regionsOf)?.swept(null)?.map { it.name }.orEmpty()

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
 * sweeps no sketch's regions or the pointer is in none.
 */
fun regionUnder(session: Session, feature: FeatureId, camera: Camera, size: Pair<Int, Int>, pixel: Offset): Input.Region? {
    val definition = session.definitionOf(feature) ?: return null
    val on = Vec2(pixel.x.toDouble(), pixel.y.toDouble())
    val eye = camera.ray(on.x, on.y, size.first, size.second)
    // Of several sketches' regions there, as a loft's lie one behind another, the one in front.
    return session.regionSketchesOf(definition).mapNotNull { sketch ->
        val solved = session.evaluation.sketches[sketch] ?: return@mapNotNull null
        val at = onPlane(camera, solved.frame, on, size.first, size.second) ?: return@mapNotNull null
        regionAt(solved, at)?.let { Input.Region(sketch, it) to ((lifted(solved.frame, at) - eye.origin) dot eye.direction) }
    }.minByOrNull { it.second }?.first
}

/** The sketches whose regions a click picks for [definition]: the one it sweeps, or for a loft every sketch there. */
internal fun Session.regionSketchesOf(definition: FeatureDefinition): List<FeatureId> =
    if (definition is LoftFeature) loftSketches(definition) else listOfNotNull(profileOf(definition)?.sketch)

/** The regions of [sketch] that [definition] sweeps or runs through. */
internal fun Session.sweptRegions(definition: FeatureDefinition, sketch: FeatureId): List<String> = if (definition is LoftFeature) {
    loftedRegions(definition, sketch)
} else {
    profileOf(definition)?.takeIf { it.sketch == sketch }?.let(::regionsIn).orEmpty()
}

/** Whether [RegionsOverlay] draws: a feature that sweeps a sketch's regions is open in its context. */
fun regionsShown(session: Session): Boolean {
    val definition = session.view.inContext?.let { session.definitionOf(it.feature) } ?: return false
    return definition is LoftFeature || profileOf(definition) != null
}

/**
 * In the edit context of a feature that sweeps a sketch's regions, each region of that sketch, or for a loft of every
 * sketch, drawn over the model: those it sweeps filled in the picked colour, the others faint, the one under the pointer
 * bold.
 */
@Composable
fun RegionsOverlay(session: Session, camera: () -> Camera, width: Int, height: Int) {
    val context = session.view.inContext ?: return
    val definition = session.definitionOf(context.feature) ?: return
    val sketches = session.regionSketchesOf(definition).filter { it in session.evaluation.sketches }
    val swept = sketches.flatMap { sketch -> session.sweptRegions(definition, sketch).map { Input.Region(sketch, it) } }.toSet()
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
            val lit = region == context.hovered
            val picked = region in swept
            drawPath(outline, if (picked) Picked.copy(alpha = FILL) else colours.primary.copy(alpha = FAINT_FILL))
            drawPath(outline, if (picked) Picked else colours.primary, style = Stroke((if (lit) BOLD else THIN).toPx()))
        }
    }
}

// How a profile's regions are drawn in its feature's context: filled lightly, picked or not, outlined bold where lit.
private const val FILL = 0.35f
private const val FAINT_FILL = 0.08f
private val THIN = 1.dp
private val BOLD = 3.dp
