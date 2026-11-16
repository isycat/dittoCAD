package dittocad.ui

import dittocad.model.document.FeatureId

/** What the cut tool cuts with, a plane it uses or made: shown, red, while the tool is open. */
internal fun Session.cuttingWith(): FeatureId? = view.cut?.cut
