package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.lifted
import dittocad.viewport.Camera

/**
 * The regions of [sketches] under [pixel], the one in front first, as a loft's lie one behind another; without those
 * [face] covers.
 */
internal fun regionsUnder(
    session: Session,
    sketches: Collection<FeatureId>,
    camera: Camera,
    size: Pair<Int, Int>,
    pixel: Offset,
    face: Covering? = null,
): List<Input.Region> {
    val on = Vec2(pixel.x.toDouble(), pixel.y.toDouble())
    val eye = camera.ray(on.x, on.y, size.first, size.second)
    return sketches.mapNotNull { sketch ->
        val solved = session.evaluation.sketches[sketch] ?: return@mapNotNull null
        val at = onPlane(camera, solved.frame, on, size.first, size.second) ?: return@mapNotNull null
        val depth = (lifted(solved.frame, at) - eye.origin) dot eye.direction
        val covered = face != null && sketch in face.made && depth > face.depth + Tolerance.DEFAULT.linear
        if (covered) null else regionAt(solved, at)?.let { Input.Region(sketch, it) to depth }
    }.sortedBy { it.second }.map { it.first }
}

/**
 * The region a click at [pixel] picks for the tool waiting for a sketch: the one in front it is in, of every sketch
 * shown, unless a flat [face] covers it. For a loft, which runs through one region at each profile, a click on [curve]
 * picks the region of its sketch nearest there; for a sweep a curve means its sketch whole. Null where no such tool
 * waits, or there is none.
 */
internal fun waitingRegionUnder(
    session: Session,
    camera: Camera,
    size: Pair<Int, Int>,
    pixel: Offset,
    curve: SketchCurveKey?,
    face: Covering? = null,
): Input.Region? {
    if (!session.awaitsSketches) return null
    if (curve == null) return regionsUnder(session, session.sketchesShown, camera, size, pixel, face).firstOrNull()
    val solved = session.evaluation.sketches[curve.sketch]?.takeIf { session.view.waiting?.command?.id == SketchCommands.LOFT }
    return solved?.let { onPlane(camera, it.frame, Vec2(pixel.x.toDouble(), pixel.y.toDouble()), size.first, size.second) }
        ?.let { regionNearest(solved, it) }?.let { Input.Region(curve.sketch, it) }
}

/**
 * Picks [region] for the tool waiting for a sketch beside what it has, or takes it out where it is picked; a sketch
 * picked whole gives way to the region clicked.
 */
internal fun Session.pickWaitingRegion(region: Input.Region) {
    val whole = Selection.Feature(region.sketch) in view.selection.rows
    val held = when {
        whole -> regionsIn(ProfileDefinition.Sketched(region.sketch)).takeIf { it.size == 1 }.orEmpty()
        else -> regionsPicked(region.sketch)
    }
    val next = if (region.region in held) held - region.region else held + region.region
    val picked = withRegions(view.selection, region.sketch, next)
    view.select(if (next.isEmpty() && picked == Selection.Feature(region.sketch)) Selection.Empty else picked)
}

/** Whether sketch [id] is one its eye shows: drawn, its profiles there to click, whenever a tool takes profiles. */
internal fun Session.sketchShown(id: FeatureId): Boolean = id !in view.hiddenDatums

/** The sketches a tool that takes profiles draws: every one whose eye is on, whatever covers it or uses it already. */
internal val Session.sketchesShown: List<FeatureId> get() = evaluation.sketches.keys.filter(::sketchShown)

/** The regions the selection picks, of every sketch. */
internal fun regionsPicked(selection: Selection): Set<Input.Region> = selection.rows.filterIsInstance<Selection.Regions>()
    .flatMap { picked -> picked.regions.map { Input.Region(picked.sketch, it) } }.toSet()
