package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.ElementId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature

/**
 * The face of the original that [face] repeats, where it is a face of a pattern's, a mirror's or an instance's copy,
 * through copies of copies; else [face] itself. A copy's faces are its maker's id, a pattern's the copy's place after
 * it, then the face it copies, so an edit made on any copy is made on the original and every copy follows it (owner,
 * 2026-11-16).
 */
fun Part.originalOf(face: FaceName): FaceName = generateSequence(face) { copied(it)?.first }.last()

/**
 * The face of the original [face] repeats where every copy on the way repeats a whole volume as the features before it
 * leave it, so a feature added to the original, as a face moved, shows on every copy; null where any copies a feature's
 * own volume, which only that feature's sizes change, or [face] is no copy's.
 */
fun Part.followedOriginalOf(face: FaceName): FaceName? {
    val chain = generateSequence(copied(face)) { (copied, _) -> copied(copied) }.toList()
    return chain.lastOrNull()?.first?.takeIf { chain.all { it.second } }
}

/** The face [face] copies, one level back, and whether the copy repeats a whole volume; null where it is no copy's. */
private fun Part.copied(face: FaceName): Pair<FaceName, Boolean>? {
    val maker = makerOf(face)
    val prefix = "${maker.value}$ROLE"
    val rest = face.value.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)?.takeIf { it.isNotEmpty() } ?: return null
    // An instance places again what its source makes with all its features, so it follows every edit made in it.
    if (elementsById[ElementId(maker.value)]?.link != null) return FaceName(rest) to true
    val definition = featureOrNull(maker)?.definition
    val copied = when (definition) {
        is MirrorFeature -> rest
        is PatternFeature -> rest.substringBefore(ROLE).takeIf { place -> place.isNotEmpty() && place.all(Char::isDigit) }
            ?.let { rest.substringAfter(ROLE) }
        else -> null
    }?.takeIf { it.isNotEmpty() }
    return copied?.let { FaceName(it) to (definition?.repeatedBody != null) }
}

private const val ROLE = '.'
