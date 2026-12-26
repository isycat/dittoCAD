package dittocad.ui

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.LoftFeature
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.inOnePlane
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.lifted
import dittocad.model.evaluation.loopPoints
import dittocad.model.evaluation.planeAmong

/**
 * [profiles] in the order a loft runs through them: where all lie parallel, each in a plane of its own, by where they
 * lie, from the end nearer the one picked first; else as they were picked, no two of one plane next to each other where
 * another can go between them.
 */
internal fun Session.inTurn(profiles: List<ProfileDefinition>): List<ProfileDefinition> {
    val frames = profiles.map { frameOf(it) ?: return profiles }
    val first = frames.firstOrNull() ?: return profiles
    if (frames.indices.any { at -> frames.take(at).any { inOnePlane(it, frames[at]) } }) {
        return profiles.fold(emptyList()) { placed, next -> placedAmong(placed, next) }
    }
    if (frames.any { (it.z cross first.z).length > Tolerance.DEFAULT.angular }) return profiles
    val order = profiles.indices.sortedBy { (frames[it].origin - first.origin) dot first.z }
    val before = order.indexOf(0)
    return (if (before > order.lastIndex - before) order.reversed() else order).map(profiles::get)
}

/**
 * [profile] put among [others], which keep their order: between two next to each other that lie in one plane, else last,
 * else first, else where it can be, never beside one of its own plane while there is another place.
 */
internal fun Session.placedAmong(others: List<ProfileDefinition>, profile: ProfileDefinition): List<ProfileDefinition> {
    fun flat(a: ProfileDefinition?, b: ProfileDefinition?): Boolean {
        val one = a?.let(::frameOf) ?: return false
        return inOnePlane(one, b?.let(::frameOf) ?: return false)
    }
    val inside = 1 until others.size
    val places = inside.filter { flat(others[it - 1], others[it]) } + others.size + 0 + inside
    val at = places.firstOrNull { !flat(others.getOrNull(it - 1), profile) && !flat(profile, others.getOrNull(it)) } ?: others.size
    return others.take(at) + profile + others.drop(at)
}

/** The plane [profile] lies in now; null where it is not there. */
private fun Session.frameOf(profile: ProfileDefinition): Frame? = when (profile) {
    is ProfileDefinition.Sketched -> evaluation.sketches[profile.sketch]?.frame
    is ProfileDefinition.Face -> profile.link.let { link ->
        planeAmong(FaceReference(link.made), evaluation.bodies.filterKeys { it == link.body }.laidOutView())
    }
    else -> null
}

/**
 * The outline of each profile loft [feature] runs through, in its order, as points in the model's space: none for one
 * that is not there; nothing at all where [feature] is no loft.
 */
internal fun loftOrder(session: Session, feature: FeatureId): List<List<Vec3>> {
    val loft = session.definitionOf(feature) as? LoftFeature ?: return emptyList()
    val faces = session.contextFaces()
    return loft.profiles.map { profile ->
        when (profile) {
            is ProfileDefinition.Sketched -> session.evaluation.sketches[profile.sketch]?.let { solved ->
                val run = session.regionsIn(profile)
                regionsOf(solved).filter { it.name in run }.flatMap { loopPoints(it.profile.outer) }.map { lifted(solved.frame, it) }
            }.orEmpty()
            is ProfileDefinition.Face -> profile.link.let { link ->
                faces.firstOrNull { it.body == link.body.value && FaceName(link.made) in it.origins }
            }?.let { session.view.shown.meshOf(it)?.positions }.orEmpty()
            else -> emptyList()
        }
    }
}
