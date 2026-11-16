package dittocad.model.exchange

import dittocad.exchange.step.SolidUse
import dittocad.exchange.step.numbers
import dittocad.kernel.math.Transform
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.ElementLink
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.Part
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.round

/**
 * A STEP assembly opened as another app open one, which nest no parts: each product a part of its own, its
 * solids standing where the file puts them, held to the first part by a fixed joint at their origins; each further use
 * of a product an instance of its first, an element linked to it in its part, so an edit of any is an edit of all. Sub-assemblies are
 * not kept, their products standing where they put them. Null for a file of one product, which opens as one part.
 */
fun assemblyOf(uses: List<SolidUse>, file: String): Document? {
    val occurrences = uses.groupBy { it.occurrence }.values
    if (occurrences.size < 2) return null
    val products = occurrences.groupBy { occurrence -> occurrence.map { it.solid }.sorted() }.values
    val names = HashSet<String>()
    val parts = products.mapIndexed { index, product -> productPart(PartId("P${index + 1}"), product, file, names) }
    val joints = parts.drop(1).map { part ->
        Joint("${parts.first().name} holds ${part.name}", PartFace(parts.first().id, ORIGIN), PartFace(part.id, ORIGIN), JointKind.FIXED)
    }
    return Document(parts = parts, nextPart = parts.size + 1, joints = joints)
}

/** Part [id] of the uses of one product, [occurrences], read from [file]: the first imported, each other an instance of it. */
private fun productPart(id: PartId, occurrences: List<List<SolidUse>>, file: String, names: MutableSet<String>): Part {
    val first = occurrences.first()
    val name = unique(productName(first), names)
    val (holding, element) = if (occurrences.size > 1) Part(id, name).addingElement(name, joined = false) else Part(id, name) to null
    val made = imported(holding, first, file, element)
    return occurrences.drop(1).foldIndexed(made) { index, part, occurrence ->
        part.placedAgain(checkNotNull(element), first, occurrence, file, "$name ${index + 2}")
    }
}

/** The name of the product used in [occurrence]: its solid's, where it holds one, or else the use's. */
private fun productName(occurrence: List<SolidUse>): String =
    occurrence.singleOrNull()?.name ?: occurrence.first().within.lastOrNull()?.name ?: occurrence.first().name

/** [part] with each of [occurrence]'s solids imported from [file], in [element]. */
private fun imported(part: Part, occurrence: List<SolidUse>, file: String, element: ElementId?): Part = occurrence.fold(part) { into, use ->
    into.adding(use.name, ImportedFeature(file, use.step, use.placing.numbers()), element = element).first
}

/**
 * The part with [occurrence] of the product [first] placed: an instance of [element], which holds the first, an element
 * linked to it, turned and moved as the file moves the one onto the other; or imported from [file] again, where the
 * file mirrors it, which an instance cannot.
 */
private fun Part.placedAgain(element: ElementId, first: List<SolidUse>, occurrence: List<SolidUse>, file: String, name: String): Part {
    val use = occurrence.first()
    val original = first.first { it.solid == use.solid }
    val motion = use.placing after original.placing.inverse()
    if (motion.reflects) return imported(this, occurrence, file, null)
    val (x, y, z) = listOf(motion.translation.x, motion.translation.y, motion.translation.z).map { "${plain(it)} mm" }
    val (added, id) = addingElement(name)
    val link = ElementLink(element, anglesOf(motion).map { "${plain(it)} deg" })
    return added.copy(elements = added.elements.map { if (it.id == id) it.copy(origin = listOf(x, y, z), link = link) else it })
}

/** The turns about X, then Y, then Z, in degrees, that make [motion]'s turn, as an instance turns. */
internal fun anglesOf(motion: Transform): List<Double> {
    val (r0, r1, r2) = listOf(motion.row0, motion.row1, motion.row2)
    val about = if (abs(r2.x) < GIMBAL) {
        listOf(atan2(r2.y, r2.z), asin(-r2.x), atan2(r1.x, r0.x))
    } else {
        // Turned a quarter about Y, the turns about X and Z are about one axis: all of it is taken about Z.
        listOf(0.0, asin(-r2.x.coerceIn(-1.0, 1.0)), atan2(-r0.y, r1.y))
    }
    return about.map { it * DEGREES / PI }
}

/** [value] written out in full to the nanometre, or billionth of a degree, without an exponent, as an expression reads it. */
private fun plain(value: Double): String {
    val whole = round(value * BILLION).toLong()
    if (whole == 0L) return "0"
    val digits = abs(whole).toString().padStart(DIGITS + 1, '0')
    val fraction = digits.takeLast(DIGITS).trimEnd('0')
    return (if (whole < 0) "-" else "") + digits.dropLast(DIGITS) + (if (fraction.isEmpty()) "" else ".$fraction")
}

private val ORIGIN = PartFace.origin(PartId("P1")).face

private const val DEGREES = 180.0
private const val GIMBAL = 1.0 - 1e-12
private const val BILLION = 1e9
private const val DIGITS = 9

/** [name], or it numbered from 2 when [taken] has it; taken from then on. */
private fun unique(name: String, taken: MutableSet<String>): String =
    if (taken.add(name)) name else generateSequence(2) { it + 1 }.map { "$name $it" }.first { taken.add(it) }
