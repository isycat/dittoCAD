// It reads a face's edges and names where its solid stands ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.Link
import dittocad.model.document.LoftFeature
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.isWithin
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.makerOf
import dittocad.viewport.InPart

/** What a loft is first named, and what kind it is said to be. */
internal const val LOFT = "loft"

/**
 * Whether [picked] is profiles enough for a loft, with nothing beside them it would not use: regions of one sketch are
 * not, however many, as they lie in one plane and nothing runs between them.
 */
internal fun lofts(picked: PickedProfiles): Boolean = LoftFeature.runsThrough(picked.count) && picked.edges.isEmpty()

/** The profiles of a loft through what is [picked]: each region of a sketch one of its own, as each flat face is. */
private fun profilesOf(picked: PickedProfiles): List<ProfileDefinition> = picked.sketches.flatMap { (sketch, regions) ->
    regions?.map { ProfileDefinition.Sketched(sketch, listOf(it)) } ?: listOf(ProfileDefinition.Sketched(sketch))
} + picked.faces.map { ProfileDefinition.Face(linkTo(BodyId(it.body), it.name)) }

/** Whether a volume can run through [picked]: no two of its faces share an edge, as nothing runs between those. */
internal fun loftsBetween(picked: PickedProfiles): Boolean {
    val edges = picked.faces.flatMap { face -> face.face.edges.distinct().map { face.body to it } }
    return edges.size == edges.toSet().size
}

/**
 * Makes a loft through every profile [picked] holds, in the innermost element holding what they lie on, linked to each,
 * and opens it as a tool: each region or flat face clicked goes in or is taken out, and Enter applies it.
 */
internal fun Session.loftThrough(picked: PickedProfiles) {
    val from = view.selection
    val definition = LoftFeature(inTurn(profilesOf(picked)))
    val level = part.levelFor(definition, view.editing, evaluation)
    val (next, id) = part.made(freeName(LOFT, part.features.map { it.name }), definition, level)
    change(next)
    if (!part.isWithin(level, view.editing)) view.enter(level)
    made(id, from)
}

/** The sketches whose regions [loft] can take, its own and every other of the part, as its context shows them. */
internal fun Session.loftSketches(loft: LoftFeature): List<FeatureId> = (loft.sketchesRead + sketchesShown).distinct()

/** The regions of [sketch] that [loft] runs through. */
internal fun Session.loftedRegions(loft: LoftFeature, sketch: FeatureId): List<String> =
    loft.profiles.filterIsInstance<ProfileDefinition.Sketched>().filter { it.sketch == sketch }.flatMap(::regionsIn)

/** The flat face [pick] is on, as loft [feature], [loft], finds it where it runs through it already; null on one of its own. */
internal fun Session.loftFaceAt(feature: FeatureId, loft: LoftFeature, pick: Pick?): Input.Profile? {
    val key = (pick as? Pick.OnFace)?.key?.takeIf { it.isOn(Plane::class) && toolOf(it.body) == null && makerOf(it.name) != feature }
        ?: return null
    val held = loft.faceLinksRead.firstOrNull { it.body.value == key.body && FaceName(it.made) in key.face.origins }
    return Input.Profile(held ?: linkTo(BodyId(key.body), key.name))
}

/** [loft] with [face] a profile of it, or taken out where [on]. */
internal fun Session.withLoftFace(loft: LoftFeature, face: Input.Profile, on: Boolean): LoftFeature =
    ProfileDefinition.Face(face.face).let { if (on) loft.copy(profiles = loft.profiles - it) else withLoftProfile(loft, it) }

/**
 * [loft] with [region] of [sketch] a profile of it, or taken out where it is one. Where it holds that sketch with no one
 * region said, the sketch whole or a region gone from it, [region] is the one meant.
 */
internal fun Session.withLoftRegion(loft: LoftFeature, sketch: FeatureId, region: String): LoftFeature {
    val taken = ProfileDefinition.Sketched(sketch, listOf(region))
    val there = evaluation.sketches[sketch]?.let(::regionsOf).orEmpty().map { it.name }
    fun runsThrough(profile: ProfileDefinition) =
        (profile as? ProfileDefinition.Sketched)?.takeIf { it.sketch == sketch }?.let { regionsIn(it).filter(there::contains) }
    val own = loft.profiles.indexOfFirst { runsThrough(it) == taken.regions }
    if (own >= 0) return loft.copy(profiles = loft.profiles.without(own))
    val open = loft.profiles.indexOfFirst { profile -> runsThrough(profile)?.let { it.size != 1 } == true }
    if (open < 0) return withLoftProfile(loft, taken)
    return loft.copy(profiles = loft.profiles.mapIndexed { index, profile -> if (index == open) taken else profile })
}

// Where it lies among the others; where those go in an order of their own, put among them as they are.
private fun Session.withLoftProfile(loft: LoftFeature, profile: ProfileDefinition): LoftFeature = loft.copy(
    profiles = if (inTurn(loft.profiles) ==
        loft.profiles
    ) {
        inTurn(loft.profiles + profile)
    } else {
        placedAmong(loft.profiles, profile)
    },
)

private fun List<ProfileDefinition>.without(at: Int) = filterIndexed { index, _ -> index != at }

/** Marks each profile in a loft's inspector. */
const val LOFT_PROFILE = "loft-profile"

/** The profiles [feature], [loft], runs through, in its order: each named, put earlier or later, or taken out. */
@Composable
internal fun LoftProfiles(session: Session, feature: FeatureId, loft: LoftFeature) {
    fun setTo(profiles: List<ProfileDefinition>) = session.update(feature) { it.copy(definition = loft.copy(profiles = profiles)) }

    fun swapped(at: Int) = loft.profiles.toMutableList().apply { add(at + 1, removeAt(at)) }
    Heading(Language.spoken.profiles())
    loft.profiles.forEachIndexed { index, profile ->
        Row(Modifier.fillMaxWidth().testTag(LOFT_PROFILE), verticalAlignment = Alignment.CenterVertically) {
            Text("${index + 1}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = NUMBER_GAP))
            val link = when (profile) {
                is ProfileDefinition.Sketched -> Link.Sketch(profile.sketch, profile.regions)
                is ProfileDefinition.Face -> Link.Face(profile.link)
                is ProfileDefinition.Frozen -> profile.from
                is ProfileDefinition.Drawn -> null
            }
            link?.let { LinkName(session, it, Modifier.weight(1f)) }
            PanelButton(Icons.Outlined.ArrowUpward, Language.spoken.moveUp(), enabled = index > 0) { setTo(swapped(index - 1)) }
            PanelButton(Icons.Outlined.ArrowDownward, Language.spoken.moveDown(), enabled = index < loft.profiles.lastIndex) {
                setTo(swapped(index))
            }
            PanelButton(Icons.Outlined.Delete, Language.spoken.takeOutOf(session.nameOf(feature))) { setTo(loft.profiles.without(index)) }
        }
    }
}

private val NUMBER_GAP = 8.dp
