package dittocad.exchange.f3d

import dittocad.exchange.archive.ArchiveException
import dittocad.exchange.archive.ensure
import dittocad.exchange.archive.fail
import dittocad.kernel.math.Vec3

/** One value of a record in an ACIS binary (SAB) file, as ShapeManager writes Fusion's bodies. */
sealed interface SabValue {
    /** A reference to another record, by its index; -1 for none. */
    data class Pointer(val index: Int) : SabValue

    data class Integer(val value: Long) : SabValue

    data class Real(val value: Double) : SabValue

    data class Text(val value: String) : SabValue

    data class Logical(val value: Boolean) : SabValue

    /** A bare word, as a subtype's or a surface's kind is written. */
    data class Word(val value: String) : SabValue

    data class Position(val value: Vec3) : SabValue

    data class Vector(val value: Vec3) : SabValue

    data class Enumeration(val value: Long) : SabValue

    /** A subtype object written in full, between braces: [index] numbers it, in the order subtypes start, for [Ref]s. */
    data class Subtype(val index: Int, val values: List<SabValue>) : SabValue {
        /** Its kind: the word it starts with. */
        val kind: String get() = (values.firstOrNull() as? Word)?.value.orEmpty()
    }

    /** A subtype written once before, referred to by its index. */
    data class Ref(val index: Int) : SabValue
}

/** One record of a SAB file: its [index], its [type] (`face`, `cone-surface`, `tedge-edge`) and its [values]. */
class SabRecord(val index: Int, val type: String, val values: List<SabValue>) {
    /** Whether it is a [kind] or derived from one: `tedge-edge` is an `edge`. */
    fun isA(kind: String): Boolean = type == kind || type.endsWith("-$kind")

    /** The [n]-th pointer among its values. */
    fun pointer(n: Int): Int = values.filterIsInstance<SabValue.Pointer>().getOrNull(n)?.index ?: -1
}

/**
 * A SAB file read: its records up to the model's end, which is where ShapeManager's history starts, and its subtypes by
 * index. Fusion writes the "ASM BinaryFile4" form, with 4-byte numbers, and since 2026 "ASM BinaryFile8", with 8-byte ones.
 */
class SabFile(val records: List<SabRecord>, val subtypes: List<SabValue.Subtype>) {
    /** The subtype [value] stands for: itself, or the one a [SabValue.Ref] refers to. */
    fun resolve(value: SabValue): SabValue.Subtype? = when (value) {
        is SabValue.Subtype -> value
        is SabValue.Ref -> subtypes.getOrNull(value.index)
        else -> null
    }

    operator fun get(index: Int): SabRecord? = records.getOrNull(index)

    companion object {
        private const val MAGIC4 = "ASM BinaryFile4"
        private const val MAGIC8 = "ASM BinaryFile8"
        private const val HEADER_NUMBERS = 4

        /** The model of the SAB file [bytes]. */
        fun read(bytes: ByteArray): SabFile {
            val magic = bytes.copyOfRange(0, minOf(MAGIC4.length, bytes.size)).decodeToString()
            val wide = when (magic) {
                MAGIC4 -> false
                MAGIC8 -> true
                else -> fail("not a ShapeManager binary file")
            }
            val input = SabInput(bytes, MAGIC4.length, wide)
            repeat(HEADER_NUMBERS) { input.number() }
            return input.records()
        }
    }
}

/** The tokens of a SAB file, read in order. */
private class SabInput(private val bytes: ByteArray, private var at: Int, private val wide: Boolean) {
    private val subtypes = ArrayList<SabValue.Subtype>()

    fun number(): Long = if (wide) long(Long.SIZE_BYTES) else long(Int.SIZE_BYTES).toInt().toLong()

    private fun long(n: Int): Long {
        ensure(at + n <= bytes.size) { "a ShapeManager file that ends early" }
        var value = 0L
        for (k in 0 until n) value = value or ((bytes[at + k].toLong() and BYTE) shl (Byte.SIZE_BITS * k))
        at += n
        return value
    }

    private fun real(): Double = Double.fromBits(long(Long.SIZE_BYTES))

    private fun text(lengthBytes: Int): String {
        val n = long(lengthBytes).toInt()
        ensure(n >= 0 && at + n <= bytes.size) { "a ShapeManager file that ends early" }
        return bytes.decodeToString(at, at + n).also { at += n }
    }

    private fun vector(): Vec3 = Vec3(real(), real(), real())

    /** Every record before the model's end, numbered as pointers number them. */
    fun records(): SabFile {
        val records = ArrayList<SabRecord>()
        while (at < bytes.size) {
            val name = StringBuilder()
            val values = ArrayList<SabValue>()
            while (true) {
                when (val token = token()) {
                    End -> break
                    is Name -> name.append(token.value)
                    is Part -> name.append(token.value).append('-')
                    Open -> values += subtype()
                    Close -> fail("a subtype closed that was never opened")
                    is Value -> values += token.value
                }
                // The model's end is a name alone, without the mark that ends a record.
                if (name.toString() in MODEL_ENDS) return SabFile(records, subtypes)
            }
            records += SabRecord(records.size, name.toString(), values)
        }
        return SabFile(records, subtypes)
    }

    /** A subtype after its opening brace, to its closing one; `{ ref n }` as a [SabValue.Ref]. */
    private fun subtype(): SabValue {
        val values = ArrayList<SabValue>()
        val slot = subtypes.size
        var index = -1
        while (true) {
            when (val token = token()) {
                Close -> break
                Open -> values += subtype()
                is Name -> {
                    if (values.isEmpty() && index < 0 && token.value != REF) index = slot.also { subtypes += PLACEHOLDER }
                    values += SabValue.Word(token.value)
                }
                is Part -> values += SabValue.Word(token.value)
                is Value -> values += token.value
                End -> fail("a record ended inside a subtype")
            }
        }
        val first = (values.firstOrNull() as? SabValue.Word)?.value
        if (first == REF) return SabValue.Ref((values.getOrNull(1) as? SabValue.Integer)?.value?.toInt() ?: -1)
        return SabValue.Subtype(index, values).also { if (index >= 0) subtypes[index] = it }
    }

    private sealed interface Token

    private data object End : Token

    private data object Open : Token

    private data object Close : Token

    private data class Name(val value: String) : Token

    private data class Part(val value: String) : Token

    private data class Value(val value: SabValue) : Token

    private fun token(): Token {
        ensure(at < bytes.size) { "a ShapeManager file that ends inside a record" }
        return when (val tag = bytes[at++].toInt()) {
            TAG_INT -> Value(SabValue.Integer(number()))
            TAG_DOUBLE -> Value(SabValue.Real(real()))
            TAG_STRING -> Value(SabValue.Text(text(1)))
            TAG_STRING2 -> Value(SabValue.Text(text(2)))
            TAG_STRING4 -> Value(SabValue.Text(text(Int.SIZE_BYTES)))
            TAG_TRUE -> Value(SabValue.Logical(true))
            TAG_FALSE -> Value(SabValue.Logical(false))
            TAG_POINTER -> Value(SabValue.Pointer(number().toInt()))
            TAG_NAME -> Name(text(1))
            TAG_PART -> Part(text(1))
            TAG_OPEN -> Open
            TAG_CLOSE -> Close
            TAG_END -> End
            TAG_LITERAL -> Value(SabValue.Word(text(1)))
            TAG_POSITION -> Value(SabValue.Position(vector()))
            TAG_VECTOR -> Value(SabValue.Vector(vector()))
            TAG_ENUM -> Value(SabValue.Enumeration(number()))
            TAG_VECTOR2 -> Value(SabValue.Vector(Vec3(real(), real(), 0.0)))
            else -> throw ArchiveException("a ShapeManager value of an unknown kind ($tag) at byte ${at - 1}")
        }
    }

    private companion object {
        const val BYTE = 0xFFL
        const val TAG_INT = 0x04
        const val TAG_DOUBLE = 0x06
        const val TAG_STRING = 0x07
        const val TAG_STRING2 = 0x08
        const val TAG_STRING4 = 0x09
        const val TAG_TRUE = 0x0a
        const val TAG_FALSE = 0x0b
        const val TAG_POINTER = 0x0c
        const val TAG_NAME = 0x0d
        const val TAG_PART = 0x0e
        const val TAG_OPEN = 0x0f
        const val TAG_CLOSE = 0x10
        const val TAG_END = 0x11
        const val TAG_LITERAL = 0x12
        const val TAG_POSITION = 0x13
        const val TAG_VECTOR = 0x14
        const val TAG_ENUM = 0x15
        const val TAG_VECTOR2 = 0x16
        const val REF = "ref"
        val PLACEHOLDER = SabValue.Subtype(-1, emptyList())

        /** The records that end a body's model: what follows is history, or nothing. */
        val MODEL_ENDS = setOf("End-of-ASM-data", "End-of-ACIS-data", "Begin-of-ASM-History-Data", "Begin-of-ACIS-History-Data")
    }
}
