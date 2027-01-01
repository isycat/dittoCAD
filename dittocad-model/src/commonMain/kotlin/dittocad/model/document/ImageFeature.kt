package dittocad.model.document

import dittocad.code.Frontend
import dittocad.exchange.picture.Picture
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlin.io.encoding.Base64

/**
 * A picture lying in the model to draw and measure over (docs/terminology.md: image): its file's own bytes, [picture],
 * shown [width] wide or [height] high, whichever is written, the other blank and as its pixels make it. It is flat, its
 * middle at its [origin], its right along X and its top along Y of where its element's location and rotation put it, and
 * it makes no volume.
 */
@Serializable
@SerialName("image")
data class ImageFeature(
    @Serializable(with = PictureAsText::class)
    val picture: Picture,
    val width: String = "",
    val height: String = "",
    val origin: List<String> = AT_ORIGIN,
) : FeatureDefinition {
    override val datum: Datum.Plane get() = Datum.Plane(SketchPlane.XY, origin)

    /** The one of [width] and [height] that is written. */
    val size: String get() = width.ifBlank { height }

    /** This image with [size] written in place of the one of its width and height that is written. */
    fun sized(size: String): ImageFeature = if (width.isBlank()) copy(height = size) else copy(width = size)

    override fun namesRead(scripts: Frontend?): Set<String> = (origin + size).flatMap(::namesIn).toSet()
}

/** A picture written as its file's bytes in base 64, in lines: a reader of YAML takes a long time over one long line. */
internal object PictureAsText : KSerializer<Picture> {
    override val descriptor = PrimitiveSerialDescriptor("dittocad.Picture", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Picture) =
        encoder.encodeString(Base64.encode(value.bytes).chunked(PER_LINE).joinToString("\n"))

    override fun deserialize(decoder: Decoder): Picture = Picture.of(Base64.Mime.decode(decoder.decodeString()))
        ?: throw SerializationException("an image's picture is of no kind dittoCAD reads")

    private const val PER_LINE = 120
}
