package dittocad.ui

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.relinked
import dittocad.model.document.snapLinksOf
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.faceLinks
import dittocad.model.evaluation.faces
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey
import kotlin.concurrent.Volatile

/**
 * The faces [feature] reads, or moves, that no volume has now, whose makers are not merely suppressed (bringing those
 * back is a fix of its own): each a face gone with what made it, to be replaced by one the user picks.
 */
internal fun Session.goneFacesOf(feature: Feature): List<FaceReference> {
    val definition = feature.definition
    val read = (definition.facesRead + definition.facesMoved).distinct()
    if (read.isEmpty()) return emptyList()
    val faces = KeptNames.of(evaluation.bodies.laidOutView())
    // A face read by link is found again by its link ([goneLinksOf]).
    val linked = feature.faceLinks.map { FaceReference(it.made) }.toSet()
    return read.filter { reference ->
        reference !in linked && FaceName(reference.value) !in faces && !suppressedMaker(reference.value)
    }
}

/**
 * Every name the faces of the last bodies asked about go by, their own and those they came from, one entry: a failure
 * shown asks again at every pick, and a motor encoder file's names made 17 MB a pick (BenchPickTest).
 */
private object KeptNames {
    private class Kept(val bodies: Map<BodyId, Body>, val names: Set<FaceName>)

    @Volatile
    private var last: Kept? = null

    fun of(bodies: Map<BodyId, Body>): Set<FaceName> {
        last?.takeIf { it.bodies === bodies }?.let { return it.names }
        val names = bodies.values.flatMap { body -> body.faces.flatMap { listOf(it.name) + it.origins } }.toSet()
        last = Kept(bodies, names)
        return names
    }
}

/**
 * The faces [feature] is found by, by link, that no volume has now, whose makers are not merely suppressed: a face it
 * extrudes or runs up to, reflects or cuts in, or a plane or axis of it a sketch is drawn on; each to be replaced by one
 * the user picks.
 */
internal fun Session.goneLinksOf(feature: Feature): List<FaceLink> {
    val snapped = document.snapLinksOf(active, HandleOwner.Feature(feature.id)).filter { it.to.part == active }.flatMap { it.to.faces }
    return (feature.faceLinks + snapped).distinct().filter { link ->
        link.faces(evaluation.bodies.laidOutView()).isEmpty() && !suppressedMaker(link.made) &&
            part.featureOrNull(link.body.creator)?.suppressed != true &&
            (link in snapped || feature.definition.relinking(link, FaceLink(link.body, link.made + MOVED)) != feature.definition)
    }
}

// Any name no face has: a definition that changes on being relinked from a link to it holds that link.
private const val MOVED = "#moved"

private fun Session.suppressedMaker(face: String) = part.featureOrNull(makerOf(FaceName(face)))?.suppressed == true

/** The fixes that point [feature] at a face the user picks, in place of each face it reads, or is linked to, that is gone. */
internal fun Session.replaceFaceFixes(feature: Feature): List<Fix> = goneFacesOf(feature).map { gone ->
    Fix(Language.spoken.pickAFaceInPlaceOf(Names.ofFace(part, gone.value, evaluation))) {
        view.pickingFace = feature.id
        view.replacingFace = gone
    }
} + goneLinksOf(feature).map { gone ->
    Fix(Language.spoken.pickAFaceInPlaceOf2(Names.ofFace(part, gone.made, evaluation))) {
        view.pickingFace = feature.id
        view.replacingLink = gone
    }
}

/** Puts [picked] in place of the gone face [feature] is waiting to have replaced, if it is; whether it was. */
internal fun Session.replacedWith(feature: FeatureId, picked: FaceKey): Boolean {
    val face = view.replacingFace
    val link = view.replacingLink
    when {
        face != null -> replaceFace(feature, face, picked)
        link != null -> relinkFace(feature, link, picked)
        else -> return false
    }
    return true
}

/** Links [feature] to [picked] wherever it was linked to [gone]; a face of a tool volume is no volume's, and is refused. */
internal fun Session.relinkFace(feature: FeatureId, gone: FaceLink, picked: FaceKey) {
    view.pickingFace = null
    if (toolOf(picked.body) != null) return
    val link = linkTo(BodyId(picked.body), picked.name)
    val held = document.snapLinksOf(active, HandleOwner.Feature(feature)).filter { it.to.part == active && gone in it.to.faces }
    val changed = document.updatingPart(active) { part ->
        part.updating(feature) { it.copy(definition = it.definition.relinking(gone, link)) }
    }
    changeDocument(
        if (held.isEmpty()) {
            changed
        } else {
            changed.copy(
                snapLinks = changed.snapLinks.map { if (it in held) it.copy(to = it.to.relinked(gone, link)) else it },
            )
        },
    )
}

/** Points [feature] at [picked] wherever it read [gone]; a face of a tool volume is no volume's to read, and is refused. */
internal fun Session.replaceFace(feature: FeatureId, gone: FaceReference, picked: FaceKey) {
    view.pickingFace = null
    if (toolOf(picked.body) != null) return
    update(feature) { it.copy(definition = it.definition.repointing(gone, FaceReference(picked.name.value))) }
}

/**
 * What the row of [feature] says where it failed only because what it acts on is gone: paused, waiting for a face to be
 * picked in place of the one gone (report 589); null where it did not fail, or failed for any other reason.
 */
internal fun Session.pausedWhy(feature: Feature): String? {
    if (evaluation.outcomes[feature.id] !is FeatureOutcome.Failed) return null
    val gone = goneFacesOf(feature).map { it.value } + goneLinksOf(feature).map { it.made }
    val first = gone.firstOrNull() ?: return null
    val more = if (gone.size > 1) " and ${gone.size - 1} more" else ""
    return Language.spoken.pausedIsGone(Names.ofFace(part, first, evaluation), more)
}

/**
 * Whether [problem] is only that its feature is paused ([pausedWhy]): a no-op waiting on a face gone, often wanted or
 * passing, so no failure. It is never marked on the model, counted as a problem or filed; its row says it is paused, it
 * waits behind the warning sign, and its inspector card is a warning (regression case 693).
 */
internal fun Session.isPaused(problem: Problem): Boolean =
    problem.parameter == null && problem.fault == null && part.featureOrNull(problem.feature)?.let { pausedWhy(it) } != null

/** The part's problems that are failures: every one but those of features only paused ([isPaused]). */
internal fun Session.failedProblems(): List<Problem> = evaluation.problems.let { all ->
    if (all.isEmpty()) all else all.filterNot(::isPaused)
}

/** The paused features of the part, each as a warning whose pick selects its row (regression case 693). */
internal fun Session.pausedWarnings(): List<Warning> = evaluation.problems.filter(::isPaused).mapNotNull { problem ->
    val feature = part.featureOrNull(problem.feature) ?: return@mapNotNull null
    val why = pausedWhy(feature) ?: return@mapNotNull null
    Warning("${feature.name} $why") { view.select(Selection.Feature(feature.id)) }
}
