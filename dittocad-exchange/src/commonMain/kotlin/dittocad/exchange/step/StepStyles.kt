package dittocad.exchange.step

import dittocad.exchange.step.StepWriter.Companion.list
import dittocad.exchange.step.StepWriter.Companion.real
import kotlin.math.roundToInt

/**
 * A colour as a STEP file gives a solid or a face, and as dittoCAD keeps it: 8-bit red, green and blue, the precision
 * every CAD system writes colours to, so a colour read and written back is the colour the file had.
 */
data class Colour(val red: Int, val green: Int, val blue: Int) {
    init {
        require(red in CHANNEL && green in CHANNEL && blue in CHANNEL) { "a colour's channels run from 0 to 255" }
    }

    /** As `#rrggbb`, the form a document keeps it in. */
    val hex: String get() = "#" + listOf(red, green, blue).joinToString("") { it.toString(HEX).padStart(2, '0') }

    companion object {
        private val CHANNEL = 0..255
        private const val HEX = 16
        private const val MAX = 255.0

        /** The colour `#rrggbb` writes, or null where [hex] is no colour. */
        fun of(hex: String): Colour? {
            val digits = hex.removePrefix("#").takeIf { it.length == HEX_DIGITS } ?: return null
            val channels = digits.chunked(2).map { it.toIntOrNull(HEX) ?: return null }
            return Colour(channels[0], channels[1], channels[2])
        }

        /** The colour of STEP's channels, each from 0 to 1. */
        fun ofFractions(red: Double, green: Double, blue: Double): Colour = Colour(channel(red), channel(green), channel(blue))

        private fun channel(fraction: Double) = (fraction.coerceIn(0.0, 1.0) * MAX).roundToInt()

        internal fun fraction(channel: Int): Double = channel / MAX

        private const val HEX_DIGITS = 6
    }
}

/**
 * The colours a STEP file styles its items with, by the item's id: a solid, a shell or a face. A styled item says how
 * an item is presented; the colour is the one its surface styles fill with. An over-riding styled item, as an assembly
 * recolouring one use, is read after the plain ones, so it wins.
 */
internal object StepStyles {
    /** The entities that style an item: the plain one, and those that override another style. */
    val STYLING = listOf("STYLED_ITEM", "OVER_RIDING_STYLED_ITEM", "CONTEXT_DEPENDENT_OVER_RIDING_STYLED_ITEM")

    /** Every styling instance of [file], plain ones first. */
    fun stylings(file: StepFile): List<StepEntity> = file.ofTypes(STYLING)
        .sortedWith(compareBy({ !it.types.single().startsWith("STYLED") }, { it.id }))

    /** A styling's attributes, whichever of [STYLING] it is: its name, its styles and its item come first in each. */
    fun attributesOf(styling: StepEntity): List<StepValue> = styling.attributes(STYLING.last(styling::has))

    fun of(file: StepFile): Map<Int, Colour> {
        val colours = LinkedHashMap<Int, Colour>()
        val resolved = LinkedHashMap<Int, Colour?>()
        stylings(file).forEach { styling ->
            val (_, styles, item) = attributesOf(styling)
            val colour = styles.items().firstNotNullOfOrNull { style ->
                if (style is StepValue.Reference) {
                    resolved.getOrPut(style.id) {
                        StepWork.styleResolutions++
                        colourIn(file, style, LinkedHashSet())
                    }
                } else {
                    colourIn(file, style, LinkedHashSet())
                }
            } ?: return@forEach
            (item as? StepValue.Reference)?.let { colours[it.id] = colour }
        }
        return colours
    }

    /**
     * The fill colour [value] leads to through surface styles: the first colour found under any of them. Curve and
     * text styles colour edges and words, not faces, and are not followed.
     */
    private fun colourIn(file: StepFile, value: StepValue, seen: MutableSet<Int>): Colour? = when (value) {
        is StepValue.Reference -> file.entities[value.id]?.takeIf { seen.add(it.id) }?.let { colourOf(file, it, seen) }
        is StepValue.Items -> value.values.firstNotNullOfOrNull { colourIn(file, it, seen) }
        is StepValue.Typed -> colourIn(file, value.value, seen)
        else -> null
    }

    /** The colour [entity] is, or the first one it leads to. */
    private fun colourOf(file: StepFile, entity: StepEntity, seen: MutableSet<Int>): Colour? = when {
        entity.has("COLOUR_RGB") -> entity.attributes("COLOUR_RGB").let { (_, r, g, b) ->
            Colour.ofFractions(r.number(), g.number(), b.number())
        }
        entity.has("DRAUGHTING_PRE_DEFINED_COLOUR") -> PREDEFINED[entity.attributes()[0].text().lowercase()]
        entity.types.any { it in UNFOLLOWED } -> null
        else -> entity.records.values.flatten().firstNotNullOfOrNull { colourIn(file, it, seen) }
    }

    private val UNFOLLOWED = setOf("CURVE_STYLE", "POINT_STYLE", "TEXT_STYLE", "INVISIBILITY", "PRESENTATION_LAYER_ASSIGNMENT")

    /** The colours AP214 and AP242 name. */
    private val PREDEFINED = mapOf(
        "red" to Colour(255, 0, 0),
        "green" to Colour(0, 255, 0),
        "blue" to Colour(0, 0, 255),
        "yellow" to Colour(255, 255, 0),
        "magenta" to Colour(255, 0, 255),
        "cyan" to Colour(0, 255, 255),
        "black" to Colour(0, 0, 0),
        "white" to Colour(255, 255, 255),
    )

    /**
     * Writes [styled], each item reference with its colour, into [writer] as styled items of a presentation in
     * [context], one style per colour.
     */
    fun write(writer: StepWriter, styled: List<Pair<String, Colour>>, context: String) {
        if (styled.isEmpty()) return
        val styles = LinkedHashMap<Colour, String>()
        val items = styled.map { (item, colour) ->
            val style = styles.getOrPut(colour) {
                val rgb = writer.add(
                    "COLOUR_RGB",
                    "''",
                    real(Colour.fraction(colour.red)),
                    real(Colour.fraction(colour.green)),
                    real(Colour.fraction(colour.blue)),
                )
                val fill = writer.add("FILL_AREA_STYLE", "''", list(listOf(writer.add("FILL_AREA_STYLE_COLOUR", "''", rgb))))
                val side = writer.add("SURFACE_SIDE_STYLE", "''", list(listOf(writer.add("SURFACE_STYLE_FILL_AREA", fill))))
                writer.add("PRESENTATION_STYLE_ASSIGNMENT", list(listOf(writer.add("SURFACE_STYLE_USAGE", ".BOTH.", side))))
            }
            writer.add("STYLED_ITEM", "'color'", list(listOf(style)), item)
        }
        writer.add("MECHANICAL_DESIGN_GEOMETRIC_PRESENTATION_REPRESENTATION", "''", list(items), context)
    }
}
