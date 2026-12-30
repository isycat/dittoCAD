package dittocad.exchange.step

import dittocad.kernel.Tasks
import dittocad.kernel.math.Vec3
import dittocad.numbers.Message
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** Counted work of STEP parsing, reading, styling, and splitting: verified by work-count tests, never timed. */
internal object StepWork {
    @Volatile
    var entitiesSkipped: Long = 0L
        internal set

    @Volatile
    var attributesParsed: Long = 0L
        internal set

    @Volatile
    var directTriples: Long = 0L
        internal set

    @Volatile
    var styleResolutions: Long = 0L
        internal set

    @Volatile
    var sameAsScans: Long = 0L
        internal set

    @Volatile
    var splitStyleLookups: Long = 0L
        internal set
}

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
 * from a file, [source] is where its text lies in it, from its `#` to its `;`, and its records are read from there each
 * time they are asked for: a file's instances kept parsed held 188 MB of the RC buggy's 554 MB peak as it opened, beside
 * the solids read from them (2026-12-03). An instance keeps its types alone.
 */
class StepEntity private constructor(
    val id: Int,
    private val given: Map<String, List<StepValue>>?,
    private val text: String?,
    // The type of a simple instance as a text, of a complex one its partial types as an array of them, in order.
    private val typed: Any,
    internal val sourceFirst: Int,
    internal val sourceLast: Int,
) {
    internal constructor(id: Int, records: Map<String, List<StepValue>>, sourceFirst: Int, sourceLast: Int) :
        this(id, records, null, records.keys.singleOrNull() ?: records.keys.toTypedArray(), sourceFirst, sourceLast)

    constructor(id: Int, records: Map<String, List<StepValue>>, source: IntRange = IntRange.EMPTY) :
        this(id, records, source.first, source.last)

    /** Its records, read from where its text lies in the file, or as it was made. */
    val records: Map<String, List<StepValue>> get() = given ?: Parser(checkNotNull(text), sourceFirst, keeping = false).records()

    // Kept as its two ends: a range held for each instance was a twentieth of what reading a file made.
    val source: IntRange get() = sourceFirst..sourceLast

    /** Its types: one for a simple instance, each of a complex one's partial records in order. */
    val types: List<String> get() = (typed as? String)?.let(::listOf) ?: (typed as Array<*>).map { it as String }

    /** The type of a simple instance; of a complex one, its partial types joined. */
    val type: String get() = typed as? String ?: types.joinToString(" ")

    /** The attributes of the record of [type], or of the only one. */
    fun attributes(type: String = this.type): List<StepValue> = when {
        // A simple instance read from a file reads its values alone, with no map made round them.
        given == null && typed == type -> Parser(checkNotNull(text), sourceFirst, keeping = false).attributes()
        else -> records[type]
    } ?: throw StepException("#$id is ${this.type}, not $type")

    /**
     * Reads a `(x, y[, z])` triple directly from an entity of [expectedType] (such as `CARTESIAN_POINT` or
     * `DIRECTION`), scaled by [scale], without allocating intermediate [StepValue] lists or boxed numbers.
     */
    internal fun readTriple(expectedType: String, scale: Double = 1.0): Vec3 {
        if (given == null && typed == expectedType) {
            StepWork.directTriples++
            return Parser(checkNotNull(text), sourceFirst, keeping = false).triple(scale)
        }
        val coords = attributes(expectedType)[1].items()
        val x = coords[0].number() * scale
        val y = coords[1].number() * scale
        val z = if (coords.size > 2) coords[2].number() * scale else 0.0
        return Vec3(x, y, z)
    }

    fun has(type: String): Boolean = (typed as? String)?.let { it == type } ?: (typed as Array<*>).contains(type)

    /**
     * Each instance this one refers to, in the order it writes them: read off its text where it was read from a file,
     * its strings and comments passed over, with no values made of it.
     */
    internal fun eachReference(each: Referred) {
        given?.values?.flatten()?.forEach { referencesIn(it, each) }
        val text = text ?: return
        var at = text.indexOf('=', sourceFirst) + 1
        while (at in 1..sourceLast) {
            at = when (text[at]) {
                '\'' -> afterString(text, at)
                '"' -> text.indexOf('"', at + 1).takeIf { it >= 0 } ?: sourceLast
                '/' -> afterComment(text, at)
                '#' -> afterReference(text, at, each)
                else -> at
            } + 1
        }
    }

    /** Where the comment opened at [at] closes, at its slash; [at] itself where none opens there. */
    private fun afterComment(text: String, at: Int): Int =
        if (text.getOrNull(at + 1) != '*') at else text.indexOf("*/", at + 2).let { if (it < 0) sourceLast else it + 1 }

    /** Where the string opened at [at] closes: at the apostrophe not doubled after it. */
    private fun afterString(text: String, at: Int): Int {
        var i = at + 1
        while (i <= sourceLast && !(text[i] == '\'' && text.getOrNull(i + 1) != '\'')) i += if (text[i] == '\'') 2 else 1
        return i
    }

    /** The reference written at [at], given to [each]; where its digits end. */
    private fun afterReference(text: String, at: Int, each: Referred): Int {
        var i = at
        var id = 0
        while (i + 1 <= sourceLast && text[i + 1] in '0'..'9') id = (id * Parser.TEN).toInt() + (text[++i] - '0')
        each.put(id)
        return i
    }

    private fun referencesIn(value: StepValue, each: Referred) {
        when (value) {
            is StepValue.Reference -> each.put(value.id)
            is StepValue.Items -> value.values.forEach { referencesIn(it, each) }
            is StepValue.Typed -> referencesIn(value.value, each)
            else -> Unit
        }
    }

    /** This instance, its text written again in [into] from [first] on, read from there. */
    internal fun movedTo(into: String, first: Int): StepEntity =
        StepEntity(id, given?.takeIf { text == null }, into.takeIf { text != null }, typed, first, first + sourceLast - sourceFirst)

    /** What takes the ids of instances referred to, one by one, unboxed. */
    internal fun interface Referred {
        fun put(id: Int)
    }

    internal companion object {
        /** The instance [id] whose text lies in [text] from [first] to [last], of [types] (a text, or an array of them). */
        fun read(id: Int, text: String, types: Any, first: Int, last: Int) = StepEntity(id, null, text, types, first, last)
    }
}

/** A failure to read or write a file: what in it could not be read or written, and where, its sizes kept as sizes. */
class StepException(val said: Message) : Exception(said.toString()) {
    constructor(text: String) : this(Message.of(text))
}

/** The data section of a STEP file, by instance id, and the header's schema names; [text] is the file it was read from. */
class StepFile internal constructor(
    val schemas: List<String>,
    val entities: Map<Int, StepEntity>,
    val text: String,
    private val indexed: Index?,
) {
    constructor(schemas: List<String>, entities: Map<Int, StepEntity>, text: String = "") : this(schemas, entities, text, null)

    /** [entity]'s instance as the file writes it, byte for byte. */
    fun source(entity: StepEntity): String = text.substring(entity.sourceFirst, entity.sourceLast + 1)

    operator fun get(reference: StepValue): StepEntity {
        val id = (reference as? StepValue.Reference)?.id ?: throw StepException("expected a reference, found $reference")
        return entities[id] ?: throw StepException("#$id is referred to but not in the file")
    }

    /** The instances with a record of each type, in the order of their ids, and the highest id. */
    internal class Index(val byType: Map<String, List<StepEntity>>, val lastId: Int)

    /**
     * The file's index: the one its parse made, stretch by stretch side by side, or one made in one pass over it the
     * first time it is asked for, so no reader scans every instance again for each type it wants.
     */
    private val index: Index by lazy {
        indexed?.let { return@lazy it }
        scans++
        val byType = LinkedHashMap<String, MutableList<StepEntity>>()
        var last = 0
        entities.values.forEach { entity ->
            entity.records.keys.forEach { byType.getOrPut(it) { ArrayList() } += entity }
            last = maxOf(last, entity.id)
        }
        Index(byType.mapValues { (_, found) -> found.sortedBy { it.id } }, last)
    }

    /** How many times every instance of the file was visited: once, by the index of types, however many readers ask. */
    internal var scans = if (indexed == null) 0 else 1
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
private class Stretch(val instances: List<StepEntity>, val end: Int, val byType: Map<String, List<StepEntity>>)

/**
 * Texts kept once each, found by the characters they are written in: one already kept is given back with no text cut
 * for it. A name or a string cut from the file and then looked up made a text for each of the file's hundreds of
 * thousands, a fifth of what reading it made, to keep a few hundred.
 */
private class Kept {
    private var slots = arrayOfNulls<String>(2)
    private var size = 0

    /** The text kept that [text] holds from [start] to before [end], kept now where none is. */
    fun of(text: String, start: Int, end: Int): String {
        var hash = 0
        for (i in start until end) hash = HASH_STEP * hash + text[i].code
        var slot = hash and (slots.size - 1)
        while (true) {
            val kept = slots[slot] ?: break
            if (kept.length == end - start && text.regionMatches(start, kept, 0, end - start)) return kept
            slot = (slot + 1) and (slots.size - 1)
        }
        val made = text.substring(start, end)
        slots[slot] = made
        if (++size * 2 > slots.size) grow()
        return made
    }

    private fun grow() {
        val old = slots
        slots = arrayOfNulls(old.size * 2)
        old.forEach { kept ->
            if (kept != null) {
                var slot = kept.hashCode() and (slots.size - 1)
                while (slots[slot] != null) slot = (slot + 1) and (slots.size - 1)
                slots[slot] = kept
            }
        }
    }

    private companion object {
        // The step String's own hash takes from one character to the next, read off the hash of two characters, so a
        // text kept is placed again by its hashCode as the table grows.
        val HASH_STEP = "\u0001\u0000".hashCode()
    }
}

/**
 * Instances by id, each in the slot of its id: a file numbers its instances about one after another, and a table of
 * them hashed one by one took as long to fill as the file took to read side by side.
 */
private class ById(private val slots: Array<StepEntity?>, override val size: Int) : AbstractMap<Int, StepEntity>() {
    override fun get(key: Int): StepEntity? = slots.getOrNull(key)

    override fun containsKey(key: Int): Boolean = get(key) != null

    override val entries: Set<Map.Entry<Int, StepEntity>> = object : AbstractSet<Map.Entry<Int, StepEntity>>() {
        override val size: Int get() = this@ById.size

        override fun iterator(): Iterator<Map.Entry<Int, StepEntity>> = slots.asSequence().filterNotNull().map(::Slot).iterator()
    }

    private class Slot(override val value: StepEntity) : Map.Entry<Int, StepEntity> {
        override val key: Int get() = value.id

        override fun equals(other: Any?): Boolean = other is Map.Entry<*, *> && other.key == key && other.value == value

        override fun hashCode(): Int = key.hashCode() xor value.hashCode()
    }
}

/** A reader of the exchange structure's text from [at] on: comments skipped, instances parsed into their records. */
private class Parser(private val text: String, private var at: Int = 0, keeping: Boolean = true) {
    // Names, enumerations and texts read once a stretch, each kept once: a file writes the same few thousands of times
    // over, and the RC buggy's front suspension held a name, an empty text and a .T. for every instance as it was read.
    // An instance read alone, as its values are asked for, keeps nothing: what it reads goes with it.
    private val names = if (keeping) Kept() else null
    private val enumerations by lazy { if (keeping) LinkedHashMap<String, StepValue.Enumeration>() else null }
    private val texts by lazy { if (keeping) LinkedHashMap<String, StepValue.Text>() else null }
    private val strings by lazy { if (keeping) Kept() else null }

    fun file(tasks: Tasks): StepFile {
        expectWord("ISO-10303-21")
        expect(';')
        val schemas = header()
        expectWord("DATA")
        expect(';')
        skipSpace()
        val stretches = stretches(tasks)
        val count = stretches.sumOf { it.instances.size }
        val lastId = stretches.maxOfOrNull { stretch -> stretch.instances.maxOfOrNull { it.id } ?: 0 } ?: 0
        // Numbers far apart are kept in a table hashed, and an instance numbered twice in one, the later kept.
        if (lastId > 2 * count) return StepFile(schemas, stretches.flatMap { it.instances }.associateBy { it.id }, text)
        val slots = arrayOfNulls<StepEntity>(lastId + 1)
        stretches.forEach { stretch -> stretch.instances.forEach { slots[it.id] = it } }
        val unique = slots.count { it != null }
        if (unique < count) return StepFile(schemas, stretches.flatMap { it.instances }.associateBy { it.id }, text)
        val types = stretches.flatMapTo(LinkedHashSet()) { it.byType.keys }
        val byType = types.associateWith { type ->
            stretches.flatMap { it.byType[type].orEmpty() }.let { found ->
                if ((1 until found.size).all { found[it - 1].id < found[it].id }) found else found.sortedBy { it.id }
            }
        }
        return StepFile(schemas, ById(slots, count), text, StepFile.Index(byType, lastId))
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
        // The instances with a record of each type, grouped as they are read.
        val byType = LinkedHashMap<String, MutableList<StepEntity>>()
        while (true) {
            skipSpace()
            if (at >= until || peekWord(END)) return Stretch(instances, at, byType)
            instances += instance(byType)
        }
    }

    /** The instance at the cursor, added to [byType] under each type it has a record of. */
    private fun instance(byType: LinkedHashMap<String, MutableList<StepEntity>>): StepEntity {
        val start = at
        expect('#')
        val id = natural()
        expect('=')
        skipSpace()
        if (peek() == '(') {
            // Validate syntax without allocating parameter trees; records are read from the text when asked.
            val types = skipComplexTypes()
            expect(';')
            StepWork.entitiesSkipped++
            val entity = StepEntity.read(id, text, types, start, at - 1)
            for (type in types) byType.getOrPut(type) { ArrayList() } += entity
            return entity
        }
        val type = keyword()
        skipParameters()
        expect(';')
        StepWork.entitiesSkipped++
        val entity = StepEntity.read(id, text, type, start, at - 1)
        byType.getOrPut(type) { ArrayList() } += entity
        return entity
    }

    /** The values of the simple instance whose text begins at the cursor, at its `#`. */
    fun attributes(): List<StepValue> {
        StepWork.attributesParsed++
        expect('#')
        natural()
        expect('=')
        skipKeyword()
        return parameters()
    }

    /** The records of the instance whose text begins at the cursor, at its `#`. */
    fun records(): Map<String, List<StepValue>> {
        StepWork.attributesParsed++
        expect('#')
        natural()
        expect('=')
        skipSpace()
        if (peek() == '(') return complex()
        val type = keyword()
        return mapOf(type to parameters())
    }

    /** Reads `(label, (x, y[, z]))` of a simple point or direction entity directly into a [Vec3]. */
    fun triple(scale: Double): Vec3 {
        expect('#')
        natural()
        expect('=')
        skipKeyword()
        expect('(')
        skipValue()
        expect(',')
        expect('(')
        val x = readDouble() * scale
        expect(',')
        val y = readDouble() * scale
        skipSpace()
        val z = if (peek() == ',') {
            at++
            readDouble() * scale
        } else {
            0.0
        }
        expect(')')
        expect(')')
        return Vec3(x, y, z)
    }

    private fun readDouble(): Double {
        skipSpace()
        val c = peek() ?: fail("the file ends inside an entity")
        return if (c == '-' || c == '+' || c.isDigit()) plainDouble() else value().number()
    }

    private fun plainDouble(): Double {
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
        val parsed = when {
            wholeTo == wholeFrom || power == null || goesOn() -> Double.NaN
            pointed || at > exponentFrom -> {
                val reckoned = reckoned(mantissa, power - scale + spilled)
                when {
                    reckoned.isNaN() -> Double.NaN
                    text[start] == '-' -> -reckoned
                    else -> reckoned
                }
            }
            spilled == 0 -> signed(start, mantissa).toDouble()
            else -> Double.NaN
        }
        if (!parsed.isNaN()) return parsed
        at = start
        return writtenNumber().number()
    }

    /** Validates a complex instance's partial records and returns their distinct type names in order. */
    private fun skipComplexTypes(): Array<String> {
        at++
        val types = ArrayList<String>()
        while (true) {
            skipSpace()
            if (peek() == ')') {
                at++
                return types.toTypedArray()
            }
            val type = keyword()
            skipParameters()
            if (type !in types) types += type
        }
    }

    /** Validates a parenthesised parameter list without allocating [StepValue] objects or lists. */
    private fun skipParameters() {
        expect('(')
        skipSpace()
        if (peek() == ')') {
            at++
            return
        }
        while (true) {
            skipValue()
            skipSpace()
            when (val next = text.getOrNull(at++)) {
                ',' -> continue
                ')' -> return
                else -> fail("expected , or ) but found ${next ?: "the end"}")
            }
        }
    }

    private fun skipValue() {
        skipSpace()
        val c = peek() ?: fail("the file ends inside an entity")
        when {
            c == '\'' -> skipString()
            c == '#' -> {
                at++
                natural()
            }
            c == '.' -> {
                at++
                skipKeyword()
                expect('.')
            }
            c == '$' || c == '*' -> at++
            c == '(' -> skipParameters()
            c == '-' || c == '+' || c.isDigit() -> skipNumber()
            c.isLetter() || c == '_' -> {
                skipKeyword()
                skipParameters()
            }
            c == '"' -> skipBinary()
            else -> fail("unexpected '$c'")
        }
    }

    private fun skipNumber() {
        val start = at
        if (text[at] == '-' || text[at] == '+') at++
        spilled = 0
        cut = false
        val wholeFrom = at
        mantissaOnto(0)
        val wholeTo = at
        val pointed = wholeTo > wholeFrom && point()
        if (pointed) mantissaOnto(0)
        val exponentFrom = at
        val power = exponent()
        val syntaxOk = wholeTo > wholeFrom && power != null && !goesOn()
        val fits = pointed || at > exponentFrom || spilled == 0
        if (!syntaxOk || !fits) {
            at = start
            writtenNumber()
        }
    }

    private fun skipString() {
        expect('\'')
        val end = text.indexOf('\'', at)
        if (end >= 0 && text.getOrNull(end + 1) != '\'') {
            var escaped = false
            for (i in at until end) if (text[i] == '\\') escaped = true
            if (escaped) decoded(unbroken(text.substring(at, end)))
            at = end + 1
            return
        }
        val out = StringBuilder()
        var escaped = false
        while (true) {
            val c = text.getOrNull(at++) ?: fail("a string runs to the end of the file")
            when {
                c == '\'' && peek() == '\'' -> {
                    out.append('\'')
                    at++
                }
                c == '\'' -> {
                    if (escaped) decoded(unbroken(out.toString()))
                    return
                }
                else -> {
                    if (c == '\\') escaped = true
                    out.append(c)
                }
            }
        }
    }

    private fun skipBinary() {
        expect('"')
        val end = text.indexOf('"', at).takeIf { it >= 0 } ?: fail("a binary runs to the end of the file")
        at = end + 1
    }

    private fun skipKeyword() {
        skipSpace()
        val start = at
        while (at < text.length) {
            val c = text[at]
            if (!(c.isLetterOrDigit() || c == '_' || c == '-')) break
            at++
        }
        if (start == at) fail("expected a name")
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
            c == '\'' -> string().let { read -> texts?.getOrPut(read) { StepValue.Text(read) } ?: StepValue.Text(read) }
            c == '#' -> {
                at++
                StepValue.Reference(natural())
            }
            c == '.' -> {
                at++
                val name = keyword()
                expect('.')
                enumerations?.getOrPut(name) { StepValue.Enumeration(name) } ?: StepValue.Enumeration(name)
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
            !reckoned.isNaN() -> StepValue.Number(if (text[start] == '-') -reckoned else reckoned)
            bare -> null
            else -> StepValue.Number(text.substring(start, at).toDouble())
        }
    }

    /**
     * The double nearest [mantissa] times ten to the [power]. Where digits were [cut] from it the number lies between it
     * and the next whole number, so where both round to one double, that is the nearest; where they differ, none is given.
     * None is NaN, never a number written: a double boxed for each number read was a twentieth of what reading made.
     */
    private fun reckoned(mantissa: Long, power: Int): Double = when {
        cut -> Decimals.over(mantissa, -power)?.takeIf { it == Decimals.over(mantissa + 1, -power) } ?: Double.NaN
        else -> scaled(mantissa, power).takeUnless { it.isNaN() } ?: Decimals.over(mantissa, -power) ?: Double.NaN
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
     * product or quotient, rounded once, is the double nearest the number written. NaN for any other.
     */
    private fun scaled(mantissa: Long, power: Int): Double = when {
        mantissa !in 0..EXACT || power < -TENS.lastIndex || power > TENS.lastIndex -> Double.NaN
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
        // Most strings hold no apostrophe, and most of those nothing at all: they are taken from the text as they stand,
        // each kept once.
        val end = text.indexOf('\'', at)
        if (end >= 0 && text.getOrNull(end + 1) != '\'') {
            var plain = true
            for (i in at until end) if (text[i] == '\\' || text[i] == '\n' || text[i] == '\r') plain = false
            val read = if (plain) strings?.of(text, at, end) ?: text.substring(at, end) else decoded(unbroken(text.substring(at, end)))
            at = end + 1
            return read
        }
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
        var upper = true
        while (at < text.length) {
            val c = text[at]
            if (!(c.isLetterOrDigit() || c == '_' || c == '-')) break
            if (c.isLowerCase()) upper = false
            at++
        }
        if (start == at) fail("expected a name")
        if (upper) return names?.of(text, start, at) ?: text.substring(start, at)
        val name = text.substring(start, at).uppercase()
        return names?.of(name, 0, name.length) ?: name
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

    companion object {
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

    /** Writes the instance [reference] names anew, as [type] with [attributes], which may name instances added after it. */
    fun replace(reference: String, type: String, vararg attributes: String) {
        lines[reference.drop(1).toInt() - 1] = "$reference=$type(${attributes.joinToString(",")});"
    }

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
