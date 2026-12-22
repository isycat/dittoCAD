package dittocad.numbers

/**
 * What a message says, its sizes kept as sizes: written in a reader's [Notation] only when it is shown, so a failure the
 * kernel finds reads in the units the user has chosen. The message runs [texts] and [sizes] in turn, the first text, the
 * first size, the second text and so on: one text more than sizes.
 */
data class Message(val texts: List<String>, val sizes: List<Size>) {
    init {
        require(texts.size == sizes.size + 1) { "a message runs text, size, text: ${texts.size} texts for ${sizes.size} sizes" }
    }

    /** A size in a message, in the model's units, millimetres and radians, written with its unit. */
    sealed interface Size {
        /** The size as [notation] writes it. */
        fun written(notation: Notation): String

        data class Length(val millimetres: Double) : Size {
            override fun written(notation: Notation) = notation.length(millimetres)
        }

        /** A number with no unit, as a share or a count that is not whole. */
        data class Number(val value: Double) : Size {
            override fun written(notation: Notation) = notation.number(value)
        }

        /** A length known exactly, as a size typed back is. */
        data class ExactLength(val millimetres: Real) : Size {
            override fun written(notation: Notation) = notation.length(millimetres)
        }

        data class Area(val squareMillimetres: Double) : Size {
            override fun written(notation: Notation) = notation.area(squareMillimetres)
        }

        data class Volume(val cubicMillimetres: Double) : Size {
            override fun written(notation: Notation) = notation.volume(cubicMillimetres)
        }

        data class Angle(val radians: Double) : Size {
            override fun written(notation: Notation) = notation.angle(radians)
        }

        /** A point in model space, its coordinates lengths: `(1 mm, 2 mm, 0 mm)`. */
        data class Point(val x: Double, val y: Double, val z: Double) : Size {
            override fun written(notation: Notation) = "(${notation.coordinates(x, y, z)})"
        }
    }

    /** The message with its sizes as [notation] writes them. */
    fun written(notation: Notation): String = buildString {
        texts.forEachIndexed { index, text ->
            append(text)
            sizes.getOrNull(index)?.let { append(it.written(notation)) }
        }
    }

    /** This message, then [other]. */
    operator fun plus(other: Message): Message =
        Message(texts.dropLast(1) + (texts.last() + other.texts.first()) + other.texts.drop(1), sizes + other.sizes)

    /** This message, then [text]. */
    operator fun plus(text: String): Message = this + of(text)

    /** The message as the default notation writes it, in millimetres and degrees, where no reader's units are known. */
    override fun toString(): String = written(Notation.DEFAULT)

    companion object {
        /** What `say` puts each size in place of. */
        const val HOLE = "{}"

        /** A message with no sizes in it. */
        fun of(text: String): Message = Message(listOf(text), emptyList())

        /**
         * The message [template] says, each `{}` in it standing for the next of [sizes]: `say("an extrusion of {} has no
         * thickness", Size.Length(distance))`.
         */
        fun say(template: String, vararg sizes: Size): Message = Message(template.split(HOLE), sizes.toList())

        /** [messages] one after another, with [separator] between each two. */
        fun joined(messages: List<Message>, separator: String): Message =
            messages.reduceOrNull { joined, next -> joined + separator + next } ?: of("")
    }
}
