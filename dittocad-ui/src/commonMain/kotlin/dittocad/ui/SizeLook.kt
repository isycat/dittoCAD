package dittocad.ui

import androidx.compose.ui.graphics.Color
import com.isycat.compose.ditto.DittoColors

/** How a size on the model looks, by what can be done with it. */
enum class SizeLook {
    /** Typed into or dragged where it is drawn, or being set now by a drag or a tool: in the sizes' own colour. */
    INTERACTIVE,

    /** Only says what is there: grey, the colour of what cannot be acted on. */
    INFORMATION,
    ;

    companion object {
        /** The looks of [shown] sizes that only say what is there, then [live] ones being set now, then [driven] ones to edit. */
        fun of(shown: Int, live: Int, driven: Int): List<SizeLook> = List(shown) { INFORMATION } + List(live + driven) { INTERACTIVE }
    }
}

/** The colour of the lines and arrows of a size that looks as [look] says, in [colors]. */
internal fun lineColour(look: SizeLook, colors: DittoColors): Color = when (look) {
    SizeLook.INTERACTIVE -> colors.primary
    SizeLook.INFORMATION -> colors.outline
}

/** The colour of the text of a size that looks as [look] says, in [colors]: grey that still reads, for one only shown. */
internal fun textColour(look: SizeLook, colors: DittoColors): Color = when (look) {
    SizeLook.INTERACTIVE -> colors.primary
    SizeLook.INFORMATION -> colors.onSurfaceVariant
}
