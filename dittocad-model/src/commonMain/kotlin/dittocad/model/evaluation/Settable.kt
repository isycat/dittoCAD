package dittocad.model.evaluation

import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.lockedIn
import dittocad.model.document.parametersAbove
import dittocad.numbers.Notation

/*
 * A number a link holds written as the name of a parameter (Model: links): solved as the window's drag of the handle
 * sets it. A locked parameter changes only where it is edited itself, so the link waits. A drivable one the feature owns,
 * a parameter of the part that feature alone reads and no other parameter reads, is set, and the number stays written
 * as its name: setting it changes what reads it, so the run is made again with it set ([PlacedAnew]). A drivable one
 * shared with anything else stays as it is, and the feature's own number is written in its place.
 */

/**
 * The parameters links may set: the [drivable] ones in a part's scope, the [owners] of those a feature owns, and those
 * [set] in an earlier run, by the feature whose links set them.
 */
class Settable(
    private val drivable: Set<String>,
    private val owners: Map<String, FeatureId> = emptyMap(),
    private val set: Map<FeatureId, Map<String, String>> = emptyMap(),
) {
    /** Whether a number written as [name] may be read as a number to set. */
    operator fun contains(name: String): Boolean = name in drivable

    /** Whether [feature] owns parameter [name], which a link of it then sets. */
    fun owns(feature: FeatureId, name: String): Boolean = owners[name] == feature

    /** Every parameter set in an earlier run, with the number it was set to. */
    val parameters: Map<String, String> get() = setBy(set.keys)

    /** The parameters [features]' links set in an earlier run. */
    fun setBy(features: Set<FeatureId>): Map<String, String> =
        set.filterKeys { it in features }.values.fold(emptyMap()) { all, values -> all + values }

    fun without(features: Set<FeatureId>): Settable = Settable(drivable, owners, set - features)

    fun setting(by: FeatureId, values: Map<String, String>): Settable = Settable(drivable, owners, set + (by to set[by].orEmpty() + values))

    /** These, each drivable parameter of [part] owned by the one feature reading it where [namesOf] gives what each reads. */
    fun readBy(part: Part, namesOf: (Feature) -> Set<String>): Settable {
        val own = part.parameters.filter { it.name in drivable }.map { it.name }
        if (own.isEmpty()) return this
        val reads = part.features.map { it.id to namesOf(it) }
        val owned = own.mapNotNull { name ->
            reads.filter { (_, names) -> name in names }.singleOrNull()?.first?.takeIf {
                part.parameters.none { other -> other.name != name && other.reads(name) }
            }?.let { name to it }
        }
        return Settable(drivable, owned.toMap(), set)
    }

    override fun equals(other: Any?): Boolean =
        other is Settable && drivable == other.drivable && owners == other.owners && set == other.set

    override fun hashCode(): Int = listOf(drivable, owners, set).hashCode()

    /** [part] with the parameters set in an earlier run set so. */
    fun setIn(part: Part): Part = parameters.entries.fold(part) { all, (name, value) -> all.withParameter(name, value) }

    companion object {
        val NONE = Settable(emptySet())

        /** The parameters in [part]'s scope in [document] that are drivable: its own, and those above it it does not hide. */
        fun of(document: Document, part: Part): Settable {
            val own = part.parameters.mapTo(LinkedHashSet()) { it.name }
            val names = own + document.parametersAbove(part.id).map { it.name }
            return Settable(names - document.lockedIn(part))
        }
    }
}

/**
 * What [written] comes to as a length where a link may set it: a number alone, or the name of a drivable parameter, by
 * its value; null for a formula and for a locked parameter, which a drag sets otherwise, or not at all.
 */
internal fun RunSoFar.heldValue(written: String): Double? =
    numberOf(written) ?: written.trim().takeIf { it in settable }?.let { lengthOf(it) }

/**
 * [met], solved from [was], with each number of it [was] writes as the name of a parameter [was] owns written as that
 * name again, and the number the solving wrote there set to the parameter instead where that changes its value; a number
 * written as a shared parameter's name keeps the number written in its place. Nothing met where it would set one
 * parameter to two values.
 */
internal fun parametersSetBy(was: Feature, met: Met, reached: RunSoFar, writes: Notation): Met {
    if (met.links.isEmpty()) return met
    val before = settableNumbersOf(was)
    val after = settableNumbersOf(met.feature)
    val named = before.map { written -> written.trim().takeIf { reached.settable.owns(was.id, it) } }
    val set = named.zip(after).mapNotNull { (name, now) -> name?.let { it to now } }.filter { (name, now) -> now.trim() != name }
    if (set.isEmpty()) return met
    if (set.groupBy({ it.first }, { it.second }).values.any { it.distinct().size > 1 }) return Met(was, emptyList())
    val back = withSettableNumbers(met.feature, named.zip(after).map { (name, now) -> name ?: now })
    val changed = set.toMap().filter { (name, now) -> reached.parameters[name]?.let { now != writes.length(it.value) } ?: true }
    return Met(back, met.links, changed)
}

/**
 * The sizes of [feature] a link may set as a parameter: an extrusion's and a face move's, and an extrusion's origin, in
 * one order. A location is carried by the move handle, which writes it as numbers.
 */
private fun settableNumbersOf(feature: Feature): List<String> = when (val made = feature.definition) {
    is ExtrudeFeature -> listOf(made.distance) + made.origin + when (val profile = made.profile) {
        is ProfileDefinition.Rectangle -> listOf(profile.width, profile.height)
        is ProfileDefinition.Circle -> listOf(profile.radius)
        is ProfileDefinition.Polygon -> listOf(profile.radius, profile.sides, profile.angle) + profile.walls
        else -> emptyList()
    }
    is FaceMoveFeature -> listOf(made.distance)
    else -> emptyList()
}

/** [feature] with [rest], the numbers in the order [settableNumbersOf] gives them, written in their places. */
private fun withSettableNumbers(feature: Feature, rest: List<String>): Feature {
    val definition = when (val made = feature.definition) {
        is ExtrudeFeature -> {
            val sizes = rest.drop(1 + made.origin.size)
            val profile = when (val drawn = made.profile) {
                is ProfileDefinition.Rectangle -> drawn.copy(width = sizes[0], height = sizes[1])
                is ProfileDefinition.Circle -> drawn.copy(radius = sizes[0])
                is ProfileDefinition.Polygon -> drawn.copy(radius = sizes[0], sides = sizes[1], angle = sizes[2], walls = sizes.drop(3))
                else -> drawn
            }
            made.copy(distance = rest[0], origin = rest.subList(1, 1 + made.origin.size), profile = profile)
        }
        is FaceMoveFeature -> made.copy(distance = rest[0])
        else -> made
    }
    return feature.copy(definition = definition)
}
