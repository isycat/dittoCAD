// It sizes the part's own walls where their solids stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.DraftFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.PlaneReference
import dittocad.model.document.ShellFeature
import dittocad.model.evaluation.frameOn
import dittocad.viewport.Annotation
import dittocad.viewport.InPart
import dittocad.viewport.Scene
import kotlin.math.abs

/**
 * The thickness of [feature]'s walls, a shell's, with [parameters]' values: across a wall, from a corner of a flat face
 * of the hollow to the flat face of the outside it lies behind, at the corner each view sees best, highest on the screen;
 * none where its thickness does not evaluate or no such pair of faces is in [scene].
 */
internal fun wallSize(feature: Feature, parameters: Map<String, Quantity>, scene: Scene): ByView<DrivenSize?>? {
    val shell = feature.definition as? ShellFeature ?: return null
    val thickness = quantityOf(shell.thickness, parameters, Dimension.LENGTH) ?: return null
    val prefix = "${feature.id.value}."
    // The hollow's faces found by what made them, and the outside's each looked for on its own body first: never every
    // face of the model asked, as each frame of a turn would.
    val across = MadeFaces.of(scene).of(feature.id).filter { it.mesh.face.name.value.startsWith(prefix) }.flatMap { made ->
        val inner = made.mesh
        val name = inner.face.name.value.removePrefix(prefix)
        val outer = (
            scene.keyNamed(made.body.id, FaceName(name))
                ?: scene.bodies.firstNotNullOfOrNull { scene.keyNamed(it.id, FaceName(name)) }
            )?.face?.surface as? Plane
        val behind = inner.face.surface as? Plane
        if (outer == null || behind == null) return@flatMap emptyList()
        inner.positions.map { corner -> corner to corner + outer.frame.z * ((outer.frame.origin - corner) dot outer.frame.z) }
    }.filter { (from, to) -> abs(from.distanceTo(to) - thickness.value) <= thickness.value * SAME }
    if (across.isEmpty()) return null
    val text = sizeLabel(shell.thickness, thickness)
    return ByView { view ->
        // Whether each is seen is a ray cast through the model: asked, each frame of a turn, only of the corners that
        // could still beat the best found, never of every corner of the walls.
        val upwards = { middle: Vec3 -> (middle dot view.camera.up) / (1.0 + abs(middle dot view.camera.up)) }
        val (from, to) = bestScored(across, { (from, to) -> SEEN + upwards((from + to) * HALF) }) { (from, to) ->
            val middle = (from + to) * HALF
            (if (view.visible(middle)) SEEN else 0.0) + (middle dot view.camera.up) / (1.0 + abs(middle dot view.camera.up))
        } ?: return@ByView null
        val square = (view.camera.up - (to - from).normalized() * (view.camera.up dot (to - from).normalized())).takeIf {
            it.length > 0.0
        }?.normalized()
        DrivenSize(SizeField.THICKNESS.label, shell.thickness, Annotation.Span(from, to, square, text))
    }
}

/**
 * The angle [feature], a draft, tilts its faces by, with [parameters]' values: at a point of a face it drafted, where
 * the face crosses its neutral plane, from the way it pulls round to the face; on the face turned most to the viewer
 * of each view, at its point seen best. Its neutral plane is its principal plane through its point, or [read], where
 * the plane or flat face it follows lies. None where its numbers do not evaluate, the plane it follows is not there or
 * none of its faces is in [scene].
 */
internal fun draftSize(feature: Feature, parameters: Map<String, Quantity>, scene: Scene, read: Frame?): ByView<DrivenSize?>? {
    val draft = feature.definition as? DraftFeature ?: return null
    val angle = quantityOf(draft.angle, parameters, Dimension.ANGLE) ?: return null
    val plane = when (val named = draft.plane) {
        is PlaneReference.Principal -> named.origin.map { quantityOf(it, parameters, Dimension.LENGTH)?.value }
            .takeIf { null !in it }?.filterNotNull()?.let { frameOn(named.plane, Vec3(it[0], it[1], it[2])) }
        is PlaneReference.Construction, is PlaneReference.Face, is PlaneReference.Fixed -> read
    } ?: return null
    val neutral = if (draft.flipped) Frame(plane.origin, plane.x, -plane.y) else plane
    val named = draft.faces.map { it.value }.toSet()
    val points = scene.bodies.filterNot { ofAnotherPart(it.id) }.flatMap { it.mesh.faces }.filter { face ->
        face.face.name.value in named ||
            face.face.origins.any { it.value in named }
    }
        .flatMap { face -> face.positions.zip(face.normals) }
    val middle = points.fold(Vec3.ZERO) { sum, (point, _) -> sum + point } / points.size.toDouble()
    val reach = points.maxOfOrNull { (point, _) -> point.distanceTo(middle) }?.takeIf { it > 0.0 } ?: return null
    val text = sizeLabel(draft.angle, angle)
    // The angle drawn at each point: made once, however often the view turns back to it.
    val drawn = Answers<Annotation.Angle, DrivenSize>()
    return ByView { view ->
        tilted(points, middle to reach, neutral, view, text)?.let {
            drawn.of(it) { DrivenSize(SizeField.ANGLE.label, draft.angle, it, dimension = Dimension.ANGLE) }
        }
    }
}

/**
 * The tilt of a drafted face from [neutral]'s pull, its normal, written [text]: at the one of [points], each with the
 * face's normal there, turned most to the viewer [view] has and seen, nearest their middle, as far as their reach
 * ([spread]), from the pull round to the face's line up it, where that line crosses the neutral plane; null where none
 * of them tilts towards the pull.
 */
private fun tilted(
    points: List<Pair<Vec3, Vec3>>,
    spread: Pair<Vec3, Double>,
    neutral: Frame,
    view: SizeView,
    text: String,
): Annotation.Angle? {
    val pull = neutral.z
    val (middle, reach) = spread
    // Whether a point is seen is a ray cast through the model: asked only of the points that could still beat the best.
    val (at, normal) = checkNotNull(
        bestScored(points, { (point, normal) ->
            (normal dot view.camera.facing) + SEEN - point.distanceTo(middle) / reach
        }) { (point, normal) ->
            (normal dot view.camera.facing) + (if (view.visible(point)) SEEN else 0.0) - point.distanceTo(middle) / reach
        },
    )
    // Up the face, the way it pulls: its line square to the neutral plane's crossing.
    val up = (pull - normal * (pull dot normal)).takeIf { it.length > 0.0 && (it dot pull) > 0.0 }?.normalized() ?: return null
    val vertex = at - up * (((at - neutral.origin) dot pull) / (up dot pull))
    return Annotation.Angle(vertex, pull, up, reach * ARC, text)
}

private const val HALF = 0.5
private const val SEEN = 3.0

// A corner this share nearer or farther than the thickness is not across a wall.
private const val SAME = 1e-9

// An angle's arc reaches this share of the way to the face's farthest point.
private const val ARC = 0.4
