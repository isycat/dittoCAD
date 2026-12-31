package dittocad.ui

import dittocad.code.units.Quantity
import dittocad.model.document.FeatureId
import dittocad.model.document.ImageFeature
import dittocad.model.evaluation.lengthWritten

/** The axes an image linked to a plane slides along, and the one it turns about. */
internal val SLIDES_ALONG = listOf(0, 1)
internal const val TURNED_ABOUT = 2

/** The image [feature] is, where it is one. */
internal fun Session.imageOf(feature: FeatureId): ImageFeature? = part.featureOrNull(feature)?.definition as? ImageFeature

/** The image picked alone, where one is. */
internal fun Session.imagePicked(): FeatureId? = (view.selection as? Selection.Feature)?.id?.takeIf { imageOf(it) != null }

/** Whether [movers] is one image linked to the plane it lies in: it slides along that plane and turns in it, no other way. */
internal fun Session.slides(movers: List<Mover>): Boolean =
    (movers.singleOrNull() as? Mover.Volume)?.feature?.let { imageOf(it) != null && constructionLinked(it) } == true

/** This image with its width or its height, whichever [field] is, written [expression]: its pixels give the other. */
internal fun ImageFeature.withSize(field: SizeField, expression: String): ImageFeature = when (field) {
    SizeField.WIDTH -> copy(width = expression, height = "")
    SizeField.HEIGHT -> copy(width = "", height = expression)
    else -> this
}

/** This image's width and height as the inspector sets them: the one written as it is, the other as its pixels give it. */
internal fun ImageFeature.imageValues(session: Session?): List<ToolInput> {
    val (wide, high) = sizesWith(session?.evaluation?.parameters?.inScope.orEmpty())
    return listOf(ToolInput.Size(SizeField.WIDTH, wide), ToolInput.Size(SizeField.HEIGHT, high))
}

/** How wide and how high this image is with [parameters]; null where what is written of it is no size. */
internal fun ImageFeature.across(parameters: Map<String, Quantity>): Pair<Double, Double>? {
    val written = lengthOf(size, parameters)?.takeIf { it > 0.0 } ?: return null
    val pixel = written / if (width.isBlank()) picture.high else picture.wide
    return picture.wide * pixel to picture.high * pixel
}

/** The width and the height of this image as expressions: the written one as written, the other the length it comes to. */
private fun ImageFeature.sizesWith(parameters: Map<String, Quantity>): Pair<String, String> {
    val (wide, high) = across(parameters) ?: return width to height
    return width.ifBlank { lengthWritten(wide) } to height.ifBlank { lengthWritten(high) }
}
