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
import kotlin.math.ceil

internal fun profileOf(definition: FeatureDefinition): ProfileDefinition? = when (definition) {
    is ExtrudeFeature -> definition.profile
    is RevolveFeature -> definition.profile
    is SweepFeature -> definition.profile
    else -> null
}

internal val FeatureDefinition.takesProfiles: Boolean
    get() = this is LoftFeature || profileOf(this)?.let { it !is ProfileDefinition.Drawn } == true

/** The regions [profile] names: those it lists, by their names now, or the regions its sketch fills where it lists none. */
internal fun Session.regionsIn(profile: ProfileDefinition.Sketched): List<String> {
    val picked = profile.regions
    val now = evaluation.sketches[profile.sketch]?.let(::regionsOf)?.swept(picked)?.map { it.name }.orEmpty()
    return if (picked != null && (now.isEmpty() || now.toSet() == picked.toSet())) picked else now
}

internal fun withProfile(definition: FeatureDefinition, profile: ProfileDefinition.Sketched): FeatureDefinition = when (definition) {
    is ExtrudeFeature -> definition.copy(profile = profile)
    is RevolveFeature -> definition.copy(profile = profile)
    is SweepFeature -> definition.copy(profile = profile)
    else -> definition
}

internal fun Session.toggled(profile: ProfileDefinition, input: Input.Region, on: Boolean): ProfileDefinition.Sketched {
    if (profile !is ProfileDefinition.Sketched || profile.sketch != input.sketch) {
        return ProfileDefinition.Sketched(input.sketch, listOf(input.region))
    }
    val now = regionsIn(profile)
    val next = if (on) now - input.region else (now + input.region).distinct()
    return if (next.isEmpty()) profile else profile.copy(regions = next)
}

fun regionUnder(session: Session, feature: FeatureId, camera: Camera, size: Pair<Int, Int>, pixel: Offset): Input.Region? =
    if (session.definitionOf(feature)?.takesProfiles == true) regionsUnder(session, camera, size, pixel).firstOrNull() else null

/** The regions of [sketch] that [definition] sweeps or runs through. */
internal fun Session.sweptRegions(definition: FeatureDefinition, sketch: FeatureId): List<String> = if (definition is LoftFeature) {
    loftedRegions(definition, sketch)
} else {
    (profileOf(definition) as? ProfileDefinition.Sketched)?.takeIf { it.sketch == sketch }?.let(::regionsIn).orEmpty()
}

internal val Session.profileTool: FeatureId? get() = view.inContext?.feature ?: view.pickingCurves?.feature

fun regionsShown(session: Session): Boolean =
    session.awaitsSketches || session.profileTool?.let { session.definitionOf(it)?.takesProfiles } == true

internal fun Session.sketchesShown(camera: Camera, size: Pair<Int, Int>): List<FeatureId> =
    pathCurves().sketchesIn(camera, size, ::sketchShown)

/** Visible regions over the model, with the profiles numbered in order. */
@Composable
fun RegionsOverlay(session: Session, camera: () -> Camera, width: Int, height: Int) {
    val context = session.view.inContext
    val sketches = session.sketchesShown(camera(), width to height)
    val order = session.profileOrder()
    val swept = order.filterIsInstance<ProfileDefinition.Sketched>().flatMap { profile ->
        session.regionsIn(profile).map { Input.Region(profile.sketch, it) }
    }.toSet()
    val hovered = if (session.awaitsSketches) session.view.regionHovered else context?.hovered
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
    val outlines = session.profileOutlines(order)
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
        val tops = outlines.map { outline ->
            outline.mapNotNull { camera().project(it, width, height)?.pixel }.minByOrNull { it.y }
                ?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        }
        badgesApart(tops, ceil(2 * NUMBER.toPx()).toInt()).forEachIndexed { index, at ->
            if (at == null) return@forEachIndexed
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
