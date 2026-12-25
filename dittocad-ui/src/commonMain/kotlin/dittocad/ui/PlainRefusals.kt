package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.Feature
import dittocad.model.evaluation.Problem

/**
 * What the kernel says of its own working, kept from the user. Where a shape cannot be worked out it says how its search
 * went: the method, its steps and distances, the surfaces and nets it works on. That is for a bug report, which keeps the
 * whole of it; a user reads what failed, and what to try.
 */
internal object PlainRefusals {
    // Words of the working out, never of the model: what a user draws and sees is named without them.
    private val WORKING = Regex(
        """Newton|its last steps|no step along|was lost|no number|finite|test ray|by a ray|splines? (curve|surface|of|is|has|with)""" +
            """|B-spline|\bknots?\b|control points?|coefficient|Delaunay|edge flips|triangles|unpaired|\bwinding\b|\brings\b""" +
            """|\bcutter's|\bballs\b|\brolling ball|\bball('s| roll| leav| corner| comes| reaches| does not| between)""" +
            """|\bcontacts?\b|\bseams?\b|\bnet\b|\bpatch\b|osculat|chord tolerance|does not close|do not close|split face""" +
            """|boundary segment|outer loop|located by its parameters|surface intersection|\boffsets? (misses|no longer|of an edge)""" +
            """|offsets? meet near|deflate|zstandard|Huffman""",
    )
    private val BETWEEN = Regex("""(: |; )""")

    /** Whether [text] says something of the kernel's own working. */
    fun ofWorking(text: String): Boolean = WORKING.containsMatchIn(text)

    /**
     * [text] as far as it speaks of the model: what comes before the first of it that is of the working out, or, where
     * that is how it starts, that the shape cannot be made; [text] itself where none of it is.
     */
    fun said(text: String): String {
        if (!ofWorking(text)) return text
        val breaks = BETWEEN.findAll(text).toList()
        val starts = listOf(0) + breaks.map { it.range.last + 1 }
        val ends = breaks.map { it.range.first } + text.length
        val first = starts.indices.first { ofWorking(text.substring(starts[it], ends[it])) || it == starts.lastIndex }
        val ofModel = if (first == 0) "" else text.substring(0, ends[first - 1])
        return if (ofModel.isBlank()) Language.spoken.thisShapeCannotBeMade() else FailureWords.said(ofModel)
    }
}

/** What may help with [problem], as [feature] met it, in the user's words: what was found to, else what usually does. */
internal fun hintFor(problem: Problem, feature: Feature?): String? {
    val found = problem.fix?.let(Units::written)?.takeUnless { PlainRefusals.ofWorking(checkNotNull(problem.fix).toString()) }
    return when {
        found != null -> found
        feature == null || !PlainRefusals.ofWorking(problem.message) -> null
        feature.definition is BlendFeature -> Language.spoken.aSmallerSizeOrFewerEdges()
        else -> Language.spoken.aSlightlyDifferentSize()
    }
}
