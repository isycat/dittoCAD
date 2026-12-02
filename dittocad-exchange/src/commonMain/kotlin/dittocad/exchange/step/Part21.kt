package dittocad.exchange.step

import dittocad.kernel.Tasks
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
        /** Reads the text of a STEP file, its instances in stretches that [tasks] reads side by side where the platform can. */
        fun parse(text: String, tasks: Tasks = Tasks.ONE_BY_ONE): StepFile = Parser(text).file(tasks).also { parsed.fetchAndAdd(1) }

        /** How many characters of a file one stretch of it holds, about: a few thousand instances. */
        const val STRETCH = 1 shl 18

        /** How many files have been parsed: what a test of work not done again counts. */
        val parsed = AtomicInt(0)
    }
}

/** The instances read from one stretch of a file's data section, and where the reading of it stopped. */
private class Stretch(val instances: List<StepEntity>, val end: Int)

/** A reader of the exchange structure's text from [at] on: comments skipped, instances parsed into their records. */
private class Parser(private val text: String, private var at: Int = 0) {
    // Names, enumerations and texts read once a stretch, each kept once: a file writes the same few thousands of times
    // over, and the RC buggy's front suspension held a name, an empty text and a .T. for every instance as it was read.
    private val names = HashMap<String, String>()
    private val enumerations = HashMap<String, StepValue.Enumeration>()
    private val texts = HashMap<String, StepValue.Text>()

    fun file(tasks: Tasks): StepFile {
        expectWord("ISO-10303-21")
        expect(';')
        val schemas = header()
        expectWord("DATA")
        expect(';')
        skipSpace()
        val stretches = stretches(tasks)
        // The table is made at its full size: growing it instance by instance copies it over and over.
        val room = stretches.sumOf { it.instances.size } * TABLE_ROOM_NUMERATOR / TABLE_ROOM_DENOMINATOR + 1
        val table = stretches.fold(LinkedHashMap<Int, StepEntity>(room)) { table, stretch ->
            stretch.instances.associateByTo(table) { it.id }
        }
        return StepFile(schemas, table, text)
    }

    /**
     * The data section from the cursor to its end, in stretches. [tasks] reads one from each place an instance seems to
     * begin, and a stretch is kept only where the one before it stopped at its start, so the instances are those a
     * reading from end to end finds: where a stretch began inside an instance, what lies there is read again from where
     * the one before stopped.
     */
    private fun stretches(tasks: Tasks): List<Stretch> {
        val starts = generateSequence(at) { begun(it + StepFile.STRETCH) }.toList()
        val read = tasks.all(starts.mapIndexed { index, from -> { runCatching { Parser(text, from).stretch(starts.after(index)) } } })
        fun kept(start: Int): Stretch? = starts.binarySearch(start).takeUnless { text.startsWith(END, start) }?.let { found ->
            if (found >= 0) read[found].getOrThrow() else Parser(text, start).stretch(starts.after(-found - 2))
        }
        return generateSequence(kept(at)) { kept(it.end) }.toList()
    }

    /** The start after the one at [index], or no bound past the last. */
    private fun List<Int>.after(index: Int): Int = getOrElse(index + 1) { Int.MAX_VALUE }

    /** The instances from the cursor up to [until], or to the end of the data section. */
    private fun stretch(until: Int): Stretch {
        val instances = ArrayList<StepEntity>()
        while (true) {
            skipSpace()
            if (at >= until || peekWord(END)) return Stretch(instances, at)
            instances += instance()
        }
    }

    /** Where an instance seems to begin at the head of a line, at or after [from]: null where none does. */
    private fun begun(from: Int): Int? =
        generateSequence(text.indexOf(HEAD, from)) { text.indexOf(HEAD, it + 1) }.takeWhile { it >= 0 }.map { it + 1 }.firstOrNull(::heads)

    /** Whether an instance's number and its `=` stand at [start], where a `#` is. */
    private fun heads(start: Int): Boolean {
        val digits = (start + 1 until text.length).firstOrNull { text[it] !in '0'..'9' } ?: return false
        val mark = (digits until text.length).firstOrNull { text[it] != ' ' && text[it] != '\t' }
        return digits > start + 1 && mark != null && text[mark] == '='
    }

    /** The header section; only FILE_SCHEMA's names are kept. */
    private fun header(): List<String> {
        expectWord("HEADER")
        expect(';')
        var schemas = emptyList<String>()
        while (true) {
            skipSpace()
            if (peekWord(END)) {
                expectWord(END)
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
        val id = natural()
        expect('=')
        skipSpace()
        val records = if (peek() == '(') complex() else mapOf(keyword() to parameters())
        expect(';')
        return StepEntity(id, records, start until at)
    }

    /** The partial records of a complex instance, between its brackets. */
    private fun complex(): Map<String, List<StepValue>> {
        at++
        val records = LinkedHashMap<String, List<StepValue>>()
        while (true) {
            skipSpace()
            if (peek() == ')') {
                at++
                return records
            }
            records[keyword()] = parameters()
        }
    }

    private fun parameters(): List<StepValue> {
        expect('(')
        skipSpace()
        if (peek() == ')') {
            at++
            return emptyList()
        }
        val values = ArrayList<StepValue>()
        while (true) {
            values += value()
            skipSpace()
            when (val next = text.getOrNull(at++)) {
                ',' -> continue
                // Kept as long as the file is read: no room left over for values never read.
                ')' -> return values.also { it.trimToSize() }
                else -> fail("expected , or ) but found ${next ?: "the end"}")
            }
        }
    }

    private fun value(): StepValue {
        skipSpace()
        val c = peek() ?: fail("the file ends inside an entity")
        return when {
            c == '\'' -> string().let { read -> texts.getOrPut(read) { StepValue.Text(read) } }
            c == '#' -> {
                at++
                StepValue.Reference(natural())
            }
            c == '.' -> {
                at++
                val name = keyword()
                expect('.')
                enumerations.getOrPut(name) { StepValue.Enumeration(name) }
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

    private fun number(): StepValue = plainNumber() ?: writtenNumber()

    /** How many digits of the number being read came once its first eighteen were taken, and whether any of those was not a zero. */
    private var spilled = 0
    private var cut = false

    /**
     * A number written as most are, digits, then a point and digits, then an exponent, read as it is scanned, with no
     * text made of it where it is reckoned from its digits. Null, with nothing read, where it is written otherwise.
     */
    private fun plainNumber(): StepValue? {
        val start = at
        if (text[at] == '-' || text[at] == '+') at++
        spilled = 0
        cut = false
        val wholeFrom = at
        val whole = mantissaOnto(0)
        val wholeTo = at
        val pointed = wholeTo > wholeFrom && point()
        val mantissa = if (pointed) mantissaOnto(whole) else whole
        val scale = if (pointed) at - wholeTo - 1 else 0
        val exponentFrom = at
        val power = exponent()
        val read = when {
            wholeTo == wholeFrom || power == null || goesOn() -> null
            pointed || at > exponentFrom -> real(start, mantissa, power - scale + spilled, bare = pointed && scale == 0)
            else -> mantissa.takeIf { spilled == 0 }?.let { StepValue.Integer(signed(start, it)) }
        }
        if (read == null) at = start
        return read
    }

    /** The digits at the cursor read as a whole number after those of [before], its first eighteen: the rest are counted as [spilled]. */
    private fun mantissaOnto(before: Long): Long {
        var value = before
        while (at < text.length && text[at] in '0'..'9') {
            if (value < MOST_DIGITS) {
                value = value * TEN + (text[at] - '0')
            } else {
                spilled++
                cut = cut || text[at] != '0'
            }
            at++
        }
        return value
    }

    /** Whether a point stands at the cursor, which then steps over it. */
    private fun point(): Boolean = (at < text.length && text[at] == '.').also { if (it) at++ }

    /** [size] with the sign written at [start]. */
    private fun signed(start: Int, size: Long): Long = if (text[start] == '-') -size else size

    /**
     * The real written from [start] to the cursor, its digits [mantissa] times ten to the [power]: reckoned from those
     * where it can be, or else read from its text, which a [bare] point at the end of its digits leaves to be mended.
     */
    private fun real(start: Int, mantissa: Long, power: Int, bare: Boolean): StepValue? {
        val reckoned = reckoned(mantissa, power)
        return when {
            reckoned != null -> StepValue.Number(if (text[start] == '-') -reckoned else reckoned)
            bare -> null
            else -> StepValue.Number(text.substring(start, at).toDouble())
        }
    }

    /**
     * The double nearest [mantissa] times ten to the [power]. Where digits were [cut] from it the number lies between it
     * and the next whole number, so where both round to one double, that is the nearest; where they differ, none is given.
     */
    private fun reckoned(mantissa: Long, power: Int): Double? = when {
        cut -> Decimals.over(mantissa, -power)?.takeIf { it == Decimals.over(mantissa + 1, -power) }
        else -> scaled(mantissa, power) ?: Decimals.over(mantissa, -power)
    }

    /** The digits at the cursor read as a whole number after those of [before]: -1 once they are too many to hold exactly. */
    private fun digitsOnto(before: Long): Long {
        var value = before
        while (at < text.length && text[at] in '0'..'9') {
            value = if (value < 0 || value >= MOST_DIGITS) -1 else value * TEN + (text[at] - '0')
            at++
        }
        return value
    }

    /** The exponent written at the cursor, 0 where none is: null where an E is followed by no digits, or by too many. */
    private fun exponent(): Int? {
        if (at >= text.length || text[at].uppercaseChar() != 'E') return 0
        at++
        val negative = at < text.length && text[at] == '-'
        if (negative || (at < text.length && text[at] == '+')) at++
        val from = at
        val value = digitsOnto(0)
        return value.takeIf { at > from && it in 0..MOST_EXPONENT }?.toInt()?.let { if (negative) -it else it }
    }

    /** Whether the character at the cursor goes on the number before it. */
    private fun goesOn(): Boolean = at < text.length && continuesNumber(text[at])

    /**
     * [mantissa] times ten to the [power], where a double holds both the mantissa and that power of ten exactly: their
     * product or quotient, rounded once, is the double nearest the number written. Null for any other.
     */
    private fun scaled(mantissa: Long, power: Int): Double? = when {
        mantissa !in 0..EXACT || power < -TENS.lastIndex || power > TENS.lastIndex -> null
        power < 0 -> mantissa.toDouble() / TENS[-power]
        else -> mantissa.toDouble() * TENS[power]
    }

    /** A number written any other way, read from its text. */
    private fun writtenNumber(): StepValue {
        val start = at
        at++ // a sign or the first digit
        while (goesOn()) at++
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

    /**
     * A string between apostrophes, a doubled apostrophe standing for one; the control directives left as written. A
     * line break in it is the file's, not the string's: writers wrap long lines inside strings, and a break that is the
     * string's own is written as a control directive, so a name wrapped after "Difi ház_1" reads "Difi ház_1:1".
     */
    private fun string(): String {
        expect('\'')
        // Most strings hold no apostrophe, and most of those nothing at all: they are cut from the text as they stand.
        val end = text.indexOf('\'', at)
        if (end >= 0 && text.getOrNull(end + 1) != '\'') return decoded(unbroken(text.substring(at, end))).also { at = end + 1 }
        val out = StringBuilder()
        while (true) {
            val c = text.getOrNull(at++) ?: fail("a string runs to the end of the file")
            if (c == '\'') {
                if (peek() == '\'') {
                    out.append('\'')
                    at++
                } else {
                    return decoded(unbroken(out.toString()))
                }
            } else {
                out.append(c)
            }
        }
    }

    /** [raw] without the line breaks the file wraps its lines at. */
    private fun unbroken(raw: String): String = if ('\n' in raw || '\r' in raw) raw.filterNot { it == '\n' || it == '\r' } else raw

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
        val name = text.substring(start, at).uppercase()
        return names.getOrPut(name) { name }
    }

    /** An instance's number: the digits at the cursor. */
    private fun natural(): Int {
        val start = at
        val value = digitsOnto(0)
        if (start == at) fail("expected digits")
        return value.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
            ?: fail("#${text.substring(start, at)} is past the highest number an instance has")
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
            val c = text[at]
            when {
                // No mark of ASCII is white space, and only the stroke opens a comment.
                c in MARKS && c != '/' -> return
                c.isWhitespace() -> at++
                c == '/' && text.startsWith("/*", at) -> at = text.indexOf("*/", at + 2).takeIf { it >= 0 }?.plus(2) ?: text.length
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
        const val TEN = 10L

        /** What ends a section of the file. */
        const val END = "ENDSEC"

        /** A line's end and the mark an instance begins with. */
        const val HEAD = "\n#"

        /** A whole number below this takes one more digit and stays below ten to the eighteenth, which a Long holds. */
        const val MOST_DIGITS = 100_000_000_000_000_000L

        /** The most an exponent is read as on the way: a double's own run to a few hundred. */
        const val MOST_EXPONENT = 9999L

        /** Two to the fifty-third: every whole number up to it is a double. */
        const val EXACT = 1L shl 53
        const val EXACT_TENS = 23

        /** The powers of ten that are doubles exactly, 1 to ten to the twenty-second: each ten times the one before, exactly. */
        val TENS = DoubleArray(EXACT_TENS).also { tens -> tens.indices.forEach { tens[it] = if (it == 0) 1.0 else tens[it - 1] * TEN } }

        /** The marks of ASCII, all but its controls and its space. */
        val MARKS = '!'..'~'

        /** A table of a load of three quarters has room for its entries at four thirds their number. */
        const val TABLE_ROOM_NUMERATOR = 4
        const val TABLE_ROOM_DENOMINATOR = 3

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
