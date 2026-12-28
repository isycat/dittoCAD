package dittocad.exchange.step

import dittocad.exchange.step.StepWriter.Companion.list
import dittocad.exchange.step.StepWriter.Companion.real
import dittocad.exchange.step.StepWriter.Companion.text

/** The material of a product, independent of the colours of its solids and faces. */
data class StepMaterial(val name: String, val densityKgPerM3: Double? = null) {
    init {
        require(name.isNotBlank()) { "A material needs a name" }
        require(densityKgPerM3 == null || (densityKgPerM3.isFinite() && densityKgPerM3 > 0)) { "A density must be finite and positive" }
    }
}

internal object StepMaterials {
    private const val MATERIAL = "material property"
    private const val NAME = "material name"
    private const val DENSITY = "density"
    private const val DENSITY_LABEL = "density of part"
    private const val DESCRIPTION = "DESCRIPTIVE_REPRESENTATION_ITEM"
    private const val MEASURE = "MEASURE_REPRESENTATION_ITEM"
    private const val PROPERTY = "PROPERTY_DEFINITION"
    private const val LINK = "PROPERTY_DEFINITION_REPRESENTATION"
    private const val REPRESENTATION = "REPRESENTATION"
    private const val DESIGNATION = "MATERIAL_DESIGNATION"
    private const val UNIT_ELEMENT = "DERIVED_UNIT_ELEMENT"
    private val NAME_LABELS = setOf(NAME, "material")
    private val PROPERTIES = NAME_LABELS + MATERIAL + DENSITY + DENSITY_LABEL

    fun write(writer: StepWriter, definition: String, context: String, material: StepMaterial) {
        fun property(label: String, item: String) {
            val description = if (label == DENSITY) DENSITY_LABEL else label
            val declared = writer.add(PROPERTY, text(MATERIAL), text(description), definition)
            val representation = writer.add(REPRESENTATION, text(label), list(listOf(item)), context)
            writer.add(LINK, declared, representation)
        }
        property(NAME, writer.add(DESCRIPTION, text(material.name), text(material.name)))
        material.densityKgPerM3?.let { density ->
            val kilogram = writer.complex("MASS_UNIT()", "NAMED_UNIT(*)", "SI_UNIT(.KILO.,.GRAM.)")
            val metre = writer.complex("LENGTH_UNIT()", "NAMED_UNIT(*)", "SI_UNIT($,.METRE.)")
            val mass = writer.add(UNIT_ELEMENT, kilogram, "1.")
            val perVolume = writer.add(UNIT_ELEMENT, metre, "-3.")
            val unit = writer.add("DERIVED_UNIT", list(listOf(mass, perVolume)))
            property(DENSITY, writer.add(MEASURE, "'density measure'", "POSITIVE_RATIO_MEASURE(${real(density)})", unit))
        }
    }

    /** Properties of a product can be written separately, in either order. */
    fun of(file: StepFile): Map<Int, StepMaterial> {
        val names = LinkedHashMap<Int, String>()
        val densities = LinkedHashMap<Int, Double>()
        file.ofType(DESIGNATION).forEach {
            val (name, product) = it.attributes(DESIGNATION)
            if (name.text().isNotBlank()) names[product.reference()] = name.text()
        }
        file.ofType(LINK).forEach { link ->
            val (property, representation) = link.attributes(LINK)
            val (kind, description, product) = file[property].records[PROPERTY] ?: return@forEach
            val labels = listOf(kind, description).map { it.text().trim().lowercase() }
            if (labels.none { it in PROPERTIES }) return@forEach
            val (label, items) = file[representation].records[REPRESENTATION] ?: return@forEach
            val id = product.reference()
            val titles = labels + label.text().trim().lowercase()
            val values = items.items().map { file[it] }
            if (titles.any { it in NAME_LABELS }) {
                values.firstNotNullOfOrNull(::materialName)?.let { names[id] = it }
            }
            if (DENSITY in titles || DENSITY_LABEL in titles) {
                values.firstNotNullOfOrNull { file.density(it) }?.let { densities[id] = it }
            }
        }
        return names.mapValues { (id, name) -> StepMaterial(name, densities[id]) }
    }

    private fun materialName(item: StepEntity): String? {
        val (name, description) = item.records[DESCRIPTION] ?: return null
        val label = name.text()
        val described = label.isBlank() || (label.trim().lowercase() in NAME_LABELS && description.text().isNotBlank())
        return (if (described) description.text() else label).takeIf { it.isNotBlank() }
    }

    private fun StepFile.density(item: StepEntity): Double? {
        val (amount, unit) = item.records[MEASURE]?.drop(1)?.takeIf { it.size == 2 } ?: return null
        val factors = this[unit].records["DERIVED_UNIT"]?.singleOrNull()?.items() ?: return null
        if (factors.size != 2) return null
        val perCubicMetre = -3.0
        val byPower = factors.associate {
            val (base, power) = this[it].attributes(UNIT_ELEMENT)
            power.number() to this[base]
        }
        val grams = byPower[1.0]?.let { scale(it, "GRAM") } ?: return null
        val metres = byPower[perCubicMetre]?.let { scale(it, "METRE") } ?: return null
        val kilograms = grams / PREFIXES.getValue("KILO")
        return (amount.number() * kilograms / (metres * metres * metres)).takeIf { it.isFinite() && it > 0 }
    }

    private fun prefixOf(unit: StepEntity, dimension: String): Double? {
        val (prefix, name) = unit.attributes("SI_UNIT")
        return when {
            (name as? StepValue.Enumeration)?.value != dimension -> null
            prefix == StepValue.Unset -> 1.0
            else -> (prefix as? StepValue.Enumeration)?.let { PREFIXES[it.value] }
        }
    }

    private tailrec fun StepFile.scale(
        unit: StepEntity,
        dimension: String,
        seen: MutableSet<Int> = LinkedHashSet(),
        factor: Double = 1.0,
    ): Double? {
        if (!seen.add(unit.id)) return null
        if (unit.has("SI_UNIT")) return prefixOf(unit, dimension)?.let { factor * it }
        val conversion = unit.records["CONVERSION_BASED_UNIT"] ?: return null
        val measure = this[conversion[1]]
        val type = measure.types.firstOrNull { it.endsWith("MEASURE_WITH_UNIT") } ?: return null
        val (amount, base) = measure.attributes(type)
        return scale(this[base], dimension, seen, factor * amount.number())
    }
}
