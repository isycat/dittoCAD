package dittocad.ui

/**
 * The other names a command is found by in the palette and in Shortcuts, as the trade calls it,
 * where its own title says it another way: "push pull" finds Move face, "horizontal" finds Level, "array" finds
 * Pattern (the brief: every command findable). A query typed whole within one finds it, below titles that match.
 */
val Command.keywords: List<String> get() = WORDS[id].orEmpty()

private val WORDS: Map<String, List<String>> = mapOf(
    // Volumes and their faces.
    "feature.turn-face" to listOf("Turn face", "Tilt face", "Angle face"),
    "feature.cut" to listOf("Boolean subtract", "Subtract", "Remove material", "Pocket"),
    "feature.cut-with-face" to listOf("Split body", "Split part", "Trim with face"),
    "feature.shell" to listOf("Hollow", "Thin wall"),
    "feature.draft" to listOf("Taper", "Draft angle"),
    "feature.fillet" to listOf("Round edge", "Blend", "Radius edge"),
    "feature.chamfer" to listOf("Bevel", "Champfer"),
    "feature.pattern" to listOf("Array", "Linear pattern", "Circular pattern", "Repeat", "Copies"),
    "feature.mirror" to listOf("Reflect", "Symmetry", "Flip copy"),
    "part.pattern" to listOf("Array parts", "Repeat parts"),
    "part.mirror" to listOf("Reflect parts"),
    "element.instance" to listOf("Linked copy", "Derived", "Reference copy"),
    "element.make-independent" to listOf("Unlink instance", "Break instance", "Detach", "Dissolve instance"),
    "feature.move" to listOf("Translate", "Transform", "Move body", "Push pull", "Press pull", "Offset face", "Extend face", "Move faces"),
    "feature.rotate" to listOf("Turn", "Transform", "Spin"),
    "feature.scale" to listOf("Resize", "Grow", "Shrink", "Transform", "Convert units", "Wrong units", "Inches to millimetres"),
    "feature.separate" to listOf("Split by element"),
    "feature.clone-for-each" to listOf("Copy per interaction"),
    "feature.suppress" to listOf("Disable", "Turn off"),
    "constraint.coincident" to listOf("Replace face", "Coplanar", "Flush", "Align faces"),
    "constraint.parallel" to listOf("Parallel faces", "Align"),
    "constraint.distance" to listOf("Offset faces", "Gap", "Spacing", "Dimension faces"),
    "constraint.concentric" to listOf("Coaxial", "Same axis"),
    "constraint.tangent" to listOf("Tangent faces"),
    "joint.make" to listOf("Mate", "Constraint", "Assemble", "Hinge", "Slider"),
    "create.box" to listOf("Cube", "Block", "Cuboid"),
    "create.cylinder" to listOf("Rod", "Disc", "Cylinder"),
    "create.prism" to listOf("Polygon", "Hexagon", "Prism", "Polygon extrusion"),
    "create.sphere" to listOf("Ball"),
    "create.cut-box" to listOf("Box cut", "Subtract box"),
    "create.plane" to listOf("Datum plane", "Reference plane", "Work plane"),
    "create.line" to listOf("Datum axis", "Reference axis", "Axis", "Work axis", "Ray", "Half line"),
    "create.point" to listOf("Datum point", "Reference point", "Work point"),
    "create.point-at-corner" to listOf("Point at corner"),
    "create.point-at-centre" to listOf("Point at center", "Centre point", "Center point"),
    "create.line-from-cylinder" to listOf("Axis of cylinder", "Axis of hole"),
    "create.plane-midway" to listOf("Mid plane", "Symmetry plane"),
    // Elements, links and the document.
    "element.unlink" to listOf("Break link", "Dissolve link", "Make independent"),
    "element.relink" to listOf("Restore link"),
    "element.group" to listOf("Group"),
    "element.convert" to listOf("Script", "Code"),
    "element.lock" to listOf("Freeze", "Protect"),
    "edit.delete" to listOf("Delete face", "Remove", "Erase"),
    "edit.duplicate" to listOf("Clone", "Copy and paste"),
    "edit.paste" to listOf("Paste instance", "Paste linked"),
    "edit.paste-as-copy" to listOf("Paste special", "Paste independent", "Paste unlinked"),
    "document.export" to listOf("STEP", "STL", "Save as STEP", "3MF"),
    "document.open" to listOf("Import STEP", "Load"),
    "app.settings" to listOf("Preferences", "Options", "Shortcuts", "Keybindings", "Hotkeys"),
    "app.report-bug" to listOf("Feedback", "Issue", "Problem"),
    // The view and the selection.
    "view.frame-all" to listOf("Zoom to fit", "Fit all", "Zoom all", "Zoom extents"),
    "view.frame-selection" to listOf("Zoom to selection", "Focus", "Fit selection"),
    "view.show-all" to listOf("Unhide", "Unhide all", "Show hidden"),
    "selection.hide" to listOf("Hide body", "Hide part"),
    "selection.isolate" to listOf("Isolate", "Solo", "Hide others", "Show only"),
    "selection.feature" to listOf("Select feature", "Select parent", "Go to feature"),
    "selection.previous" to listOf("Back", "Selection history"),
    "selection.next" to listOf("Forward", "Selection history"),
    "selection.clear" to listOf("Deselect", "Select none"),
    "view.command-palette" to listOf("Search", "Find command", "Quick actions"),
    "view.isometric" to listOf("Iso view", "Home view"),
    // Sketches.
    "sketch.extrude" to listOf("Pad", "Boss", "Pull", "Extrude cut"),
    "sketch.cut" to listOf("Extrude cut", "Pocket", "Cut extrude"),
    "sketch.revolve" to listOf("Lathe", "Turn", "Revolution"),
    "sketch.sweep" to listOf("Path", "Pipe"),
    "sketch.construction" to listOf("Reference geometry", "Helper line", "Toggle construction"),
    "sketch.offset" to listOf("Offset curves", "Offset entities"),
    "sketch.unlink-curves" to listOf("Break link", "Make independent"),
    "sketch.equation-curve" to listOf("Formula curve", "Parametric curve", "Function curve"),
    "sketch.finish" to listOf("Exit sketch", "Close sketch", "Done"),
    "sketch.new" to listOf("Create sketch", "Draw"),
    "sketch.tool.use_edge" to listOf("Project", "Convert entities", "Include geometry", "Use edges"),
    "sketch.tool.slot" to listOf("Obround", "Slot"),
    "sketch.tool.text" to listOf("Lettering", "Engrave text"),
    "sketch.tool.trim" to listOf("Cut curve", "Power trim"),
    "sketch.tool.extend" to listOf("Lengthen"),
    "sketch.tool.centre_rectangle" to listOf("Center rectangle"),
    "sketch.constrain.horizontal" to listOf("Horizontal"),
    "sketch.constrain.vertical" to listOf("Vertical"),
    "sketch.constrain.collinear" to listOf("Collinear"),
    "sketch.constrain.symmetric" to listOf("Symmetric", "Symmetry"),
    "sketch.constrain.tangent" to listOf("Tangent"),
    "sketch.constrain.on_curve" to listOf("Point on curve", "Pierce"),
    "sketch.constrain.midpoint" to listOf("Midpoint"),
    "sketch.constrain.fixed" to listOf("Fix", "Lock", "Anchor"),
    "sketch.constrain.dimension" to listOf("Size", "Measure", "Smart dimension"),
    "sketch.constrain.equal" to listOf("Same size", "Equal length"),
    "sketch.linear-pattern" to listOf("Array", "Repeat"),
    "sketch.circular-pattern" to listOf("Polar array", "Radial pattern"),
    "sketch.mirror" to listOf("Reflect", "Symmetry"),
    // The move tool.
    "tool.apply" to listOf("OK", "Accept", "Confirm"),
    "tool.cancel" to listOf("Discard", "Abort"),
)

/**
 * [title] as the palette and Shortcuts list this command: with what it acts on beside it where another command of its
 * menu has the same name, so the two rows tell apart ("Cut (volumes)", "Cut (sketch)").
 */
fun Command.listed(title: String = this.title): String = QUALIFIERS[id]?.let { "$title ($it)" } ?: title

private val QUALIFIERS = mapOf("feature.cut" to "volumes", "sketch.cut" to "sketch")

/** The command ids [WORDS] names: each must be a command, so a renamed id fails CommandWordsTest. */
internal val wordedCommands: Set<String> get() = WORDS.keys
