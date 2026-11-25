package dittocad.model.document

/** The feature [feature] is a linked copy of, where it is one and that feature is there; null otherwise. */
fun Part.sourceOf(feature: Feature): Feature? = feature.link?.let { featureOrNull(it.source) }?.takeIf { it.link == null }

/** The features made as one with [feature]: its source, or itself, first, then every linked copy of that; itself alone where none. */
fun Part.linkedWith(feature: Feature): List<Feature> {
    val source = sourceOf(feature) ?: feature
    return listOf(source) + features.filter { it.link?.source == source.id && it.id != source.id }
}

/** The element whose place [feature] is made from: its source's, where it is a linked copy, so it stands where that does. */
fun Part.standsIn(feature: Feature): ElementId? = (sourceOf(feature) ?: feature).element

/** [definition] acting on the volumes [own] acts on: every other value [definition]'s. */
fun actingAs(definition: FeatureDefinition, own: FeatureDefinition): FeatureDefinition {
    if (definition is BlendFeature && own is BlendFeature) return definition.copy(on = own.on)
    val targets = own.operation?.targets ?: return definition
    val operation = definition.operation?.takeIf { it::class == own.operation!!::class } ?: return definition
    return definition.withOperation(operation.withTargets(targets))
}

/** The part with each linked copy made as its source is, acting on its own volumes: what is evaluated. */
fun Part.withLinksMade(): Part = if (features.none { it.link != null }) {
    this
} else {
    copy(
        features = features.map { feature ->
            sourceOf(feature)?.let { feature.copy(definition = actingAs(it.definition, feature.definition)) }
                ?: feature
        },
    )
}

/**
 * The features of the part after feature [id], [before] as it was, was edited: where it is made as one with others, the edit made on all
 * of them. An edit of a copy is made on its source, and every copy made as the source then is, each still acting on the
 * volumes it acts on.
 */
internal fun Part.keepingLinked(id: FeatureId, before: Feature?): List<Feature> {
    val edited = featureOrNull(id) ?: return features
    val group = linkedWith(edited)
    if (group.size == 1) return features
    val source = group.first()
    val changed = before != null && actingAs(edited.definition, before.definition) != before.definition
    val made = if (edited.id != source.id && changed) actingAs(edited.definition, source.definition) else source.definition
    val ids = group.map { it.id }.toSet()
    return features.map { if (it.id in ids) it.copy(definition = actingAs(made, it.definition)) else it }
}
