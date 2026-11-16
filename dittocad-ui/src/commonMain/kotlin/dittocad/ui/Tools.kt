package dittocad.ui

import dittocad.model.document.FeatureId

// The tools that open, show what they will make and wait to be confirmed (docs/ux-standards.md §11): the cut and the move tool.

/** Applies the open tool, the cut or the move tool, as Enter or Apply does. */
fun Session.applyTool() = if (view.cut != null) applyCut() else applyMove()

/** Cancels the open tool, the cut or the move tool, as Escape or Cancel does. */
fun Session.cancelTool() = if (view.cut != null) cancelCut() else cancelMove()

/** What the cut tool cuts with, a plane it uses or made: shown, red, while the tool is open. */
internal fun Session.cuttingWith(): FeatureId? = view.cut?.cut
