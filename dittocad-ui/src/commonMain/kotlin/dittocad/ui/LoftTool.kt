// It reads a face's edges and names where its solid stands ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.Drop
import com.isycat.compose.ditto.ItemList
import com.isycat.compose.ditto.ListItem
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
internal fun profilesOf(picked: PickedProfiles): List<ProfileDefinition> = picked.sketches.flatMap { (sketch, regions) ->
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

/** Marks the list of a loft's profiles in its inspector. */
const val LOFT_PROFILES = "loft-profiles"

/**
 * The profiles [feature], [loft], runs through, in its order: each named, dragged earlier or later, or taken out; a
 * sketch's opens it. [foot] stands under them.
 */
@Composable
@NonRestartableComposable
internal fun PanelStack.LoftProfiles(
    session: Session,
    feature: FeatureId,
    loft: LoftFeature,
    foot: @Composable ColumnScope.() -> Unit = {},
) {
    if (loft.profiles.isEmpty()) return
    fun setTo(profiles: List<ProfileDefinition>) = session.update(feature) { it.copy(definition = loft.copy(profiles = profiles)) }

    // Told apart by what each is, and one held twice by which of the two it is.
    val keys = loft.profiles.mapIndexed { at, profile -> profile to loft.profiles.take(at).count { it == profile } }
    val items = keys.mapIndexed { at, key ->
        val link = linkOf(key.first)
        ListItem(
            key,
            "${at + 1}  ${link?.let(session::nameOf).orEmpty()}",
            icon = if (link is Link.Sketch) Icons.Outlined.Draw else Icons.Outlined.CropSquare,
        )
    }
    InspectorSection(Panel.PROFILES, Language.spoken.profiles()) {
        ItemList(
            items,
            picked = null,
            onPick = { key -> (key?.first?.let(::linkOf) as? Link.Sketch)?.let { session.openSketch(it.sketch) } },
            modifier = Modifier.testTag(LOFT_PROFILES),
            onRemove = { key -> setTo(loft.profiles.without(keys.indexOf(key))) },
            onMove = { key, to -> setTo(keys.moved(key, to).map { it.first }) },
        )
        foot()
    }
}

/** What [profile] is read from; null for one drawn in the loft itself. */
private fun linkOf(profile: ProfileDefinition): Link? = when (profile) {
    is ProfileDefinition.Sketched -> Link.Sketch(profile.sketch, profile.regions)
    is ProfileDefinition.Face -> Link.Face(profile.link)
    is ProfileDefinition.Frozen -> profile.from
    is ProfileDefinition.Drawn -> null
}

/** This list with [key] let go at [to]. */
internal fun <K> List<K>.moved(key: K, to: Drop<K>): List<K> {
    val rest = this - key
    val at = rest.indexOf(to.at)
    if (at < 0) return this
    return rest.toMutableList().apply { add(if (to.where == Drop.Where.After) at + 1 else at, key) }
}
