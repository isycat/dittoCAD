package dittocad.model.document

/** What this construction measures from the places its links name, as typed. */
val Datum.measures: List<String> get() = when (this) {
    is Datum.Plane -> listOf(angle, distance)
    is Datum.Line -> listOf(angle)
    is Datum.Point -> listOf(share)
}

/** What [datum] measures from the place this link names, blank where nothing; null where the link measures nothing of it. */
fun SnapLink.measureOf(datum: Datum): String? = when {
    turns -> (datum as? Datum.Plane)?.angle ?: (datum as? Datum.Line)?.angle
    handle.names == OUT_ALONG_Z -> (datum as? Datum.Plane)?.distance
    along -> (datum as? Datum.Point)?.share
    else -> null
}

/** [datum] measuring [value] from the place this link names. */
fun SnapLink.measuring(datum: Datum, value: String): Datum = when (datum) {
    is Datum.Plane -> when {
        turns -> datum.copy(angle = value)
        handle.names == OUT_ALONG_Z -> datum.copy(distance = value)
        else -> datum
    }
    is Datum.Line -> if (turns) datum.copy(angle = value) else datum
    is Datum.Point -> if (along) datum.copy(share = value) else datum
}

/** [link] standing off its place by what the construction it holds measures from there; as it is where that is nothing. */
fun Document.measured(link: SnapLink): SnapLink {
    if (link.offset.isNotBlank()) return link
    val measure = constructionHeldBy(link)?.let(link::measureOf)
    return if (measure.isNullOrBlank()) link else link.copy(offset = measure)
}

/** The document with the construction [link] holds measuring [value] from the link's place, where it measures from it. */
internal fun Document.measuring(link: SnapLink, value: String): Document {
    val now = constructionHeldBy(link)?.let(link::measureOf) ?: return this
    val feature = (link.handle.of as HandleOwner.Feature).feature
    return if (now == value) {
        this
    } else {
        updatingPart(link.handle.part) { part ->
            part.updating(feature) { held ->
                val construction = held.definition as ConstructionFeature
                held.copy(definition = construction.copy(datum = link.measuring(construction.datum, value)))
            }
        }
    }
}

internal fun Document.constructionHeldBy(link: SnapLink): Datum? = (link.handle.of as? HandleOwner.Feature)
    ?.let { partFound(link.handle.part)?.featureOrNull(it.feature)?.definition as? ConstructionFeature }?.datum

private val SnapLink.turns: Boolean get() = to is Anchor.Turned && handle.names == listOf(HandleNames.FACING)

private val OUT_ALONG_Z = listOf(HandleNames.LOCATION[2])
