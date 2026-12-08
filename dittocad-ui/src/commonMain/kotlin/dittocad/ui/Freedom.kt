// It sizes what a part's volumes are across, the same wherever they are drawn ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import dittocad.constraints.Motion
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.PartId
import dittocad.viewport.Annotation
import dittocad.viewport.InPart
import kotlin.math.abs

/**
 * How [part] can still move, as a mark beside its name: an open lock where it moves, a closed one where it stays; its
 * tooltip says how. On a part or an instance alone, never the document's or an assembly's (report 622).
 */
@Composable
internal fun FreedomMark(session: Session, part: PartId) {
    val said = session.freedomOf(part)
    val stays = said == HELD_FAST
    HoverTooltip(tooltip = { Tip(if (said == FREELY) MOVES_FREELY else said) }) {
        Icon(
            if (stays) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
            said,
            Modifier.padding(horizontal = 6.dp).size(16.dp).testTag(FREEDOM_MARK),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Marks how a part can move, beside its name. */
const val FREEDOM_MARK = "freedom-mark"

private val FOLLOWED: String get() = Language.spoken.movesFreelyThePartsJoinedTo()
private val HELD_FAST: String get() = Language.spoken.fixedByItsJoints()
private val FREELY: String get() = Language.spoken.freelyNoJointHoldsIt()
private val MOVES_FREELY: String get() = Language.spoken.movesFreelyNoJointHoldsIt()

/**
 * How [part] can still move with the document's joints, in words: held fast, free of every joint, or the ways it
 * slides and turns.
 */
internal fun Session.freedomOf(part: PartId): String {
    val holding = document.joints.filter { !it.holds.stops }
    // The first part a joint holds is where the others are placed from: it moves freely, they follow it.
    val anchor = document.parts.firstOrNull { held -> holding.any { it.a.part == held.id || it.b.part == held.id } }?.id
    return when {
        holding.none { it.a.part == part || it.b.part == part } -> FREELY
        part == anchor -> FOLLOWED
        else -> motionsOf(part)
    }
}

/** The ways [part] slides and turns as its joints let it, in words; held fast where it does neither. */
private fun Session.motionsOf(part: PartId): String {
    val motions = joined().motions[part].orEmpty()
    if (motions.isEmpty()) return HELD_FAST
    val slides = motions.filterIsInstance<Motion.Translation>().map { Language.spoken.slidesAlong(wayOf(it.direction)) }
    val turns = motions.filterIsInstance<Motion.Rotation>().map { Language.spoken.turnsAbout(wayOf(it.direction)) }
    return (slides + turns).joinToString(", ").replaceFirstChar(Char::uppercase)
}

/** How [part] can still move, written over the middle of it as drawn, while the document is looked at whole and has joints. */
internal fun Session.freedomNote(part: PartId): Annotation.Note? {
    if (view.inPart || document.joints.isEmpty()) return null
    val bodies = view.drawing.bodiesOf(part).mapNotNull { view.drawing.scene.body(it.value) }.ifEmpty { return null }
    val drawn = bodies.mapNotNull { it.box }.reduceOrNull { all, next -> all.union(next) } ?: return null
    return Annotation.Note(drawn.center, freedomOf(part))
}

/**
 * How [part] can still move, drawn on it as the document is looked at whole: its note over its middle, an arrow through
 * it along each way it slides, and an arc round each axis it turns about, most of the way round.
 */
internal fun Session.freedomShown(part: PartId): List<Annotation> {
    val note = freedomNote(part) ?: return emptyList()
    val bodies = view.drawing.bodiesOf(part).mapNotNull { view.drawing.scene.body(it.value) }
    // As long as its volumes are across where they stand, about their middle where they are drawn ([freedomNote]'s).
    val bounds = bodies.map { it.body.bounds }.reduceOrNull { all, next -> all.union(next) } ?: return listOf(note)
    val centre = note.at
    val size = (bounds.max - bounds.min).length * HALF
    if (size <= 0.0) return listOf(note)
    val seen = viewFrame().inverse()
    val marks = joined().motions[part].orEmpty().map { motion ->
        when (motion) {
            is Motion.Translation -> {
                val way = seen.direction(motion.direction).normalized()
                Annotation.Span(centre - way * size, centre + way * size, null, SLIDES)
            }
            is Motion.Rotation -> {
                val axis = seen.direction(motion.direction).normalized()
                val point = seen.point(motion.point)
                val vertex = point + axis * ((centre - point) dot axis)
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
