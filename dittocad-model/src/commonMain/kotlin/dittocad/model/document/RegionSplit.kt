package dittocad.model.document

/**
 * [feature], a sweep of a sketch's regions, [order]ed as its sketch solves them, split into one sweep per group of
 * [groups] (owner report 316): a composed element named as it was, where it stood, holding a sweep per group side by
 * side, each picking its own regions of the sketch. The first keeps its id, so what links to it keeps linking. Every
 * reference elsewhere to a face it made names that face on the sweep that makes it now, and a target scope that lists
 * its volume lists every piece. Null where [feature] is not a sweep of a sketch's regions or [groups] are fewer than two.
 */
fun Part.splittingByRegions(feature: FeatureId, order: List<String>, groups: List<List<String>>): Pair<Part, ElementId>? {
    val original = features.firstOrNull { it.id == feature } ?: return null
    val profile = sketchedProfileOf(original.definition) ?: return null
    if (groups.size < 2) return null
    val (withElement, element) = addingElement(original.name, original.element)
    val (added, ids) = groups.drop(1).foldIndexed(withElement to listOf(feature)) { index, (part, ids), group ->
        val (next, id) = part.adding(
            "${original.name} ${index + 2}",
            withRegions(original.definition, profile, group),
            original.priority,
            element,
        )
        next to ids + id
    }
    val moved = added.updating(feature) {
        val first = withRegions(it.definition, profile, groups.first())
        it.copy(name = "${original.name} 1", element = element, definition = first, apart = false)
    }
    val places = order.associateWith { region ->
        groups.indexOfFirst { region in it }.let { group -> Place(ids[group], groups[group].indexOf(region), groups[group].size) }
    }
    val rename = facesRenamed(feature, order.map { places.getValue(it) })
    val pieces = ids.map { BodyId(it.value) }
    return moved.copy(
        features = moved.features.map { other ->
            if (other.id in ids || other.definition is FeatureDefinition.Code) {
                other
            } else {
                other.copy(definition = withPieces(DocumentFormat.rewritingNames(other.definition, rename), BodyId(feature.value), pieces))
            }
        },
    ) to element
}

/** Where a region of a split sweep went: to [feature], [index] among its [count] regions. */
private class Place(val feature: FeatureId, val index: Int, val count: Int)

/** Every face name of [feature]'s regions in a text, `F5.r2.top` say, named as the sweep that makes it now names it. */
private fun facesRenamed(feature: FeatureId, places: List<Place>): (String) -> String {
    val made = Regex("""(?<![A-Za-z0-9_])${Regex.escape(feature.value)}\.r(\d+)(?![0-9])""")
    return { text ->
        made.replace(text) { match ->
            places.getOrNull(match.groupValues[1].toInt())?.let { place ->
                if (place.count == 1) place.feature.value else "${place.feature.value}.r${place.index}"
            } ?: match.value
        }
    }
}

/** [definition] with every target scope that lists [whole] listing [pieces] in its place. */
private fun withPieces(definition: FeatureDefinition, whole: BodyId, pieces: List<BodyId>): FeatureDefinition {
    val scope = definition.targets ?: return definition
    fun spread(bodies: List<BodyId>) = bodies.flatMap { if (it == whole) pieces else listOf(it) }.distinct()
    return definition.withTargets(scope.copy(include = spread(scope.include), exclude = spread(scope.exclude)))
}

/** The sketch's regions [definition] sweeps, where it is an extrusion, a revolve or a sweep of them. */
private fun sketchedProfileOf(definition: FeatureDefinition): ProfileDefinition.Sketched? = when (definition) {
    is FeatureDefinition.Extrude -> definition.profile
    is FeatureDefinition.Revolve -> definition.profile
    is FeatureDefinition.Sweep -> definition.profile
    else -> null
} as? ProfileDefinition.Sketched

/** [definition] sweeping [regions] of [profile]'s sketch alone. */
private fun withRegions(definition: FeatureDefinition, profile: ProfileDefinition.Sketched, regions: List<String>): FeatureDefinition {
    val picked = profile.copy(regions = regions)
    return when (definition) {
        is FeatureDefinition.Extrude -> definition.copy(profile = picked)
        is FeatureDefinition.Revolve -> definition.copy(profile = picked)
        is FeatureDefinition.Sweep -> definition.copy(profile = picked)
        else -> definition
    }
}
