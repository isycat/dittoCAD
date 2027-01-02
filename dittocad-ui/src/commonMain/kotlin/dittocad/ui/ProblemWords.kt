package dittocad.ui

import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Problem

/** A sweep of a sketch with no good loop already reports its first problem. */
internal fun Session.shownProblems(): List<Problem> {
    val failed = failedProblems()
    val marks = evaluation.regionProblems
    if (marks.isEmpty()) return failed
    if (failed.isEmpty()) return marks
    val reported = failed.mapTo(HashSet()) { it.copy(feature = null) }
    return failed + marks.filterNot { it.copy(feature = null) in reported }
}

/** The problems evaluating the part found in [feature], paused ones apart: one that failed, or one a check of what it made found. */
internal fun Session.problemsOf(feature: FeatureId): List<Problem> = shownProblems().filter { it.feature == feature }

/** [this] in one line, as a tooltip says it: what failed, why where known, and what may help. */
internal fun Failure.said(): String = listOfNotNull(listOfNotNull(what, why).joinToString(": "), hint).joinToString(". ")
