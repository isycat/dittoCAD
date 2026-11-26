package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.AssemblyCopy
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.document.PartPattern
import dittocad.model.document.PartPlace
import dittocad.model.document.PatternCopy
import dittocad.model.document.PatternWay
import dittocad.model.document.placing

/** The pattern assembly [assembly] is a copy in, where it is one. */
fun Document.patternHoldingAssembly(assembly: AssemblyId): PartPattern? =
    patterns.firstOrNull { pattern -> pattern.assemblyCopies.any { it.assembly == assembly } }

/** The pattern [part] is a copy in, where it is one. */
fun Document.patternHolding(part: PartId): PartPattern? = patterns.firstOrNull { pattern -> pattern.copies.any { it.part == part } }

/**
 * The document with [sources] and [assemblies] repeated as [way] says, a pattern named [name]: a linked instance of each
 * source at each step after the first, placed from the source's place, beside it in its assembly.
 */
fun Document.patterningParts(sources: List<PartId>, name: String, way: PatternWay, assemblies: List<AssemblyId> = emptyList()): Document =
    copy(patterns = patterns + PartPattern(name, sources, way, assemblies = assemblies)).followingPatterns()

/** The document with pattern [name] repeating as [way] says: copies added or taken away to its count, and placed. */
fun Document.settingPatternWay(name: String, way: PatternWay): Document =
    copy(patterns = patterns.map { if (it.name == name) it.copy(way = way) else it }).followingPatterns()

/** The document without pattern [name], its copies left as linked instances where they stand. */
fun Document.dissolvingPattern(name: String): Document = copy(patterns = patterns.filterNot { it.name == name })

/**
 * The document with each pattern's copies as its count says, each step's copy of each source there, made where missing
 * and taken away past the count, and every copy placed from its source.
 */
fun Document.followingPatterns(): Document =
    patterns.fold(this) { document, pattern -> document.followingParts(pattern.name).followingAssemblies(pattern.name) }
        .placingPatterns()
        .followingInstances()

/** The steps after the first that [pattern] repeats its sources at. */
private fun stepsOf(pattern: PartPattern) = 1 until pattern.way.count.coerceAtLeast(1)

/** The document with pattern [name]'s copies of parts as its count says. */
private fun Document.followingParts(name: String): Document {
    val pattern = patterns.first { it.name == name }
    val steps = stepsOf(pattern)
    val trimmed = pattern.copies.filter { it.step !in steps }.fold(this) { at, copy -> at.removingPart(copy.part) }
    val kept = trimmed.patterns.first { it.name == name }.copies
    val (made, copies) = steps.flatMap { step -> pattern.sources.map { step to it } }
        .filter { (step, source) -> kept.none { it.step == step && it.source == source } }
        .fold(trimmed to kept) { (at, copies), (step, source) ->
            val (next, id) = at.instancingPart(source, "${at.part(source).name} ${step + 1}", Transform.IDENTITY)
            // A mirror's copy is its source's mirror image.
            val mirrored = pattern.way is PatternWay.Mirror
            val imaged = if (mirrored) {
                next.updatingPart(id) {
                    it.copy(link = it.link?.copy(mirrored = !checkNotNull(it.link).mirrored))
                }
            } else {
                next
            }
            imaged to copies + PatternCopy(step, source, id)
        }
    return made.withPattern(name) { it.copy(copies = copies.sortedBy { copy -> copy.step }) }
}

/** The document with pattern [name]'s copies of assemblies as its count says, each linked to its source moved by its step. */
private fun Document.followingAssemblies(name: String): Document {
    val pattern = patterns.first { it.name == name }
    if (pattern.assemblies.isEmpty() && pattern.assemblyCopies.isEmpty()) return this
    val steps = stepsOf(pattern)
    val trimmed = pattern.assemblyCopies.filter { it.step !in steps }.fold(this) { at, copy -> at.removingAssembly(copy.assembly) }
    val kept = trimmed.patterns.first {
        it.name == name
    }.assemblyCopies.filter { copy -> copy.assembly in trimmed.assembliesById }
    val (made, copies) = steps.flatMap { step -> pattern.assemblies.map { step to it } }
        .filter { (step, source) -> kept.none { it.step == step && it.source == source } }
        .fold(trimmed to kept) { (at, copies), (step, source) ->
            val (next, id) = at.instancingAssembly(source, "${at.assembly(source).name} ${step + 1}", stepOf(pattern.way, step))
            next to copies + AssemblyCopy(step, source, id)
        }
    // Each copy moved by its step, as the way says now.
    val moved = copies.associate { it.assembly to linkOf(it.source, stepOf(pattern.way, it.step)) }
    return made.copy(assemblies = made.assemblies.map { held -> moved[held.id]?.let { held.copy(link = it) } ?: held })
        .withPattern(name) { it.copy(assemblyCopies = copies.sortedBy { copy -> copy.step }) }
}

/** The document with pattern [name] changed by [change]. */
private fun Document.withPattern(name: String, change: (PartPattern) -> PartPattern): Document =
    copy(patterns = patterns.map { if (it.name == name) change(it) else it })

/** The document without the patterns whose sources are gone, and without the copies that are gone from the rest. */
fun Document.withoutGonePatterns(): Document = copy(
    patterns = patterns.filter { pattern ->
        pattern.sources.all { source -> source in partsById } &&
            pattern.assemblies.all { source -> source in assembliesById }
    }.map { pattern ->
        pattern.copy(
            copies = pattern.copies.filter { copy -> copy.part in partsById },
            assemblyCopies = pattern.assemblyCopies.filter { copy -> copy.assembly in assembliesById },
        )
    },
)

/** The document with every pattern's copies placed from their sources' places, as their steps say. */
fun Document.placingPatterns(): Document = placing(patternPlaces { Joining.placementOf(this, it) })

/** Every pattern copy's place, as its step says, from its source standing where [sourceAt] puts it. */
internal fun Document.patternPlaces(sourceAt: (PartId) -> Transform): List<PartPlace> {
    if (patterns.isEmpty()) return emptyList()
    val moved = patterns.flatMap { pattern ->
        pattern.copies.filter { copy -> copy.part in partsById && copy.source in partsById }.map { copy ->
            copy.part to placedFrom(pattern.way, copy.step, sourceAt(copy.source))
        }
    }.toMap()
    return moved.map { (part, at) -> Joining.placeOf(part, at) }
}

/**
 * Where a copy at [step] of [way] stands, its source standing at [source]. A mirror's copy, made reflected in its own
 * Y and Z plane, stands where that reflection undone, the source's place and the mirror's plane take it: moved and
 * turned only, as a part's place is.
 */
private fun placedFrom(way: PatternWay, step: Int, source: Transform): Transform =
    if (way is PatternWay.Mirror) stepOf(way, step) after source after MIRROR_IMAGE else stepOf(way, step) after source

/** Where [way] takes its sources at [step]. */
fun stepOf(way: PatternWay, step: Int): Transform = when (way) {
    is PatternWay.Row -> Transform.translation(vectorOf(way.direction).normalized() * (sizeOf(way.spacing) * step))
    is PatternWay.Round -> Transform.rotation(vectorOf(way.axis).normalized(), sizeOf(way.angle) * step, vectorOf(way.origin))
    is PatternWay.Mirror -> vectorOf(way.normal).normalized().let { Transform.reflection(it * sizeOf(way.at), it) }
}

private fun vectorOf(numbers: List<Double>) = Vec3(numbers[0], numbers[1], numbers[2])

/** A size written as any size is, in millimetres or radians; nothing where it says none. */
private fun sizeOf(written: String): Double =
    (evaluateExpression(written, emptyMap()) as? Checked.Accepted)?.value?.value?.takeIf { it.isFinite() } ?: 0.0
