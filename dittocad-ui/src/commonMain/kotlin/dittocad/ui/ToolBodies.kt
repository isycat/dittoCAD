package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.topology.Body
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.frameOn
import dittocad.viewport.Fade
import dittocad.viewport.Rgb
import dittocad.viewport.SceneBody
import dittocad.viewport.faded
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The tool volume [body] of [feature], meshed as [mesh], as the viewport draws it in its edit context: green for an add,
 * red for a cut or an intersection, as the elements panel marks them; one that runs on without end fading out past where
 * it acts ([fadesOf]).
 */
internal fun Session.toolBody(feature: FeatureId, body: Body, mesh: BodyMesh): SceneBody {
    val made = part.featureOrNull(feature)
    val fades = made?.let { fadesOf(it, mesh) }.orEmpty()
    val (drawn, shown) = if (fades.isEmpty()) mesh to emptyList() else faded(mesh, fades)
    val colour = if (made?.definition?.operation is Operation.Add) ADD_COLOUR else TOOL_COLOUR
    return SceneBody(Session.TOOL + feature.value, body, drawn, colour, shown = shown)
}

/**
 * How the tool volume of [feature], meshed as [mesh], fades out where it runs on without end, each way it does: an
 * extrusion run through all along its way ([throughAll]), the side a plane cuts away along the plane's normal and across
 * it ([beyondPlane]). None for a volume with an end every way.
 */
internal fun Session.fadesOf(feature: Feature, mesh: BodyMesh): List<Fade> {
    val box = mesh.box ?: return emptyList()
    val met = evaluation.bodies.values.map { it.bounds }.filter { it.overlaps(box) }
    return when (val definition = feature.definition) {
        is ExtrudeFeature -> listOfNotNull(throughAll(feature, definition, mesh, met))
        is PlaneCutFeature -> beyondPlane(mesh, evaluation.bodies.values.map { it.bounds })
        else -> emptyList()
    }
}

/**
 * An extrusion run through all, [definition] of [feature], meshed as [mesh]: whole as far along its way as [met], the
 * boxes of the volumes it meets, reach, its profile's end where it is, and fading out past where it acts at each end
 * that runs on, over half the larger of how far it acts and how wide it is. Null for one with an end at each end, or
 * whose way is not one its caps square to.
 */
private fun Session.throughAll(feature: Feature, definition: ExtrudeFeature, mesh: BodyMesh, met: List<Aabb>): Fade? {
    val runs = (definition.extent as? Extent.ThroughAll)?.direction ?: return null
    val way = wayOf(feature, definition)?.normalized() ?: return null
    // Its caps square to its way, else it is drawn as it is.
    if (axesOf(mesh).none { abs(abs(it dot way) - 1.0) <= SQUARE }) return null
    val box = mesh.box ?: return null
    val extent = reachOf(box, way)
    val acting = met.takeIf { it.isNotEmpty() }?.map { reachOf(it, way) }
        ?.let { reaches -> reaches.minOf { it.start }.coerceIn(extent) to reaches.maxOf { it.endInclusive }.coerceIn(extent) }
    val whole = when (runs) {
        Direction.ALONG -> extent.start..(acting?.second ?: extent.start)
        Direction.AGAINST -> (acting?.first ?: extent.endInclusive)..extent.endInclusive
        Direction.BOTH -> (acting ?: ((extent.start + extent.endInclusive) / 2).let { it to it }).let { (from, to) -> from..to }
    }
    val size = box.max - box.min
    val across = sqrt(maxOf(0.0, (size dot size) - (size dot way) * (size dot way)))
    val length = FADE_SHARE * maxOf(across, whole.endInclusive - whole.start)
    return Fade(way, whole, length, runs != Direction.ALONG, runs != Direction.AGAINST)
}

/**
 * The side a plane cuts away, meshed as [mesh], a box reaching past every volume: whole as far as [all], the boxes of
 * the part's volumes, reach each way, its face on the plane where it is, and fading out past them every other way, over
 * half the most they reach any way. None where there is nothing, or the plane lies past everything.
 */
private fun beyondPlane(mesh: BodyMesh, all: List<Aabb>): List<Fade> {
    if (all.isEmpty()) return emptyList()
    val points = mesh.faces.flatMap { it.positions }
    val ways = axesOf(mesh).map { way ->
        val extent = points.map { it dot way }.let { it.min()..it.max() }
        val acting = all.map { reachOf(it, way) }.let { it.minOf { r -> r.start }..it.maxOf { r -> r.endInclusive } }
        Triple(way, extent, acting)
    }
    val length = FADE_SHARE * ways.maxOf { (_, _, acting) -> acting.endInclusive - acting.start }
    val fades = ways.map { (way, extent, acting) ->
        val before = extent.start < acting.start - SQUARE
        val after = extent.endInclusive > acting.endInclusive + SQUARE
        Fade(way, maxOf(extent.start, acting.start)..minOf(extent.endInclusive, acting.endInclusive), length, before, after)
    }
    return fades.takeIf { all -> all.none { it.whole.isEmpty() } }.orEmpty().filter { it.before || it.after }
}

/** The ways [mesh]'s flat faces face, one of each pair facing opposite ways. */
private fun axesOf(mesh: BodyMesh): List<Vec3> = mesh.faces.mapNotNull { (it.face.surface as? Plane)?.frame?.z?.normalized() }
    .fold(emptyList()) { kept, way -> if (kept.any { abs(abs(it dot way) - 1.0) <= SQUARE }) kept else kept + way }

/** The way [definition], [feature]'s extrusion, runs, in the part: its sketch's normal, or its plane's in its element. */
private fun Session.wayOf(feature: Feature, definition: ExtrudeFeature): Vec3? = when (val profile = definition.profile) {
    is ProfileDefinition.Sketched -> evaluation.sketches[profile.sketch]?.frame?.z
    is ProfileDefinition.Drawn -> frameOn(definition.plane, Vec3.ZERO).z.let { z ->
        evaluation.frames[feature.element]?.direction(z) ?: z
    }
    else -> null
}

/** How far along [way] [box] reaches, from the origin: its nearest corner's distance to its farthest's. */
private fun reachOf(box: Aabb, way: Vec3): ClosedFloatingPointRange<Double> = box.corners.map { it dot way }.let { it.min()..it.max() }

/** [this] kept within [range]. */
private fun Double.coerceIn(range: ClosedFloatingPointRange<Double>) = coerceIn(range.start, range.endInclusive)

// The colours of a tool volume, painted see-through: a cut's or an intersection's, and an add's, the elements panel's
// colour for what adds.
private val TOOL_COLOUR = Rgb(220, 80, 80)
private val ADD_COLOUR = Rgb(159, 217, 168)

// A tool fades out over this share of the larger of how far it acts along its way and how wide it is.
private const val FADE_SHARE = 0.5

// A cap is square to the way where their directions differ by less than this.
private const val SQUARE = 1e-6

/**
 * The tool volume of [feature], an operation of the part being edited, as the viewport draws it, under an id of its own
 * ([Session.TOOL]), as [toolBody] draws it; null where it has none. Made once for each result of the part.
 */
internal fun Session.toolDrawn(feature: FeatureId): SceneBody? {
    val result = drawnResult
    val tools = result.tools
    tools[feature]?.let { return it }
    val body = result.evaluation.tools[feature] ?: return null
    return toolBody(feature, body, meshOf(body).first).also { tools[feature] = it }
}
