package dittocad.ui

import dittocad.constraints.Motion
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.PartId
import dittocad.viewport.Annotation
import kotlin.math.abs

/**
 * How [part] can still move with the document's joints, in words: held fast, free of every joint, or the ways it
 * slides and turns.
 */
internal fun Session.freedomOf(part: PartId): String {
    if (part == document.parts.first().id) return "Stays where it is: the first part"
    val joined = document.joints.any { !it.holds.stops && (it.a.part == part || it.b.part == part) }
    if (!joined) return "Freely: no joint holds it"
    val motions = joined().motions[part].orEmpty()
    if (motions.isEmpty()) return "Held fast by its joints"
    val slides = motions.filterIsInstance<Motion.Translation>().map { "slides along ${wayOf(it.direction)}" }
    val turns = motions.filterIsInstance<Motion.Rotation>().map { "turns about ${wayOf(it.direction)}" }
    return (slides + turns).joinToString(", ").replaceFirstChar(Char::uppercase)
}

/** How [part] can still move, written over the middle of it as drawn, while the document is looked at whole and has joints. */
internal fun Session.freedomNote(part: PartId): Annotation.Note? {
    if (view.inPart || document.joints.isEmpty()) return null
    val bodies = view.drawing.scene.bodies.filter { view.drawing.partOf(it.id) == part }.ifEmpty { return null }
    val bounds = bodies.map { it.body.bounds }.reduce { all, next -> all.union(next) }
    return Annotation.Note(bounds.center, freedomOf(part))
}

/**
 * How [part] can still move, drawn on it as the document is looked at whole: its note over its middle, an arrow through
 * it along each way it slides, and an arc round each axis it turns about, most of the way round.
 */
internal fun Session.freedomShown(part: PartId): List<Annotation> {
    val note = freedomNote(part) ?: return emptyList()
    val bodies = view.drawing.scene.bodies.filter { view.drawing.partOf(it.id) == part }
    val bounds = bodies.map { it.body.bounds }.reduce { all, next -> all.union(next) }
    val size = (bounds.max - bounds.min).length * HALF
    if (size <= 0.0) return listOf(note)
    val seen = (joined().placements[seenAs] ?: Transform.IDENTITY).inverse()
    val marks = joined().motions[part].orEmpty().map { motion ->
        when (motion) {
            is Motion.Translation -> {
                val way = seen.direction(motion.direction).normalized()
                Annotation.Span(bounds.center - way * size, bounds.center + way * size, null, SLIDES)
            }
            is Motion.Rotation -> {
                val axis = seen.direction(motion.direction).normalized()
                val point = seen.point(motion.point)
                val vertex = point + axis * ((bounds.center - point) dot axis)
                val from = axis.anyPerpendicular()
                Annotation.Angle(vertex, from, -(axis cross from), size * ARC, TURNS, about = axis)
            }
        }
    }
    return listOf(note) + marks + redundantShown(part)
}

/**
 * Each joint of [part] the others already hold, which changes nothing, said where its faces are drawn, as a joint that
 * cannot hold is: so a joint repeated is seen on the model, not only in its inspector.
 */
internal fun Session.redundantShown(part: PartId): List<Annotation> {
    val joints = document.joints
    return joined().redundant.mapNotNull { index -> joints.getOrNull(index)?.takeIf { it.a.part == part || it.b.part == part } }
        .mapNotNull { joint -> jointFacesAt(joint).firstOrNull()?.let { Annotation.Note(it, "${joint.name}: $REDUNDANT") } }
}

/** [direction] in words: X, Y or Z where it runs along one, else its three parts. */
private fun wayOf(direction: Vec3): String {
    val unit = direction.normalized()
    return listOf("X" to Vec3.X, "Y" to Vec3.Y, "Z" to Vec3.Z).firstOrNull { (_, axis) -> abs(abs(unit dot axis) - 1.0) <= ALONG }?.first
        ?: "(${Units.written.number(unit.x)}, ${Units.written.number(unit.y)}, ${Units.written.number(unit.z)})"
}

// Directions this near one way are one.
private const val ALONG = 1e-6

private const val HALF = 0.5
private const val ARC = 0.6
private const val SLIDES = "slides"
private const val TURNS = "turns"
