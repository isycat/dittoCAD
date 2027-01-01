package dittocad.exchange.step

import dittocad.exchange.archive.PackedText
import dittocad.kernel.Tasks
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * One place a STEP file puts one of its solids: [name]d as the file names that use of it (or the solid itself, where no
 * assembly uses it), the solid alone as a STEP file of its own, [step], and the motion [placing] that puts it there,
 * inside the uses of sub-assemblies [within], from the outermost in. Its [solid] is the file's number for the solid, the
 * same wherever a product holding it is used again, and its [occurrence] tells the use of the product holding it from
 * every other use, of it or another. [packed] is [step] as it is held once read, one for every use of the solid.
 */
class SolidUse(
    val name: String,
    val step: String,
    val placing: Transform,
    val within: List<AssemblyUse> = emptyList(),
    val solid: Int = 0,
    val occurrence: String = "",
    val packed: PackedText = PackedText.of(step),
    val material: StepMaterial? = null,
    val outerUse: String? = null,
)

/**
 * One use of an assembly in a file: its [name], and [key], which tells it from every other use, of it or another; and
 * [product], the same for every use of the one product, where the file says which it is.
 */
data class AssemblyUse(val key: String, val name: String, val product: String = "")

/**
 * A STEP file taken apart into its solids, each where the file's assemblies put it, so each can be a volume of its own.
 * A solid's own file holds the instances it is made of, copied from the file byte for byte (its faces, edges, points
 * and surfaces, its units, and the styles that colour it), and a representation naming it in its context: what it reads
 * as is what the whole file reads as, whatever the reader holds or cannot hold yet.
 */
object StepSplit {
    /** The solids of the file [text] is, as those of the file it parses to. */
    fun of(text: String, title: String, tasks: Tasks = Tasks.ONE_BY_ONE): List<SolidUse> = of(StepFile.parse(text), title, tasks)

    /**
     * [file]'s solids, each use of each in the order the file numbers them; a file of none says what it holds instead.
     * Each solid's own file is written once, by [tasks]: they share nothing, so they can be written side by side.
     */
    fun of(file: StepFile, title: String, tasks: Tasks = Tasks.ONE_BY_ONE): List<SolidUse> {
        val names = LinkedHashSet<String>()
        // Each styling indexed by the instance it styles, once for all solids.
        val stylesByItem = LinkedHashMap<Int, MutableList<StepEntity>>()
        StepStyles.stylings(file).forEach { style ->
            styledItem(style)?.let { item -> stylesByItem.getOrPut(item) { ArrayList() } += style }
        }
        val uses = usesOf(file)
        val solids = uses.distinctBy { (solid, _, _) -> solid.id }
        val alone = solids.map { (solid, _, _) -> solid.id }
            .zip(
                tasks.all(
                    solids.map { (solid, context, instances) ->
                        { alone(file, solid, context, stylesByItem, instances.size).let { it to PackedText.of(it) } }
                    },
                ),
            ).toMap()
        // A use names the solid when it is the only solid there (the uses that place it, not their names, which may repeat);
        // a product of several names each by the solid's own name.
        val solidsAt = uses.flatMap { (_, _, instances) -> instances.map { it.uses } }.groupingBy { it }.eachCount()
        return uses.flatMap { (solid, _, instances) ->
            val (step, packed) = alone.getValue(solid.id)
            val own = solid.attributes()[0].label().ifBlank { title }
            instances.map { instance ->
                val only = solidsAt.getValue(instance.uses) == 1
                val name = instance.path.lastOrNull()?.takeIf { only } ?: own
                // The uses over it that are assemblies: all of them, but for a use of its own product, which names it.
                val assemblies = if (only) instance.path.size - 1 else instance.path.size
                val within = (0 until maxOf(assemblies, 0)).map { at ->
                    AssemblyUse(instance.uses.take(at + 1).joinToString("/"), instance.path[at], productUsed(file, instance.uses[at]))
                }
                SolidUse(
                    unique(name, names),
                    step,
                    instance.placing,
                    within,
                    solid.id,
                    instance.uses.joinToString("/"),
                    packed,
                    instance.material,
                    instance.path.firstOrNull(),
                )
            }
        }
    }

    /**
     * [solid] alone, in [context], with those of [styles] that colour it or its faces: a STEP file of its own. Its
     * instances are those of [file], so the file is kept read as well as written ([SplitFiles]), for each of the [uses]
     * of it to read without parsing what was just parsed.
     */
    private fun alone(file: StepFile, solid: StepEntity, context: StepEntity, stylesByItem: Map<Int, List<StepEntity>>, uses: Int): String {
        val kept = Ids()
        reach(file, intArrayOf(solid.id, context.id), kept)
        if (stylesByItem.isNotEmpty()) {
            val styling = ArrayList<StepEntity>()
            kept.forEach { id ->
                StepWork.splitStyleLookups++
                stylesByItem[id]?.let(styling::addAll)
            }
            if (styling.isNotEmpty()) reach(file, IntArray(styling.size) { styling[it].id }, kept)
        }
        val all = kept.sorted()
        val next = file.lastId + 1
        // Where each instance's text begins in the file written: each is read from there, as the file's were.
        val starts = IntArray(all.size)
        val representation = "#$next=ADVANCED_BREP_SHAPE_REPRESENTATION('',(#${solid.id}),#${context.id});"
        var representedAt = 0
        val text = buildString {
            appendLine("ISO-10303-21;")
            appendLine("HEADER;")
            appendLine("FILE_DESCRIPTION(('one solid of a STEP file'),'2;1');")
            appendLine("FILE_NAME('','',(''),(''),'dittoCAD','dittoCAD','');")
            appendLine("FILE_SCHEMA((${file.schemas.joinToString(",") { StepWriter.text(it) }}));")
            appendLine("ENDSEC;")
            appendLine("DATA;")
            all.forEachIndexed { index, id ->
                val entity = file.entities.getValue(id)
                starts[index] = length
                append(file.text, entity.sourceFirst, entity.sourceLast + 1).append('\n')
            }
            representedAt = length
            appendLine(representation)
            appendLine("ENDSEC;")
            appendLine("END-ISO-10303-21;")
        }
        val read = LinkedHashMap<Int, StepEntity>(all.size + 1)
        all.forEachIndexed { index, id -> read[id] = file.entities.getValue(id).movedTo(text, starts[index]) }
        read[next] = StepEntity.read(next, text, REPRESENTATION, representedAt, representedAt + representation.length - 1)
        SplitFiles.keep(StepFile(file.schemas, read, text), uses)
        return text
    }

    /**
     * Keeps each solid's own file of [readers]'s keys, as [of] wrote it, read for as many reads as its count says (the
     * holders that will read it, each once), and gives up those counted none: a file nobody reads again is not held.
     */
    fun readBy(readers: Map<String, Int>) = SplitFiles.readBy(readers)

    /** [from] and every instance they refer to, through any depth, added to [seen]: those already in it are not followed again. */
    private fun reach(file: StepFile, from: IntArray, seen: Ids) {
        val waiting = Waiting(from)
        val put = StepEntity.Referred(waiting::put)
        while (waiting.isNotEmpty()) {
            val id = waiting.take()
            if (!seen.add(id)) continue
            val entity = file.entities[id] ?: throw StepException("#$id is referred to but not in the file")
            entity.eachReference(put)
        }
    }

    /** The instance [style] colours. */
    private fun styledItem(style: StepEntity): Int? = StepStyles.attributesOf(style).getOrNull(ITEM)?.let(::referenceOf)

    private fun referenceOf(value: StepValue): Int? = (value as? StepValue.Reference)?.id

    /** The product definition the assembly usage [use] uses, as the instance it is; empty where [use] is none. */
    private fun productUsed(file: StepFile, use: Int): String =
        file.entities[use]?.records?.get("NEXT_ASSEMBLY_USAGE_OCCURRENCE")?.getOrNull(USED)?.let(::referenceOf)?.let { "#$it" }.orEmpty()

    private fun unique(name: String, taken: MutableSet<String>): String =
        generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name $it" }.first { taken.add(it) }

    private const val REPRESENTATION = "ADVANCED_BREP_SHAPE_REPRESENTATION"

    /** A styled item's item, after its name and its styles. */
    private const val ITEM = 2

    /** An assembly usage's used definition, after its id, name, description and the assembly's definition. */
    private const val USED = 4
}

/**
 * Instance numbers, each once, held as numbers: a solid's own file gathers every instance it is made of, tens of
 * thousands for a cast part, and a set of boxed numbers made one object for each and a table entry besides.
 */
private class Ids {
    private var slots = IntArray(FIRST_ROOM) { NONE }
    private var size = 0

    /** Adds [id]: false where it was held already. */
    fun add(id: Int): Boolean {
        if ((size + 1) * LOAD_DENOMINATOR > slots.size * LOAD_NUMERATOR) grow()
        return put(slots, id).also { if (it) size++ }
    }

    operator fun contains(id: Int): Boolean {
        var at = slotOf(id, slots.size)
        while (true) {
            val held = slots[at]
            if (held == NONE) return false
            if (held == id) return true
            at = (at + 1) and (slots.size - 1)
        }
    }

    /** Invokes [each] for every number held, unboxed. */
    fun forEach(each: StepEntity.Referred) {
        for (slot in slots) if (slot != NONE) each.put(slot)
    }

    /** Every number held, lowest first. */
    fun sorted(): IntArray {
        val out = IntArray(size)
        var next = 0
        slots.forEach { if (it != NONE) out[next++] = it }
        return out.also { it.sort() }
    }

    private fun grow() {
        val larger = IntArray(slots.size * 2) { NONE }
        slots.forEach { if (it != NONE) put(larger, it) }
        slots = larger
    }

    private fun put(into: IntArray, id: Int): Boolean {
        var at = slotOf(id, into.size)
        while (true) {
            val held = into[at]
            if (held == id) return false
            if (held == NONE) {
                into[at] = id
                return true
            }
            at = (at + 1) and (into.size - 1)
        }
    }

    /** The slot [id] is looked for from in a table of [room] slots, a power of two: the top bits of its product with [SPREAD]. */
    private fun slotOf(id: Int, room: Int): Int = (id * SPREAD) ushr (room.countLeadingZeroBits() + 1)

    private companion object {
        // No instance is numbered below nothing.
        const val NONE = -1
        const val FIRST_ROOM = 256

        // Held no more than half full, so a number is found within a few slots.
        const val LOAD_NUMERATOR = 1
        const val LOAD_DENOMINATOR = 2

        // An odd multiplier that spreads numbers written one after another over the table (Fibonacci hashing).
        const val SPREAD = -0x61c88647
    }
}

/** Instance numbers waiting to be followed, the last put the first taken. */
private class Waiting(from: IntArray) {
    private var held = from.copyOf(maxOf(from.size, FIRST_ROOM))
    private var size = from.size

    fun isNotEmpty(): Boolean = size > 0

    /** The number put last, taken off. */
    fun take(): Int = held[--size]

    fun put(id: Int) {
        if (size == held.size) held = held.copyOf(size * 2)
        held[size++] = id
    }

    private companion object {
        const val FIRST_ROOM = 64
    }
}

/**
 * The files [StepSplit] wrote, kept read until each use of them has been read ([StepImport]): a solid's own file is
 * made of instances already parsed, and parsing it again cost as much as parsing the whole file over. Each is kept for
 * as many reads as it has uses, and no more than [LIMIT] are kept, the oldest given up first. A file not kept is parsed.
 */
@OptIn(ExperimentalAtomicApi::class)
internal object SplitFiles {
    private class Kept(val file: StepFile, val reads: Int)

    private val kept = AtomicReference(emptyMap<String, Kept>())

    fun keep(file: StepFile, reads: Int) {
        if (reads > 0) update { it + (file.text to Kept(file, reads)) }
    }

    /** Keeps the files of [readers]'s keys for as many reads as each is counted, and gives up those counted none. */
    fun readBy(readers: Map<String, Int>) = update { all ->
        readers.entries.fold(all) { kept, (text, reads) ->
            val one = kept[text] ?: return@fold kept
            if (reads > 0) kept + (text to Kept(one.file, reads)) else kept - text
        }
    }

    /** The file [text] was written as, if it is kept, counting no read of it. */
    fun peek(text: String): StepFile? = kept.load()[text]?.file

    /** The file [text] was written as, if it is kept, counting one read of it. */
    fun take(text: String): StepFile? {
        var found: StepFile? = null
        update { all ->
            val one = all[text]
            found = one?.file
            when {
                one == null -> all
                one.reads <= 1 -> all - text
                else -> all + (text to Kept(one.file, one.reads - 1))
            }
        }
        return found
    }

    private fun update(change: (Map<String, Kept>) -> Map<String, Kept>) {
        while (true) {
            val before = kept.load()
            val after = change(before).let { if (it.size > LIMIT) it - it.keys.first() else it }
            if (kept.compareAndSet(before, after)) return
        }
    }

    /** The most files kept: an assembly's solids, many times over. */
    private const val LIMIT = 256
}

/** [this] motion as twelve numbers: each row of its matrix followed by that row's move. */
fun Transform.numbers(): List<Double> = listOf(row0, row1, row2).zip(listOf(translation.x, translation.y, translation.z)) { row, move ->
    listOf(row.x, row.y, row.z, move)
}.flatten()

/** The motion twelve [numbers] give, as [Transform.numbers] writes it. */
fun motionOf(numbers: List<Double>): Transform {
    require(numbers.size == MOTION_NUMBERS) { "a motion is $MOTION_NUMBERS numbers, not ${numbers.size}" }
    val (x, y, z) = numbers.chunked(ROW)
    return Transform(Vec3(x[0], x[1], x[2]), Vec3(y[0], y[1], y[2]), Vec3(z[0], z[1], z[2]), Vec3(x.last(), y.last(), z.last()))
}

private const val ROW = 4
private const val MOTION_NUMBERS = 12
