package dittocad.model.document

import dittocad.exchange.step.Colour
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * What a surface is made to look like, a volume's or a face's, as the user chose it: its [base] colour; how [metallic]
 * it is, from 0, a plastic or a paint, to 1, bare metal, which mirrors what is round it in its own colour; its
 * [roughness], from 0, polished, to 1, matt; the colour it glows in whatever the light ([emissive], black for none);
 * and its [opacity], from 0, unseen, to 1, hiding all that is behind it. A colour alone is the material of that base.
 */
@Serializable
data class Material(
    @Serializable(with = HexColour::class) val base: Colour,
    val metallic: Double = 0.0,
    val roughness: Double = ROUGHNESS,
    @Serializable(with = HexColour::class) val emissive: Colour = NO_GLOW,
    val opacity: Double = 1.0,
) {
    /**
     * The one colour a file that holds colours alone gets for this material, as STEP does: the base and the glow added,
     * channel by channel, no brighter than a channel goes. A surface shows at least its glow and at most white, so what
     * glows is exported as bright as it is seen, and what does not as its base.
     */
    val exported: Colour
        get() = Colour(
            (base.red + emissive.red).coerceAtMost(CHANNEL_MOST),
            (base.green + emissive.green).coerceAtMost(CHANNEL_MOST),
            (base.blue + emissive.blue).coerceAtMost(CHANNEL_MOST),
        )

    /** Whether it glows: its emissive colour is not black. */
    val glows: Boolean get() = emissive != NO_GLOW

    companion object {
        /** How rough a surface is where nothing says: between polished and matt, as the view has always lit volumes. */
        const val ROUGHNESS = 0.5

        /** The emissive colour of what does not glow. */
        val NO_GLOW = Colour(0, 0, 0)

        private const val CHANNEL_MOST = 255
    }
}

/** A colour written as `#rrggbb`, the form a document keeps it in. */
internal object HexColour : KSerializer<Colour> {
    override val descriptor = PrimitiveSerialDescriptor("dittocad.Colour", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Colour) = encoder.encodeString(value.hex)

    override fun deserialize(decoder: Decoder): Colour {
        val text = decoder.decodeString()
        return Colour.of(text) ?: throw SerializationException("'$text' is no colour: one is written #rrggbb")
    }
}
