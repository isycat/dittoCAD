package dittocad.model.evaluation

import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part

/** Why mirror [mirror] cannot be unlinked into a feature of its own; null where it can. */
fun Part.whyNotUnlinkableMirror(mirror: FeatureId): String? {
    val definition = featureOrNull(mirror)?.definition as? MirrorFeature ?: return "it is not a mirror"
    val source = featureOrNull(definition.source)
    return when {
        source == null -> "the feature it reflects is not there"
        definition.operation != Operation.NewBody -> "its image is added into or cut from a volume, and only a volume of its own is placed"
        definition.body != null -> "it reflects a volume as the features before it left it, which no feature makes alone"
        featureOrNull(mirror)?.moved == true -> "it is moved already, and a copy reflected and moved is not placed yet"
        source.definition.repeated != null -> "the feature it reflects repeats another, so a copy of it would follow that"
        else -> null
    }
}

/**
 * The part with mirror [mirror] unlinked (owner, 2026-11-16: a mirror is linked, and unlinks as an instance does): it
 * becomes a copy of the feature it reflected, made as a volume of its own, reflected in its plane, so it stands as its
 * image stood and follows its own edits from then on, not the source's. It keeps its id; what named the image's faces
 * names the copy's. Null where [whyNotUnlinkableMirror] says why not.
 */
fun Part.unlinkingMirror(mirror: FeatureId): Part? {
    if (whyNotUnlinkableMirror(mirror) != null) return null
    val feature = feature(mirror)
    val definition = feature.definition as MirrorFeature
    val source = feature(definition.source)
    // The source's numbers are read where it stands; the copy's where the mirror does.
    val by = minus(originOf(source.element), originOf(feature.element))
    val made = (source.definition.operation?.let { source.definition.withOperation(Operation.NewBody) } ?: source.definition).movedBy(by)
    val prefix = "${mirror.value}.${source.id.value}"
    val rename = { text: String -> text.replace(Regex("${Regex.escape(prefix)}(?![0-9])"), mirror.value) }
    return copy(
        features = features.map {
            if (it.id == mirror) {
                it.copy(definition = made, mirroredIn = definition.plane)
            } else {
                it.copy(definition = DocumentFormat.rewritingNames(it.definition, rename))
            }
        },
    )
}
