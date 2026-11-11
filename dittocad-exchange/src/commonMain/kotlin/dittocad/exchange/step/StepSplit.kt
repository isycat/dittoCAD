package dittocad.exchange.step

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3

/**
 * One place a STEP file puts one of its solids: [name]d as the file names that use of it (or the solid itself, where no
 * assembly uses it), the solid alone as a STEP file of its own, [step], and the motion [placing] that puts it there.
 */
class SolidUse(val name: String, val step: String, val placing: Transform)

/**
 * A STEP file taken apart into its solids, each where the file's assemblies put it, so each can be a volume of its own.
 * A solid's own file holds the instances it is made of, copied from the file byte for byte (its faces, edges, points
 * and surfaces, its units, and the styles that colour it), and a representation naming it in its context: what it reads
 * as is what the whole file reads as, whatever the reader holds or cannot hold yet.
 */
object StepSplit {
    /** [text]'s solids, each use of each in the order the file numbers them; a file of none says what it holds instead. */
    fun of(text: String, title: String): List<SolidUse> {
        val file = StepFile.parse(text)
        val names = HashSet<String>()
        val alone = HashMap<Int, String>()
        val styles = StepStyles.stylings(file)
        val uses = usesOf(file)
        // A use names the solid when it is the only solid there; a product of several names each by the solid's own name.
        val solidsAt = uses.flatMap { (_, _, instances) -> instances.map { it.path } }.groupingBy { it }.eachCount()
        return uses.flatMap { (solid, context, instances) ->
            val step = alone.getOrPut(solid.id) { alone(file, solid, context, styles) }
            val own = solid.attributes()[0].label().ifBlank { title }
            instances.map { instance ->
                val name = instance.path.lastOrNull()?.takeIf { solidsAt.getValue(instance.path) == 1 } ?: own
                SolidUse(unique(name, names), step, instance.placing)
            }
        }
    }

    /** [solid] alone, in [context], with those of [styles] that colour it or its faces: a STEP file of its own. */
    private fun alone(file: StepFile, solid: StepEntity, context: StepEntity, styles: List<StepEntity>): String {
        val kept = closure(file, listOf(solid.id, context.id))
        val styling = styles.filter { style -> StepStyles.attributesOf(style).getOrNull(ITEM)?.let(::referenceOf) in kept }
        val all = (kept + closure(file, styling.map { it.id })).sorted()
        val next = file.entities.keys.max() + 1
        return buildString {
            appendLine("ISO-10303-21;")
            appendLine("HEADER;")
            appendLine("FILE_DESCRIPTION(('one solid of a STEP file'),'2;1');")
            appendLine("FILE_NAME('','',(''),(''),'dittoCAD','dittoCAD','');")
            appendLine("FILE_SCHEMA((${file.schemas.joinToString(",") { StepWriter.text(it) }}));")
            appendLine("ENDSEC;")
            appendLine("DATA;")
            all.forEach { appendLine(file.source(file.entities.getValue(it))) }
            appendLine("#$next=ADVANCED_BREP_SHAPE_REPRESENTATION('',(#${solid.id}),#${context.id});")
            appendLine("ENDSEC;")
            appendLine("END-ISO-10303-21;")
        }
    }

    /** [from] and every instance they refer to, through any depth. */
    private fun closure(file: StepFile, from: List<Int>): Set<Int> {
        val seen = HashSet<Int>()
        val waiting = ArrayDeque(from)
        while (waiting.isNotEmpty()) {
            val id = waiting.removeLast()
            if (!seen.add(id)) continue
            val entity = file.entities[id] ?: throw StepException("#$id is referred to but not in the file")
            entity.records.values.forEach { attributes -> attributes.forEach { references(it, waiting) } }
        }
        return seen
    }

    private fun references(value: StepValue, into: ArrayDeque<Int>) {
        when (value) {
            is StepValue.Reference -> into.addLast(value.id)
            is StepValue.Items -> value.values.forEach { references(it, into) }
            is StepValue.Typed -> references(value.value, into)
            else -> Unit
        }
    }

    private fun referenceOf(value: StepValue): Int? = (value as? StepValue.Reference)?.id

    private fun unique(name: String, taken: MutableSet<String>): String =
        generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name $it" }.first { taken.add(it) }

    /** A styled item's item, after its name and its styles. */
    private const val ITEM = 2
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
