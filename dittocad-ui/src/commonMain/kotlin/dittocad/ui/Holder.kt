package dittocad.ui

import dittocad.model.document.AssemblyId
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId

/**
 * What holds settings among what is picked: a part, an assembly, or a feature of the part open; an instance's are its
 * source's, so it stands for its source (regression case 623).
 */
internal sealed interface Holder {
    data class OfPart(val id: PartId) : Holder

    data class OfAssembly(val id: AssemblyId) : Holder

    data class OfFeature(val id: FeatureId) : Holder
}

/** What [rows] pick that holds settings, each instance as its source, each once. */
internal fun Session.holdersOf(rows: List<Selection>): List<Holder> = rows.mapNotNull { row ->
    when (row) {
        is Selection.Part -> Holder.OfPart(materialOwner(row.id))
        is Selection.Assembly -> Holder.OfAssembly(document.assembliesById[row.id]?.link?.source ?: row.id)
        is Selection.Feature -> row.id.takeIf { part.featureOrNull(it) != null }?.let(Holder::OfFeature)
        else -> null
    }
}.distinct()
