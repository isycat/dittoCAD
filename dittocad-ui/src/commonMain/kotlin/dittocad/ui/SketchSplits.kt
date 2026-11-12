package dittocad.ui

import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.diagnostics.Outcome
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SweepFeature
import dittocad.model.document.splittingByRegions
import dittocad.model.evaluation.SolvedSketch

/**
 * The regions of [solved] a sweep of [picked] (all where null) sweeps, in the groups they make: regions that share an
 * edge, an island in a hole among them, are one group, swept as one volume; a group sharing none with another is a
 * volume of its own.
 */
internal fun regionGroups(solved: SolvedSketch, picked: List<String>?): List<List<String>> {
    val regions = (solved.regions as? Outcome.Done)?.value.orEmpty().filter { picked == null || it.name in picked }
    val edges = regions.map { region -> (listOf(region.profile.outer) + region.profile.holes).flatMap(::edgesOf).toSet() }
    val roots = regions.indices.fold(regions.indices.toList()) { roots, i ->
        (0 until i).filter { j -> edges[i].any { it in edges[j] } }.fold(roots) { joined, j ->
            val (a, b) = rootOf(joined, i) to rootOf(joined, j)
            joined.mapIndexed { k, root -> if (root == b) a else root }
        }
    }
    return regions.indices.groupBy { rootOf(roots, it) }.values.map { group -> group.map { regions[it].name } }
}

private tailrec fun rootOf(roots: List<Int>, i: Int): Int = if (roots[i] == i) i else rootOf(roots, roots[i])

/** The edges of [loop], each the same whichever way it is run: a piece by its ends (and centre), a circle by itself. */
private fun edgesOf(loop: ProfileLoop): List<Any> = when (loop) {
    is ProfileLoop.Round -> listOf(loop.centre to loop.radius)
    is ProfileLoop.Path -> (listOf(loop.start) + loop.segments.map { it.end }).zip(loop.segments) { from, segment ->
        val ends = setOf(from, segment.end)
        if (segment is Segment.ArcTo) ends to segment.centre else ends
    }
}

/** The sketch [definition] sweeps and the regions it names, where it sweeps a sketch's regions. */
private fun sweptOf(definition: FeatureDefinition): ProfileDefinition.Sketched? = when (definition) {
    is ExtrudeFeature -> definition.profile as? ProfileDefinition.Sketched
    is RevolveFeature -> definition.profile as? ProfileDefinition.Sketched
    is SweepFeature -> definition.profile as? ProfileDefinition.Sketched
    else -> null
}

/**
 * The groups of regions sweep [feature] sweeps, where it sweeps a sketch's regions of more than one group.
 */
fun Session.regionGroupsOf(feature: FeatureId): List<List<String>>? {
    val made = part.featureOrNull(feature) ?: return null
    val swept = sweptOf(made.definition) ?: return null
    val solved = evaluation.sketches[swept.sketch] ?: return null
    return regionGroups(solved, swept.regions).takeIf { it.size > 1 }
}

/**
 * Splits sweep [feature] of a sketch's regions apart from each other into one sweep per group of regions that share
 * edges, side by side in a composed element named as it was (owner report 316), as one change, and selects the element.
 */
fun Session.splitByRegions(feature: FeatureId) {
    val (next, element) = splitByRegions(part, feature) ?: return
    change(next)
    view.select(Selection.Element(element))
}

/** [part] with sweep [feature] split into one per group of its regions, as [Session.splitByRegions] does; null where it sweeps one group. */
internal fun Session.splitByRegions(part: Part, feature: FeatureId): Pair<Part, ElementId>? {
    val swept = part.featureOrNull(feature)?.definition?.let(::sweptOf) ?: return null
    val solved = evaluation.sketches[swept.sketch] ?: return null
    val order = (solved.regions as? Outcome.Done)?.value.orEmpty().map { it.name }.filter { swept.regions?.contains(it) ?: true }
    return part.splittingByRegions(feature, order, regionGroups(solved, swept.regions))
}
