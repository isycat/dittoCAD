package dittocad.ui

import dittocad.ui.l10n.Strings

/**
 * The other names a command is found by in the palette and in Shortcuts, as the trade calls it,
 * where its own title says it another way: "push pull" finds Move face, "horizontal" finds Level, "array" finds
 * Pattern (the brief: every command findable). A query typed whole within one finds it, below titles that match.
 */
val Command.keywords: List<String>
    get() {
        val words = WORDS[id] ?: return emptyList()
        // English words stay findable in every language, as the trade's own terms are.
        return (words(Language.English.strings()) + SEPARATOR + words(Language.spoken)).split(SEPARATOR).distinct()
    }

private const val SEPARATOR = " | "

private val WORDS: Map<String, (Strings) -> String> = mapOf(
    "document.import-image" to { it.wordsDocumentImportImage() },
    ImageCommands.SCALE_BY_DIMENSION to { it.wordsImageScaleByDimension() },
    "feature.turn-face" to { it.wordsFeatureTurnFace() },
    "feature.cut" to { it.wordsFeatureCut() },
    "feature.cut-with-face" to { it.wordsFeatureCutWithFace() },
    "feature.shell" to { it.wordsFeatureShell() },
    "feature.draft" to { it.wordsFeatureDraft() },
    "feature.fillet" to { it.wordsFeatureFillet() },
    "feature.chamfer" to { it.wordsFeatureChamfer() },
    "feature.pattern" to { it.wordsFeaturePattern() },
    "feature.mirror" to { it.wordsFeatureMirror() },
    "part.pattern" to { it.wordsPartPattern() },
    "part.mirror" to { it.wordsPartMirror() },
    "element.instance" to { it.wordsElementInstance() },
    "element.make-independent" to { it.wordsElementMakeIndependent() },
    "feature.move" to { it.wordsFeatureMove() },
    "feature.rotate" to { it.wordsFeatureRotate() },
    "feature.scale" to { it.wordsFeatureScale() },
    "feature.separate" to { it.wordsFeatureSeparate() },
    "feature.clone-for-each" to { it.wordsFeatureCloneForEach() },
    "feature.suppress" to { it.wordsFeatureSuppress() },
    "constraint.coincident" to { it.wordsConstraintCoincident() },
    "constraint.parallel" to { it.wordsConstraintParallel() },
    "constraint.distance" to { it.wordsConstraintDistance() },
    "constraint.concentric" to { it.wordsConstraintConcentric() },
    "constraint.tangent" to { it.wordsConstraintTangent() },
    "joint.make" to { it.wordsJointMake() },
    "create.box" to { it.wordsCreateBox() },
    "create.cylinder" to { it.wordsCreateCylinder() },
    "create.prism" to { it.wordsCreatePrism() },
    "create.sphere" to { it.wordsCreateSphere() },
    "create.cut-box" to { it.wordsCreateCutBox() },
    "create.plane" to { it.wordsCreatePlane() },
    "create.line" to { it.wordsCreateLine() },
    "create.point" to { it.wordsCreatePoint() },
    "create.point-at-corner" to { it.wordsCreatePointAtCorner() },
    "create.point-at-centre" to { it.wordsCreatePointAtCentre() },
    "create.line-from-cylinder" to { it.wordsCreateLineFromCylinder() },
    "create.plane-midway" to { it.wordsCreatePlaneMidway() },
    "element.unlink" to { it.wordsElementUnlink() },
    "element.relink" to { it.wordsElementRelink() },
    "element.group" to { it.wordsElementGroup() },
    "element.convert" to { it.wordsElementConvert() },
    "element.lock" to { it.wordsElementLock() },
    "edit.delete" to { it.wordsEditDelete() },
    "edit.duplicate" to { it.wordsEditDuplicate() },
    "edit.paste" to { it.wordsEditPaste() },
    "edit.paste-as-copy" to { it.wordsEditPasteAsCopy() },
    "document.export" to { it.wordsDocumentExport() },
    "document.open" to { it.wordsDocumentOpen() },
    "app.settings" to { it.wordsAppSettings() },
    "app.report-bug" to { it.wordsAppReportBug() },
    "view.frame-all" to { it.wordsViewFrameAll() },
    "view.frame-selection" to { it.wordsViewFrameSelection() },
    "view.show-all" to { it.wordsViewShowAll() },
    "selection.hide" to { it.wordsSelectionHide() },
    "selection.isolate" to { it.wordsSelectionIsolate() },
    "selection.feature" to { it.wordsSelectionFeature() },
    "selection.previous" to { it.wordsSelectionPrevious() },
    "selection.next" to { it.wordsSelectionNext() },
    "selection.clear" to { it.wordsSelectionClear() },
    "view.isometric" to { it.wordsViewIsometric() },
    "sketch.extrude" to { it.wordsSketchExtrude() },
    "sketch.cut" to { it.wordsSketchCut() },
    "sketch.revolve" to { it.wordsSketchRevolve() },
    "sketch.sweep" to { it.wordsSketchSweep() },
    "sketch.loft" to { it.wordsSketchLoft() },
    "sketch.construction" to { it.wordsSketchConstruction() },
    "sketch.offset" to { it.wordsSketchOffset() },
    "sketch.unlink-curves" to { it.wordsSketchUnlinkCurves() },
    "sketch.equation-curve" to { it.wordsSketchEquationCurve() },
    "sketch.finish" to { it.wordsSketchFinish() },
    "sketch.new" to { it.wordsSketchNew() },
    "sketch.tool.use_edge" to { it.wordsSketchToolUseEdge() },
    "sketch.tool.slot" to { it.wordsSketchToolSlot() },
    "sketch.tool.text" to { it.wordsSketchToolText() },
    "sketch.tool.trim" to { it.wordsSketchToolTrim() },
    "sketch.tool.extend" to { it.wordsSketchToolExtend() },
    "sketch.tool.centre_rectangle" to { it.wordsSketchToolCentreRectangle() },
    "sketch.constrain.horizontal" to { it.wordsSketchConstrainHorizontal() },
    "sketch.constrain.vertical" to { it.wordsSketchConstrainVertical() },
    "sketch.constrain.collinear" to { it.wordsSketchConstrainCollinear() },
    "sketch.constrain.symmetric" to { it.wordsSketchConstrainSymmetric() },
    "sketch.constrain.tangent" to { it.wordsSketchConstrainTangent() },
    "sketch.constrain.on_curve" to { it.wordsSketchConstrainOnCurve() },
    "sketch.constrain.midpoint" to { it.wordsSketchConstrainMidpoint() },
    "sketch.constrain.fixed" to { it.wordsSketchConstrainFixed() },
    "sketch.constrain.dimension" to { it.wordsSketchConstrainDimension() },
    "sketch.constrain.equal" to { it.wordsSketchConstrainEqual() },
    "sketch.linear-pattern" to { it.wordsSketchLinearPattern() },
    "sketch.circular-pattern" to { it.wordsSketchCircularPattern() },
    "sketch.mirror" to { it.wordsSketchMirror() },
    "tool.apply" to { it.wordsToolApply() },
    "tool.cancel" to { it.wordsToolCancel() },
)

/**
 * [title] as the palette and Shortcuts list this command: with what it acts on beside it where another command of its
 * menu has the same name, so the two rows tell apart ("Cut (volumes)", "Cut (sketch)").
 */
fun Command.listed(title: String = this.title): String = QUALIFIERS[id]?.let { "$title ($it)" } ?: title

private val QUALIFIERS = mapOf("feature.cut" to "volumes", "sketch.cut" to "sketch")

/** The command ids [WORDS] names: each must be a command, so a renamed id fails CommandWordsTest. */
internal val wordedCommands: Set<String> get() = WORDS.keys
