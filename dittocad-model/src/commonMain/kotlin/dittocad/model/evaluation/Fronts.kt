package dittocad.model.evaluation

import dittocad.exchange.step.sha256
import dittocad.kernel.construct.RegionMemory
import dittocad.model.document.ElementId
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchDefinition

/**
 * What was last made of what an element or a level holds, kept while it is asked of the same again, which is told by
 * looking at the thing itself before anything is read out of it: asked again of the same, nothing is made.
 */
internal class Kept<K : Any, V : Any> {
    private class Entry<K, V>(val of: K, val made: V)

    private val last = LinkedHashMap<Any, Entry<K, V>>()

    /** How many times it was made anew rather than kept, over this one's life. */
    var made = 0
        private set

    /** What [make] makes of [of] for [owner]: what it made last time where [of] is what it was then. */
    fun of(owner: Any, of: K, make: () -> V): V {
        last[owner]?.takeIf { it.of == of }?.let { return it.made }
        made++
        return make().also { last[owner] = Entry(of, it) }
    }

    /** Whether anything was made for [owner] and is kept. */
    operator fun contains(owner: Any): Boolean = owner in last

    /** Forgets every owner but those [kept], once they are most of what is held. */
    fun keepFor(count: Int, kept: (Any) -> Boolean) {
        if (last.size > 2 * count + SPARE) last.keys.retainAll(kept)
    }

    private companion object {
        const val SPARE = 16
    }
}

/**
 * Each sketch written out for a key, exactly: its points as the bits of their coordinates, its curves and constraints as
 * text kept while their lists are the very ones written last, the rest as it prints. Writing the sketch out whole as it
 * prints, every number as decimal text, was a tenth of a drag step on a sketch of 1,500 curves; a step moves points and
 * leaves the lists of curves and constraints as they were. Written again only where the sketch is not what was last.
 */
internal class SketchTexts {
    private class Written(val sketch: SketchDefinition, val curves: String, val constraints: String, val text: String)

    private val last = LinkedHashMap<Any, Written>()

    /** [sketch], given for [owner], written out. */
    fun of(owner: Any, sketch: SketchDefinition): String {
        val was = last[owner]
        if (was != null && was.sketch == sketch) return was.text
        val curves = was?.takeIf { it.sketch.curves === sketch.curves }?.curves
            ?: sha256(sketch.curves.toString().encodeToByteArray())
        val constraints = was?.takeIf { it.sketch.constraints === sketch.constraints }?.constraints
            ?: sha256(sketch.constraints.toString().encodeToByteArray())
        val raw = buildString(sketch.points.size * POINT_CHARS + curves.length + constraints.length) {
            sketch.points.forEach { point ->
                append(point.id.value).append(':').append(point.x.toRawBits().toString(RADIX))
                append(',').append(point.y.toRawBits().toString(RADIX)).append(';')
            }
            append('|').append(curves).append('|').append(constraints).append('|')
            append(sketch.copy(points = emptyList(), curves = emptyList(), constraints = emptyList()))
        }
        val text = sha256(raw.encodeToByteArray())
        last[owner] = Written(sketch, curves, constraints, text)
        return text
    }

    /** Forgets what owners not [kept] gave last. */
    fun keepFor(kept: (Any) -> Boolean) {
        last.keys.retainAll(kept)
    }

    private companion object {
        const val RADIX = 36
        const val POINT_CHARS = 32
    }
}

/** Fixed-size cache key under [prefix] for [content]: keeps a 64-char SHA-256 digest instead of the full text. */
internal fun digestKey(prefix: String, content: String): String = "$prefix|${sha256(content.encodeToByteArray())}"

/** The digest key written out from [parts] for [owner] under [prefix]: kept where [parts] are what they were. */
internal fun Kept<List<Any?>, String>.written(owner: Any, prefix: String, parts: List<Any?>): String =
    of(owner, parts) { digestKey(prefix, parts.joinToString("|")) }

/**
 * What a part's evaluator reads off its elements before it can look anything up, kept between evaluations: the names
 * each definition's sizes read, what each element depends on, and the cache keys of every sketch, element and level,
 * each kept with the parts it was built from. An evaluation builds a key again only where one of its parts is another,
 * so what an edit costs before anything is computed does not grow with how long every other definition is written out
 * (regression case 276): a key is the whole definition as text, and building and hashing one for each element was most of
 * what was left of an evaluation that changes nothing.
 */
internal class Fronts {
    val names = Kept<FeatureDefinition, Set<String>>()
    val sketchNames = Kept<SketchDefinition, Set<String>>()
    private val read = Kept<FeatureDefinition, List<FeatureId>>()
    val sketchKeys = Kept<List<Any?>, String>()

    /** Each sketch as its keys write it out. */
    val sketchTexts = SketchTexts()
    val stepKeys = Kept<List<Any?>, String>()
    val levelKeys = Kept<List<Any?>, String>()

    /**
     * The names, among [features], of what [feature] reads and so names in what it says, in the order of their ids: what
     * it depends on, the sketches it sweeps and the plane it runs up to. A part of its key, so a rename of one of them
     * computes it again and what it says names that one as the user now calls it.
     */
    fun namesOf(part: Part, feature: Feature): List<String?> = read.of(feature.id, feature.definition) {
        val upTo = ((feature.definition as? ExtrudeFeature)?.extent as? Extent.UpTo)?.plane
        (feature.dependencies() + feature.definition.sketchesRead + listOfNotNull(upTo)).sorted()
    }.map { part.featureOrNull(it)?.name }

    // Each sketch's meetings of curved pieces, kept for the next finding of its regions, by the sketch.
    private val regionMemories = LinkedHashMap<FeatureId, RegionMemory>()
    private var meetingsFoundByGone = 0L
    private var partsFoundByGone = 0L
    private var partsKeyedByGone = 0L

    /** Where sketch [id]'s curved pieces meet, kept from its last finding of its regions. */
    fun regionsOf(id: FeatureId): RegionMemory = regionMemories.getOrPut(id) { RegionMemory() }

    // Each sketch's parts as last solved, by the sketch.
    private val partSolves = LinkedHashMap<FeatureId, SketchPartSolves>()
    private var partsSolvedByGone = 0L

    /** Sketch [id]'s parts as last solved, for its next solve. */
    fun partSolvesOf(id: FeatureId): SketchPartSolves = partSolves.getOrPut(id) { SketchPartSolves() }

    /** How many parts of a sketch were solved rather than kept, over this one's life. */
    val partsSolved: Long get() = partSolves.values.sumOf { it.solved } + partsSolvedByGone

    /** How many meetings of a sketch's curved pieces were found rather than kept, over this one's life. */
    val meetingsFound: Long get() = regionMemories.values.sumOf { it.found } + meetingsFoundByGone

    /** How many parts of a sketch's drawing apart from the rest were cut or looked round rather than kept, over this one's life. */
    val partsFound: Long get() = regionMemories.values.sumOf { it.groupsFound } + partsFoundByGone

    /** How many parts of a sketch's drawing apart from the rest had what they are cut from written out again, over this one's life. */
    val partsKeyed: Long get() = regionMemories.values.sumOf { it.groupsKeyed } + partsKeyedByGone

    /** How many cache keys were built rather than kept, over this one's life. */
    val keysBuilt: Int get() = sketchKeys.made + stepKeys.made + levelKeys.made

    /** Forgets what [part] no longer holds, once that is most of what is kept. */
    fun keepFor(part: Part) {
        val steps = { owner: Any -> owner is FeatureId && part.featureOrNull(owner) != null }
        listOf(names, sketchNames, read, sketchKeys, stepKeys).forEach { it.keepFor(part.features.size, steps) }
        sketchTexts.keepFor(steps)
        levelKeys.keepFor(part.elements.size) { owner -> owner is ElementId && owner in part.elementsById }
        regionMemories.keys.filter { part.featureOrNull(it) == null }.forEach { gone ->
            meetingsFoundByGone += regionMemories.getValue(gone).found
            partsFoundByGone += regionMemories.getValue(gone).groupsFound
            partsKeyedByGone += regionMemories.getValue(gone).groupsKeyed
            regionMemories -= gone
        }
        partSolves.keys.filter { part.featureOrNull(it) == null }.forEach { gone ->
            partsSolvedByGone += partSolves.getValue(gone).solved
            partSolves -= gone
        }
    }
}
