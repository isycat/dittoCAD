package dittocad.model.exchange

import dittocad.exchange.step.AssemblyUse
import dittocad.exchange.step.SolidUse
import dittocad.exchange.step.numbers
import dittocad.kernel.math.Transform
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartLink
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.followingInstances
import dittocad.model.evaluation.linkOf

/**
 * A STEP or another app assembly opened as another app open one (owner, 2026-11-16): each
 * sub-assembly an assembly, nested as the file nests it; each product a part of its own in the assembly that uses it,
 * its solids standing where the file puts them; each further use of a product a linked instance of its first, placed
 * where the file places it, so an edit of any is an edit of all. Nothing becomes a composite element. Null for a file
 * of one product, which opens as one part. Each further use of a sub-assembly is a linked instance of its first, as
 * the file holds one product used again.
 */
fun assemblyOf(uses: List<SolidUse>, file: String): Document? {
    val occurrences = uses.groupBy { it.occurrence }.values.toList()
    if (occurrences.size < 2) return null
    val repeats = Repeats(uses)
    // What a linked instance of a sub-assembly holds is made by the link, from its source's.
    val own = uses.filter { repeats.instanceOver(it) == null }
    val (withAssemblies, assemblies) = own.fold(Document(parts = emptyList(), nextPart = 1) to emptyMap<String, AssemblyId>()) {
            (document, ids),
            use,
        ->
        nested(document, ids, use.within)
    }
    val names = LinkedHashSet<String>()
    val products = own.groupBy { it.occurrence }.values.groupBy { occurrence ->
        occurrence.map { it.solid }.sorted() to occurrence.first().material
    }.values
    val made = products.fold(withAssemblies) { document, product ->
        product(document, product, file, names) { occurrence -> holderOf(occurrence, assemblies) }
    }
    return repeats.instances.fold(made to assemblies) { (document, ids), instance -> repeats.linked(document, ids, instance) }
        .first.followingInstances()
}

/** [document] and [ids] with an assembly for each of [within] that has none yet, nested as the file nests them. */
private fun nested(document: Document, ids: Map<String, AssemblyId>, within: List<AssemblyUse>): Pair<Document, Map<String, AssemblyId>> =
    within.fold(Triple(document, ids, null as AssemblyId?)) { (made, known, parent), at ->
        known[at.key]?.let { return@fold Triple(made, known, it) }
        val (next, id) = made.addingAssembly(at.name, parent)
        Triple(next, known + (at.key to id), id)
    }.let { (made, known, _) -> made to known }

/**
 * The uses of sub-assemblies a file uses more than once: the first use of each a sub-assembly of its own, each further
 * one a linked instance of it, placed where the file places it, as a part used again is a linked instance of the first
 * ([product]). A use inside an instance is the instance's, made by the link.
 */
private class Repeats(private val uses: List<SolidUse>) {
    /** Each use of an assembly, by its key, with the uses of those around it. */
    private val chains: Map<String, List<AssemblyUse>> = LinkedHashMap<String, List<AssemblyUse>>().also { chains ->
        uses.forEach { use -> use.within.indices.forEach { at -> chains.getOrPut(use.within[at].key) { use.within.take(at + 1) } } }
    }

    /** Each use of a solid, by where it stands and which solid it is. */
    private val byPlace: Map<Pair<String, Int>, SolidUse> = uses.associateBy { it.occurrence to it.solid }

    /** The first use of the same product, by the key of each further use. */
    private val sources: Map<String, String> = LinkedHashMap<String, String>().also { sources ->
        val first = LinkedHashMap<String, String>()
        chains.entries.sortedBy { it.value.size }.forEach { (key, chain) ->
            val product = chain.last().product
            val inside = chain.dropLast(1).any { it.key in sources }
            // A further use is an instance only where how it moves its first can be read off a solid both hold.
            val earlier = first[product]
            when {
                product.isEmpty() || inside -> Unit
                earlier == null -> first[product] = key
                motionOf(key, earlier) != null -> sources[key] = earlier
            }
        }
    }

    /** The keys of the further uses, outermost first. */
    val instances: List<String> = sources.keys.sortedBy { chains.getValue(it).size }

    /** The further use [use] stands in, if any. */
    fun instanceOver(use: SolidUse): String? = use.within.firstOrNull { it.key in sources }?.key

    /** [document] and [ids] with the further use [key] a linked instance of its first, standing where the file places it. */
    fun linked(document: Document, ids: Map<String, AssemblyId>, key: String): Pair<Document, Map<String, AssemblyId>> {
        val chain = chains.getValue(key)
        val first = sources.getValue(key)
        val (around, known) = nested(document, ids, chains.getValue(first)).let { (made, known) -> nested(made, known, chain.dropLast(1)) }
        val source = known.getValue(first)
        val motion = checkNotNull(motionOf(key, first))
        val (added, id) = around.addingAssembly(chain.last().name, chain.dropLast(1).lastOrNull()?.let { known.getValue(it.key) })
        val linkedTo = added.copy(assemblies = added.assemblies.map { if (it.id == id) it.copy(link = linkOf(source, motion)) else it })
        return linkedTo to (known + (key to id))
    }

    /** How the further use [key] moves what its first holds: a solid of it where it stands, from where the first's stands. */
    private fun motionOf(key: String, first: String): Transform? = uses.firstNotNullOfOrNull { use ->
        // The solids of a product that holds solids beside its uses stand at its own key.
        val within = use.occurrence.takeIf { it == key || it.startsWith("$key/") }?.removePrefix(key) ?: return@firstNotNullOfOrNull null
        byPlace[first + within to use.solid]?.let { use.placing after it.placing.inverse() }
    }
}

/**
 * The assembly the part of [occurrence] goes in: the assembly of its own name and place where it is one too, as an F3D component holds bodies beside components; else the innermost it stands in; null at the document's own level.
 */
private fun holderOf(occurrence: List<SolidUse>, assemblies: Map<String, AssemblyId>): AssemblyId? =
    assemblies[occurrence.first().occurrence] ?: occurrence.first().within.lastOrNull()?.let { assemblies[it.key] }

/**
 * [document] with the uses of one product, [occurrences]: the first imported from [file] as a part of its own, each other
 * a linked instance of it, or imported again where the file mirrors it, which an instance cannot be.
 */
private fun product(
    document: Document,
    occurrences: List<List<SolidUse>>,
    file: String,
    names: MutableSet<String>,
    holder: (List<SolidUse>) -> AssemblyId?,
): Document {
    val first = occurrences.first()
    val (made, source) = imported(document, first, file, unique(productName(first), names), holder(first))
    return occurrences.drop(1).fold(made) { next, occurrence ->
        val motion = occurrence.first().let { use -> use.placing after first.first { it.solid == use.solid }.placing.inverse() }
        val name = unique(productName(occurrence), names)
        if (motion.reflects || first.first().placing.reflects) {
            imported(next, occurrence, file, name, holder(occurrence)).first
        } else {
            val (added, id) = next.addingPart(name, holder(occurrence))
            added.updatingPart(id) { it.copy(link = PartLink(source)) }.let { linked ->
                // The instance stands where the file puts its product, as the part it links to does.
                linked.copy(places = linked.places + Joining.placeOf(id, occurrence.first().placing))
            }
        }
    }
}

/**
 * [document] with a part named [name] in [assembly], of each of [occurrence]'s solids imported from [file]; and its id.
 * The part stands where the file places its product, its solids in the product's own coordinates, so its origin is the
 * product's as the file writes it. A product the file mirrors into place, which a part's place cannot hold, stands at the
 * assembly's origin, its solids carried where the file puts them.
 */
private fun imported(
    document: Document,
    occurrence: List<SolidUse>,
    file: String,
    name: String,
    assembly: AssemblyId?,
): Pair<Document, PartId> {
    val (added, id) = document.addingPart(name, assembly)
    val place = occurrence.first().placing.takeUnless { it.reflects } ?: Transform.IDENTITY
    val within = place.inverse()
    val made = added.updatingPart(id) { part ->
        occurrence.fold(part.withMaterialOf(occurrence)) { into, use ->
            val own = if (place == Transform.IDENTITY) use.placing else within after use.placing
            into.adding(use.name, ImportedFeature(file, use.packed, own.numbers())).first
        }
    }
    return (if (place == Transform.IDENTITY) made else made.copy(places = made.places + Joining.placeOf(id, place))) to id
}

/** The name of the product used in [occurrence]: its solid's, where it holds one, or else the use's. */
private fun productName(occurrence: List<SolidUse>): String =
    occurrence.singleOrNull()?.name ?: occurrence.first().within.lastOrNull()?.name ?: occurrence.first().name

/** [name], or it numbered from 2 when [taken] has it; taken from then on. */
private fun unique(name: String, taken: MutableSet<String>): String =
    if (taken.add(name)) name else generateSequence(2) { it + 1 }.map { "$name $it" }.first { taken.add(it) }
