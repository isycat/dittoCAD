package dittocad.exchange.step

import dittocad.numbers.Message
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * A value in a STEP exchange file (ISO 10303-21): a string, a number, an enumeration, a reference to another entity
 * instance, a list, a typed value such as `LENGTH_MEASURE(1.E-07)`, or unset (`$`) or derived (`*`).
 */
sealed interface StepValue {
    data class Text(val value: String) : StepValue

    data class Number(val value: Double) : StepValue

    data class Integer(val value: Long) : StepValue

    data class Enumeration(val value: String) : StepValue

    data class Reference(val id: Int) : StepValue

    data class Items(val values: List<StepValue>) : StepValue

    data class Typed(val type: String, val value: StepValue) : StepValue

    data object Unset : StepValue

    data object Derived : StepValue
}

/**
 * An entity instance: one record, as `#12 = PLANE('', #13);`, or a complex instance of several partial records, as the
 * units are, `#20 = (LENGTH_UNIT() NAMED_UNIT(*) SI_UNIT(.MILLI., .METRE.));`, each by its type name. Where it was read
 * from a file, [source] is where its text lies in it, from its `#` to its `;`.
 */
class StepEntity(val id: Int, val records: Map<String, List<StepValue>>, val source: IntRange = IntRange.EMPTY) {
    /** The type of a simple instance; of a complex one, its partial types joined. */
    val type: String get() = records.keys.singleOrNull() ?: records.keys.joinToString(" ")

    /** The attributes of the record of [type], or of the only one. */
    fun attributes(type: String = this.type): List<StepValue> = records[type] ?: throw StepException("#$id is ${this.type}, not $type")

    fun has(type: String): Boolean = type in records
}

/** A failure to read or write a file: what in it could not be read or written, and where, its sizes kept as sizes. */
class StepException(val said: Message) : Exception(said.toString()) {
    constructor(text: String) : this(Message.of(text))
}

/** The data section of a STEP file, by instance id, and the header's schema names; [text] is the file it was read from. */
class StepFile(val schemas: List<String>, val entities: Map<Int, StepEntity>, val text: String = "") {
    /** [entity]'s instance as the file writes it, byte for byte. */
    fun source(entity: StepEntity): String = text.substring(entity.source.first, entity.source.last + 1)

    operator fun get(reference: StepValue): StepEntity {
        val id = (reference as? StepValue.Reference)?.id ?: throw StepException("expected a reference, found $reference")
        return entities[id] ?: throw StepException("#$id is referred to but not in the file")
    }

    /** The instances with a record of each type, in the order of their ids, and the highest id. */
    private class Index(val byType: Map<String, List<StepEntity>>, val lastId: Int)

    /**
     * The file's index, made in one pass over it the first time it is asked for, so no reader scans every instance
     * again for each type it wants.
     */
    private val index: Index by lazy {
        scans++
        val byType = HashMap<String, MutableList<StepEntity>>()
        var last = 0
        entities.values.forEach { entity ->
            entity.records.keys.forEach { byType.getOrPut(it) { ArrayList() } += entity }
            last = maxOf(last, entity.id)
        }
        Index(byType.mapValues { (_, found) -> found.sortedBy { it.id } }, last)
    }

    /** How many times every instance of the file was visited: once, by the index of types, however many readers ask. */
    internal var scans = 0
        private set

    /** Every instance with a record of [type]. */
    fun ofType(type: String): List<StepEntity> = index.byType[type].orEmpty()

    /** Every instance with a record of any of [types], each once, in the order of their ids. */
    fun ofTypes(types: Collection<String>): List<StepEntity> = types.flatMap(::ofType).distinctBy { it.id }.sortedBy { it.id }

    /** The types of the file's records. */
    val types: Set<String> get() = index.byType.keys

    /** The highest id of the file's instances: an id after it is free for an instance added. */
    val lastId: Int get() = index.lastId

    @OptIn(ExperimentalAtomicApi::class)
    companion object {
        /** Reads the text of a STEP file. */
        fun parse(text: String): StepFile = Parser(text).file().also { parsed.fetchAndAdd(1) }

        /** How many files have been parsed: what a test of work not done again counts. */
        internal val parsed = AtomicInt(0)
    }
}

/** A reader of the exchange structure's text: comments skipped, instances parsed into their records. */
private class Parser(private val text: String) {
    private var at = 0

    fun file(): StepFile {
        expectWord("ISO-10303-21")
        expect(';')
        val schemas = header()
        expectWord("DATA")
        expect(';')
        val entities = LinkedHashMap<Int, StepEntity>()
        while (true) {
            skipSpace()
            if (peekWord("ENDSEC")) break
            val entity = instance()
            entities[entity.id] = entity
        }
        return StepFile(schemas, entities, text)
    }

    /** The header section; only FILE_SCHEMA's names are kept. */
    private fun header(): List<String> {
        expectWord("HEADER")
        expect(';')
        var schemas = emptyList<String>()
        while (true) {
            skipSpace()
            if (peekWord("ENDSEC")) {
                expectWord("ENDSEC")
                expect(';')
                return schemas
            }
            val name = keyword()
            val attributes = parameters()
            expect(';')
            if (name == "FILE_SCHEMA") {
                schemas =
                    (attributes.firstOrNull() as? StepValue.Items)?.values.orEmpty().filterIsInstance<StepValue.Text>().map { it.value }
            }
        }
    }

    private fun instance(): StepEntity {
        val start = at
        expect('#')
        val id = digits().toInt()
        expect('=')
        skipSpace()
        val records = LinkedHashMap<String, List<StepValue>>()
        if (peek() == '(') {
            at++
            while (true) {
                skipSpace()
                if (peek() == ')') {
                    at++
                    break
                }
                records[keyword()] = parameters()
            }
        } else {
            records[keyword()] = parameters()
        }
        expect(';')
        return StepEntity(id, records, start until at)
    }

    private fun parameters(): List<StepValue> {
        expect('(')
        val values = ArrayList<StepValue>()
        skipSpace()
        if (peek() == ')') {
            at++
            return values
        }
        while (true) {
            values += value()
            skipSpace()
            when (val next = text.getOrNull(at++)) {
                ',' -> continue
                ')' -> return values
                else -> fail("expected , or ) but found ${next ?: "the end"}")
            }
        }
    }

    private fun value(): StepValue {
        skipSpace()
        val c = peek() ?: fail("the file ends inside an entity")
        return when {
            c == '\'' -> StepValue.Text(string())
            c == '#' -> {
                at++
                StepValue.Reference(digits().toInt())
            }
            c == '.' -> {
                at++
                val name = keyword()
                expect('.')
                StepValue.Enumeration(name)
            }
            c == '$' -> StepValue.Unset.also { at++ }
            c == '*' -> StepValue.Derived.also { at++ }
            c == '(' -> StepValue.Items(parameters())
            c == '-' || c == '+' || c.isDigit() -> number()
            c.isLetter() || c == '_' -> {
                val type = keyword()
                val inner = parameters()
                StepValue.Typed(type, inner.singleOrNull() ?: StepValue.Items(inner))
            }
            c == '"' -> StepValue.Text(binary())
            else -> fail("unexpected '$c'")
        }
    }

    private fun number(): StepValue {
        val start = at
        at++ // a sign or the first digit
        while (peek()?.let(::continuesNumber) == true) at++
        val written = text.substring(start, at)
        return if (written.any { it == '.' || it.uppercaseChar() == 'E' }) {
            // STEP lets a point end the digits, as 1. or 1.E-07; a zero after it reads the same everywhere.
            val digits = written.uppercase().replace(".E", ".0E").let { if (it.endsWith('.')) "${it}0" else it }
            StepValue.Number(digits.toDoubleOrNull() ?: fail("'$written' is not a number"))
        } else {
            StepValue.Integer(written.toLongOrNull() ?: fail("'$written' is not a number"))
        }
    }

    /** Whether [c] goes on the number being read: a digit, its point, its exponent's E, or a sign right after the E. */
    private fun continuesNumber(c: Char): Boolean = when (c) {
        '-', '+' -> text[at - 1].uppercaseChar() == 'E'
        else -> c.isDigit() || c == '.' || c.uppercaseChar() == 'E'
    }

    /** A string between apostrophes, a doubled apostrophe standing for one; the control directives left as written. */
    private fun string(): String {
        expect('\'')
        val out = StringBuilder()
        while (true) {
            val c = text.getOrNull(at++) ?: fail("a string runs to the end of the file")
            if (c == '\'') {
                if (peek() == '\'') {
                    out.append('\'')
                    at++
                } else {
                    return decoded(out.toString())
                }
            } else {
                out.append(c)
            }
        }
    }

    private fun binary(): String {
        expect('"')
        val end = text.indexOf('"', at).takeIf { it >= 0 } ?: fail("a binary runs to the end of the file")
        return text.substring(at, end).also { at = end + 1 }
    }

    /** A string's control directives read: a doubled backslash one, \X2\…\X0\ UTF-16 in hex, \X\hh and \S\c Latin-1. */
    private fun decoded(raw: String): String {
        if ('\\' !in raw) return raw
        val out = StringBuilder()
        var i = 0
        while (i < raw.length) {
            when {
                raw.startsWith("\\\\", i) -> out.append('\\').also { i += 2 }
                raw.startsWith(WIDE, i) -> {
                    val end = raw.indexOf(WIDE_END, i + WIDE.length).takeIf { it >= 0 } ?: fail("an \\X2\\ string has no \\X0\\")
                    raw.substring(i + WIDE.length, end).chunked(WIDE_DIGITS).forEach { out.append(it.toInt(HEX).toChar()) }
                    i = end + WIDE_END.length
                }
                raw.startsWith(BYTE, i) -> {
                    out.append(raw.substring(i + BYTE.length, i + BYTE.length + BYTE_DIGITS).toInt(HEX).toChar())
                    i += BYTE.length + BYTE_DIGITS
                }
                raw.startsWith(HIGH, i) -> out.append((raw[i + HIGH.length].code + LATIN_HIGH).toChar()).also { i += HIGH.length + 1 }
                else -> out.append(raw[i]).also { i++ }
            }
        }
        return out.toString()
    }

    private fun keyword(): String {
        skipSpace()
        val start = at
        while (peek()?.let { it.isLetterOrDigit() || it == '_' || it == '-' } == true) at++
        if (start == at) fail("expected a name")
        return text.substring(start, at).uppercase()
    }

    private fun digits(): String {
        val start = at
        while (peek()?.isDigit() == true) at++
        if (start == at) fail("expected digits")
        return text.substring(start, at)
    }

    private fun peek(): Char? = text.getOrNull(at)

    private fun peekWord(word: String): Boolean = text.startsWith(word, at)

    private fun expect(c: Char) {
        skipSpace()
        if (text.getOrNull(at) != c) fail("expected '$c'")
        at++
    }

    private fun expectWord(word: String) {
        skipSpace()
        if (!text.startsWith(word, at)) fail("expected $word")
        at += word.length
    }

    /** Skips white space and comments, `/* … */`. */
    private fun skipSpace() {
        while (at < text.length) {
            when {
                text[at].isWhitespace() -> at++
                text.startsWith("/*", at) -> at = text.indexOf("*/", at + 2).takeIf { it >= 0 }?.plus(2) ?: text.length
                else -> return
            }
        }
    }

    private fun fail(message: String): Nothing {
        val line = text.substring(0, at.coerceAtMost(text.length)).count { it == '\n' } + 1
        throw StepException("line $line: $message")
    }

    private companion object {
        const val HEX = 16

        /** What \S\ adds to the character after it. */
        const val LATIN_HIGH = 128

        const val WIDE = "\\X2\\"
        const val WIDE_END = "\\X0\\"
        const val BYTE = "\\X\\"
        const val BYTE_DIGITS = 2
        const val HIGH = "\\S\\"
    }
}

/** Writes the data section of an exchange structure, numbering instances in the order they are added. */
class StepWriter {
    private val lines = ArrayList<String>()

    /** Adds an instance of [type] with [attributes], already written as STEP text, and returns its reference. */
    fun add(type: String, vararg attributes: String): String = record("$type(${attributes.joinToString(",")})")

    /** Adds a complex instance of the partial [records], each written in full, in the alphabetical order the standard asks for. */
    fun complex(vararg records: String): String = record("(${records.sorted().joinToString(" ")})")

    private fun record(text: String): String {
        lines += "#${lines.size + 1}=$text;"
        return "#${lines.size}"
    }

    /** The whole file: header, then the instances added. */
    fun file(name: String, schema: String, timestamp: String): String = buildString {
        appendLine("ISO-10303-21;")
        appendLine("HEADER;")
        appendLine("FILE_DESCRIPTION(('dittoCAD part'),'2;1');")
        appendLine("FILE_NAME(${text(name)},${text(timestamp)},(''),(''),'dittoCAD','dittoCAD','');")
        appendLine("FILE_SCHEMA((${text(schema)}));")
        appendLine("ENDSEC;")
        appendLine("DATA;")
        lines.forEach(::appendLine)
        appendLine("ENDSEC;")
        appendLine("END-ISO-10303-21;")
    }

    companion object {
        /** A string as STEP writes it: between apostrophes, each apostrophe doubled; characters past ASCII as \X2\ hex. */
        fun text(value: String): String = buildString {
            append('\'')
            value.forEach { c ->
                when {
                    c == '\'' -> append("''")
                    c == '\\' -> append("\\\\")
                    c.code in PRINTABLE -> append(c)
                    else -> append("\\X2\\").append(c.code.toString(HEX).uppercase().padStart(WIDE_DIGITS, '0')).append("\\X0\\")
                }
            }
            append('\'')
        }

        /** A real as STEP writes it: the shortest text that reads back as the same double, always with a point. */
        fun real(value: Double): String {
            require(value.isFinite()) { "a STEP real is finite" }
            val written = value.toString().uppercase()
            return if ('.' in written) written else written.replace("E", ".E").let { if ('.' in it) it else "$it." }
        }

        fun list(items: List<String>): String = items.joinToString(",", "(", ")")

        private val PRINTABLE = 0x20..0x7E
        private const val HEX = 16
    }
}

/** The hex digits of one UTF-16 unit in a \X2\ string. */
private const val WIDE_DIGITS = 4
