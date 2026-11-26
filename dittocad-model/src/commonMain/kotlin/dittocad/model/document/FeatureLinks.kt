package dittocad.model.document

/** The feature [feature] is a linked copy of, where it is one and that feature is there; null otherwise. */
fun Part.sourceOf(feature: Feature): Feature? = feature.link?.let { featureOrNull(it.source) }?.takeIf { it.link == null }

/** The features made as one with [feature]: its source, or itself, first, then every linked copy of that; itself alone where none. */
fun Part.linkedWith(feature: Feature): List<Feature> {
    val source = sourceOf(feature) ?: feature
    return listOf(source) + linkedCopies[source.id].orEmpty().map(::feature)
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
 * The part after feature [id], [before] as it was, was edited: where it is made as one with others, the edit made on all
 * of them. An edit of a copy is made on its source, and every copy made as the source then is, each still acting on the
 * volumes it acts on. Each is set by [changing], which changes that feature alone.
 */
internal fun Part.keepingLinked(id: FeatureId, before: Feature?, changing: (Part, FeatureId, (Feature) -> Feature) -> Part): Part {
    val edited = featureOrNull(id) ?: return this
    val group = linkedWith(edited)
    if (group.size == 1) return this
    val source = group.first()
    val changed = before != null && actingAs(edited.definition, before.definition) != before.definition
    val made = if (edited.id != source.id && changed) actingAs(edited.definition, source.definition) else source.definition
    return group.fold(this) { part, feature ->
        changing(part, feature.id) { it.copy(definition = actingAs(made, it.definition)) }
    }
}
