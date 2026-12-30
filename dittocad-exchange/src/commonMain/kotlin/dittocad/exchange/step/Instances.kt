package dittocad.exchange.step

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3

/**
 * One use of a solid: where the assemblies over it place it, and the names of those uses from the outermost in, and
 * the uses themselves, by their instances' ids.
 */
internal class Instance(
    val placing: Transform,
    val path: List<String>,
    val uses: List<Int> = emptyList(),
    val material: StepMaterial? = null,
)

/**
 * Where each solid of [file] stands. A solid is an item of a representation; a representation is the shape of a product's
 * definition, or the same shape as another (a relationship without a transformation); a definition is used by assemblies,
 * each use relating its shape to the assembly's by a transformation taking a placement in the one onto a placement in the
 * other. A solid stands once for every path of uses from its definition to one no assembly uses: at the world's own
 * placement where there is none. [frame] reads a placement.
 */
internal class Instances(private val file: StepFile, private val frame: (StepEntity) -> Frame) {
    /** The representations holding each item, by the item's id. */
    private val holders: Map<Int, List<StepEntity>> = file.ofTypes(file.types.filter { it.endsWith("REPRESENTATION") }).flatMap { entity ->
        entity.records.filterKeys { it.endsWith("REPRESENTATION") }.values.filter { it.size >= ITEMS + 1 }.flatMap { attributes ->
            (attributes[ITEMS] as? StepValue.Items)?.values.orEmpty().filterIsInstance<StepValue.Reference>().map { it.id to entity }
        }
    }.groupBy({ it.first }, { it.second })

    /**
     * Representations that are the same shape, as a relationship without a transformation says: a plain one, or a shape
     * representation relationship, which some writers write simple, to say a product's shape is its solid's.
     */
    private val same: Map<Int, List<Int>> = file.ofTypes(RELATIONSHIPS)
        .filterNot { it.has("REPRESENTATION_RELATIONSHIP_WITH_TRANSFORMATION") }
        .flatMap { relation ->
            val attributes = relation.attributes(RELATIONSHIPS.first(relation::has))
            val (first, second) = attributes[REP_1].reference() to attributes[REP_2].reference()
            listOf(first to second, second to first)
        }.groupBy({ it.first }, { it.second })

    /** The definition each representation is the shape of, by the representation's id. */
    private val shapeOf: Map<Int, Int> = file.ofType("SHAPE_DEFINITION_REPRESENTATION").mapNotNull { link ->
        val (definition, representation) = link.attributes("SHAPE_DEFINITION_REPRESENTATION").let { it[0] to it[1] }
        val shape = file[definition]
        val defined = shape.attributes(shape.types.first())[DEFINITION]
        if (file[defined].has("PRODUCT_DEFINITION")) representation.reference() to defined.reference() else null
    }.toMap()

    /** The representations that are the shape of each product definition, by definition id. */
    private val repsByDefinition: Map<Int, List<Int>> by lazy {
        val grouped = LinkedHashMap<Int, MutableList<Int>>()
        shapeOf.forEach { (rep, definition) -> grouped.getOrPut(definition) { ArrayList() } += rep }
        grouped
    }

    private val sameAsCache = LinkedHashMap<Int, Set<Int>>()

    private val materials by lazy { StepMaterials.of(file) }

    /** The uses of each definition by assemblies, by the used definition's id. */
    private val usesOf = file.ofType("NEXT_ASSEMBLY_USAGE_OCCURRENCE").groupBy {
        it.attributes("NEXT_ASSEMBLY_USAGE_OCCURRENCE")[RELATED].reference()
    }

    /** The shape of each use, by the use's id: the relationship of the used shape to the assembly's. */
    private val placingOf: Map<Int, StepEntity> = file.ofType("CONTEXT_DEPENDENT_SHAPE_REPRESENTATION").mapNotNull { dependent ->
        val (relation, usage) = dependent.attributes("CONTEXT_DEPENDENT_SHAPE_REPRESENTATION").let { file[it[0]] to file[it[1]] }
        val used = usage.attributes(usage.types.first())[DEFINITION]
        used.reference() to relation
    }.toMap()

    /** Each place [solid] stands. */
    fun of(solid: StepEntity): List<Instance> {
        val definitions = representationsOf(solid.id).mapNotNull { shapeOf[it] }.distinct()
        if (definitions.isEmpty()) return listOf(Instance(Transform.IDENTITY, emptyList()))
        return definitions.flatMap { placements(it, depth = 0) }
    }

    /** The representations holding [item], and those the same shape as them. */
    private fun representationsOf(item: Int): Set<Int> {
        val seen = LinkedHashSet<Int>()
        val queue = ArrayDeque<Int>()
        holders[item].orEmpty().forEach { entity -> if (seen.add(entity.id)) queue.addLast(entity.id) }
        while (queue.isNotEmpty()) {
            same[queue.removeFirst()].orEmpty().forEach { next -> if (seen.add(next)) queue.addLast(next) }
        }
        return seen
    }

    private fun placements(definition: Int, depth: Int): List<Instance> {
        if (depth > MAX_DEPTH) throw StepException("#$definition: assemblies nest more than $MAX_DEPTH deep, or use themselves")
        val uses = usesOf[definition].orEmpty()
        val material = if (depth == 0) materials[definition] else null
        if (uses.isEmpty()) return listOf(Instance(Transform.IDENTITY, emptyList(), material = material))
        return uses.flatMap { use ->
            val attributes = use.attributes("NEXT_ASSEMBLY_USAGE_OCCURRENCE")
            val name = attributes[1].label().ifBlank { productName(definition) }.ifBlank { attributes[0].label() }.ifBlank { "#${use.id}" }
            val step = stepOf(use, definition)
            placements(attributes[RELATING].reference(), depth + 1).map { outer ->
                val placing = if (step == Transform.IDENTITY) outer.placing else outer.placing after step
                Instance(placing, outer.path + name, outer.uses + use.id, material)
            }
        }
    }

    /** What [use] of [definition] does to its shape: from the placement in the used shape onto the one in the assembly's. */
    private fun stepOf(use: StepEntity, definition: Int): Transform {
        val relation = placingOf[use.id] ?: throw StepException("#${use.id}: an assembly's use of a part says nowhere where it stands")
        val (first, second) = relation.attributes("REPRESENTATION_RELATIONSHIP").let { it[REP_1].reference() to it[REP_2].reference() }
        val operator = file[relation.attributes("REPRESENTATION_RELATIONSHIP_WITH_TRANSFORMATION")[0]]
        val (one, two) = operator.attributes("ITEM_DEFINED_TRANSFORMATION").let { file[it[ITEM_1]] to file[it[ITEM_2]] }
        // The used shape is the relationship's first by the recommended practice; some systems write it second.
        val used = sameAs(definition)
        val usedFirst = first in used || second !in used
        val (inPart, inAssembly) = if (usedFirst) one to two else two to one
        val from = frame(inPart)
        val onto = frame(inAssembly)
        return if (from == onto) Transform.IDENTITY else placing(onto) after placing(from).inverse()
    }

    /**
     * The name of the product [definition] defines, as a use is named where the file gives the use no name of its own:
     * some writers name every use "NAUO1", "NAUO2" and so on, and the part used by its product's name.
     */
    private fun productName(definition: Int): String {
        val formation = file.entities[definition]?.takeIf { it.has("PRODUCT_DEFINITION") }?.attributes("PRODUCT_DEFINITION")?.get(FORMATION)
        val product = formation?.let { file[it].attributes()[PRODUCT_OF] }?.let { file[it] }?.takeIf { it.has("PRODUCT") } ?: return ""
        return product.attributes("PRODUCT").let { it[1].label().ifBlank { it[0].label() } }
    }

    private fun sameAs(definition: Int): Set<Int> = sameAsCache.getOrPut(definition) {
        StepWork.sameAsScans++
        repsByDefinition[definition].orEmpty().flatMapTo(LinkedHashSet()) { representationsOf(it) + it }
    }

    /** The motion taking the world's own placement onto [frame]. */
    private fun placing(frame: Frame) = Transform(
        Vec3(frame.x.x, frame.y.x, frame.z.x),
        Vec3(frame.x.y, frame.y.y, frame.z.y),
        Vec3(frame.x.z, frame.y.z, frame.z.z),
        frame.origin,
    )

    private companion object {
        /** A representation's items, after its name. */
        const val ITEMS = 1

        /** A relationship's two representations, after its name and description. */
        const val REP_1 = 2
        const val REP_2 = 3

        /** What a product definition shape or a context dependent shape is of, after its name and description. */
        const val DEFINITION = 2

        /** A usage occurrence's assembly and the part it uses, after its id, name and description. */
        const val RELATING = 3
        const val RELATED = 4

        /** An item defined transformation's placements, after its name and description. */
        const val ITEM_1 = 2
        const val ITEM_2 = 3

        const val MAX_DEPTH = 64

        /** A product definition's formation, after its id and description; a formation's product, likewise. */
        const val FORMATION = 2
        const val PRODUCT_OF = 2

        /** The relationships between representations, the plain one first: in a complex instance it holds the attributes. */
        val RELATIONSHIPS = listOf("REPRESENTATION_RELATIONSHIP", "SHAPE_REPRESENTATION_RELATIONSHIP")
    }
}
