package dittocad.ui

import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Problem

/** The problems evaluating the part found in [feature], paused ones apart: one that failed, or one a check of what it made found. */
internal fun Session.problemsOf(feature: FeatureId): List<Problem> = failedProblems().filter { it.feature == feature }

/** [this] in one line, as a tooltip says it: what failed, why where known, and what may help. */
internal fun Failure.said(): String = listOfNotNull(listOfNotNull(what, why).joinToString(": "), hint).joinToString(". ")
