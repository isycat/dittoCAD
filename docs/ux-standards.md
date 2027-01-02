# dittoCAD UX standards

The rules every part of dittoCAD's interface follows, whoever builds it and whatever it does. A new tool, panel,
prompt or menu is not finished until it follows every standard here that applies to it; where it cannot, the standard
changes here first, for everything at once. A place that breaks a standard is a bug, not a special case.

Each standard is held by a test that runs it the way a person would (keys, clicks, holds) and checks what they see.
A standard marked **to build** is decided and not yet built everywhere; until it is, it is a gap, listed under
[What is still to build](#what-is-still-to-build).

The principles behind these standards are in [interface-design.md](interface-design.md) (Principles), and every word
a user reads is from [terminology.md](terminology.md). Where this document and those disagree, the reference newest
words decide, and all three are brought into line.

## 0. Object model

### Model rules

These come before everything else here. A change that breaks one is wrong, however it is tested. Each rule has a name;
a commit that adds, removes or renames a stored kind or element kind names the rule it complies with on a line of its
own, `Model: <name>`, and `tools/check-model-rules.sh` refuses the push without it.

- **Model: things.** Elements are things a person has: volumes, sketches, construction planes, lines and points,
  composite elements, and the extensions and cuts (material added or taken away), face deletes and edge deletes that
  change a volume. Every element has its own row in the hierarchy. Nothing is hidden in another row.
- **Model: operations.** Operations are things a person does: move, rotate, scale, align, link. They change attributes
  of elements. They are never elements, never rows, and never stored.
- **Model: attributes.** Things have attributes: location, rotation, scale, material. A rotation always has an axis the
  person picked (an edge, a round face's axis, a construction line, or X, Y or Z through a chosen point), never an
  implied global one. A face's location and rotation are attributes of the element the face belongs to. A face moved,
  pulled or turned that changes a size the volume already has (a plate's thickness, a wall's place) is not an element:
  it edits that attribute, adds no element, and whatever reads the face after (a fillet round its edges, a shell) follows
  it. An extension or cut is a visible element only where it is logically a separate piece: where the change has to
  fork the solid (one piece of a face a later cut split), or where the user set the boundary, as faces of a composite
  element extended past what it joins.
- **Model: links.** A dependency between attributes is a link, made the one way snapping makes it, and stored on the
  attribute it drives: a face linked to another face (parallel, concentric, tangent, at a distance, in its plane), a
  snap and a linked size are all links. There is no second system
  and no element for a dependency.
- **Model: hierarchy.** The hierarchy of elements is not a timeline or a history. Its order follows dependencies and
  priority, never the order things were done.
- **Model: non-destructive.** Everything stays editable.
- **Older files.** Until the app is launched, files of older formats need not open. When the format changes, the files
  in the repository are rewritten into the current form; no code converts older files on open.
- **Model: closed kinds.** The stored kinds and the element kinds are a closed set (`ElementKindsTest`,
  `ObjectModelTest`). Adding, removing or renaming one needs the reference explicit approval first.
- **Model: plain words.** Docs, comments, tests and commit messages state plain rules. No chat messages or quotes are
  put in git.

Every word here is the glossary's, [terminology.md](terminology.md): element, volume, solid, tool volume, operation,
instance link.

A dittoCAD document is the stuff a person made, each piece depending on others: sketches, volumes, construction
planes, lines and points. It is not a history of things done to that stuff.

- **Operations are not elements.** Move, rotate, scale, delete, edits of any kind: these are things a person *does*,
  and doing one changes the parameters of the elements it acts on. It never adds a row to the elements panel and never
  lives in the file as an element of its own.
- **What may be an element.** Something a person would point at and call *a thing*: a volume (extruded, revolved,
  swept, read from a file, declared by a script, a pattern's or mirror's copies); a sketch; a construction plane,
  line or point; a composite element. It has a shape or a place of its own that can be seen, picked and depended on.
- **A shape is a way of making a solid, never a kind.** A sphere is a solid like any volume read from a file: the
  interface still says Sphere (its name, icon, radius handle and inspector), but it is one more solid, not a kind of
  its own. Any shape added later is the same.
- **An instance is not a kind.** An instance is an element of its original's kind, with an instance link to it.
- **What must be a parameter.** Where a thing is placed, rotated or sized (its location, its rotation and the axis it
  is about, its distance), what it is made of, what it is linked to, and any change to those: these live on the element
  they belong to and are edited in its inspector. A move is the element's location changing; a face's rotation is an
  attribute of the element the face belongs to; a delete is the element going.
- **The box holds what the size is.** Text typed into a size's box, in its arrow's field or the inspector, is the
  size as written: an expression that reads a parameter follows it, and a plain value typed over
  one that did unlinks the size, the parameter left as it was, locked or not. The heads-up place says the size no
  longer follows it, so nothing drops a link silently. Dragging the size's handle is what sets a drivable parameter.
- **The set of element kinds is closed.** The kinds an element can be are pinned by `ElementKindsTest`
  (dittocad-model): exactly the kinds of 2026-11-15, which the maintainer confirmed were all fine. Adding a kind fails that
  test until the maintainer has agreed to it and it is listed here, under [Element kinds](#element-kinds), with the reason
  it is a thing.

### Checklist for every new tool

A tool is not built until each answer is right, written in its change's description:

1. **Does it add a list row?** If so, why would a user call that row a thing? If the honest answer is "it is
   something I did", it is an operation: it changes parameters of existing elements and adds no row.
2. **Does it change state, or record an action?** It must change state. Nothing is kept that replays what a
   person did.
3. **Which element owns each value it sets?** Every value it sets is a parameter of one element, edited again in that
   element's inspector, not in an inspector of the tool.
4. **Can its result be picked and depended on?** If nothing else could ever pick it or depend on it, it is not an
   element.
5. **Does it follow every standard below?** (keys, hold menus, heads-up prompts, inspectors.)

### Element kinds

The closed set, as of 2026-12-31. Each is a way of defining an element (the code's "feature"), not a separate thing
for the user to learn: what a person sees is volumes, sketches and construction geometry.

| Kind | Why it is a thing |
| --- | --- |
| sketch | curves on a plane that volumes are made from |
| construction | a construction plane, line or point that others are placed on |
| image | a picture's file lying flat in a part, to draw and measure over |
| extrude, revolve, sweep, loft, blend | a volume, or the material its tool volume adds or takes away |
| imported, code | a solid read from a file, or a volume a script declares |
| pattern, mirror | the copies, which are volumes of their own |
| shell, draft, plane-cut, press-pull, delete-faces | the changed shape of a volume, kept as what changes it, depended on by what follows: a shell, a draft, a cut by a plane, an extension or cut of a face (which also holds the rotation of a face split after what made it), deleted faces |
| face-constraint | gone (format 126): a face linked to another is a link on the face's location and rotation (Model: links); one read from an older file opens as the extension or cut of its face, linked so |

Added since and not kinds, each now taken out again:

- **move** (1b50471): an operation, a placement change of the volumes it moves; taken out in format 82, a move now
  being the placement of the features that made the volumes.
- **instance** (41da4d7): an element of its original's kind with an instance link; taken out as a kind in format 85.
- **turn-face**: a face's rotation, an attribute; taken out in format 123, each rotation now held by what made the
  face, or by the extension or cut of a face split after it.
- **sphere** (5fe78dd): a solid, shown as Sphere; folded in format 84 into the solid kind ("imported"), its radius
  the shape's and its centre the solid's origin.

### Same look, same thing, same actions

Users expect the same things to do the same, and things that look the same to be the same kind of thing.

Things that look alike are the same kind of thing and offer the same actions everywhere: in the elements panel, on the
model, in the inspector and in Ctrl+Space. Different things never look the same, and the same things never look
different. In the elements panel that means:

- **One row, whatever it stands for.** Every row (a part, an assembly, an element, a volume, a sketch, construction
  geometry, a piece of a split, a line of the open sketch) is laid out, picked, carried, folded, renamed and hidden by
  compose-lib's `Tree`, its plain rows, never the segmented list. What a row stands for gives only its icon, its name
  and what it offers (`RowLooks`), and what is done with it goes through one place (`RowActs`, `RowMoves`). A click picks it, Ctrl or Cmd
  adds or takes it out, Shift picks the range, a double click opens it where it opens, a slow second click or F2
  renames it, the right button opens its menu, and it can be carried: what it stands for goes where it is let go
  where the model lets it go there, and where not, the row says why at the drop (a piece of a split stays under the
  cut that made it). Rows of one part, the document's parts and assemblies, or a split's pieces are picked together;
  a row of another of these replaces them. `TreeRowsTest` goes through every kind.
- **Same indent, same tier.** Every row of one level has its icon in one column, each level one fixed step in from the
  level it is in, so the tier always shows in where the icon stands. A row's fold arrow stands just before its icon, and
  a row that does not fold keeps that room, as the shared tree has it.
- **A row that holds rows folds.** Parts and assemblies always hold things, so they always fold. Every part and assembly
  row has a working fold
  arrow, and so does every other row holding rows (an element holding anything, a cut by a plane above its pieces, a
  sketch above the sketches in it or, open, its curves). What is in a part is listed, picked and edited inside it, its
  ids being its own, so opening a part that is not being edited opens it for editing; a part of one solid keeps both
  its row and its solid's.
- **Folds are the view's.** What is folded or open, and where the list is scrolled, stays as it was when the panel is
  hidden and shown again or another tab is looked at (report 586).
- **Parts and assemblies are carried like any row** (report 578). Let go on an assembly row's middle third, a part or
  assembly goes into it; on another part's or assembly's top or bottom third, beside it at its level, in one order of
  parts and assemblies together (format 111). Undo takes it back.
- **An element or a volume carried onto another part's row goes into that part** (report 650), at its own level,
  standing in the world where it stood: a volume with what is its own (its sketches and what acts on it alone, as a
  copy takes), an element with all it holds, the parameters they read going with them where that part has none of the
  name. Where the parts stand apart, a volume goes inside an element named for it that stands it where it was. It goes
  with every link it has or not at all: where anything left builds on it, it builds on anything left, a joint or a snap
  holds it, or either part cannot change (locked, an instance, imported), the row says why while held there and
  nothing changes. One step to undo (`RowsAcrossTest`, window check `row-across`).

### Grey means it cannot be used

Grey is kept for what cannot be acted on. A size that can be typed into or dragged is drawn in the sizes' colour, and
only a size that can be neither (one that is only read off the model) is drawn grey (`SizeLook`). A size measured off
what is picked is typed into wherever a face can move to set it: a flat face's spans and radius, a straight edge's
length, a round edge's radius, two corners' distance, several picked faces' main sizes (MeasuredSizesTypedTest,
PickedSpansTest).

### Sizes stay in sight

A size is left out only where its ends fall too close together on the screen to tell apart (`MIN_SPAN`). How steeply
it is seen never hides it on its own, and a whole circle's radius is drawn across the view, so a turn of the view never
makes it vanish (SizeSidesTest).

### Dialogs keep their buttons whole

Every dialog is the shared `Dialog`: its title at the top and its buttons at the bottom are always drawn whole, at
their full size, however small the window; what lies between takes the room left and scrolls when there is too little
(UX-25). A text box of several lines starts its first line at its top, never in its middle (UX-24). The likely answer
is the filled pill at the right end, Cancel beside it; buttons stand 8 apart in a dialog, 12 in a panel or a question.

### Volumes without end fade out

Every volume that runs on without end (an extrusion through all, the side a plane cuts away) is drawn whole as far as
what it meets reaches, then fades out past that every way it runs on, with no hard cap or edge where its drawing ends;
its edges stop where it stops acting (ThroughAllFadeTest, FadeTest).

### What is out of context is one faded layer

While something is edited in place, or a sketch on a plane is open, what lies outside it is drawn as one see-through
layer, slightly darkened: only the layer's nearest surface shows at each pixel, so its parts never show through one
another, and what is in context shows through the layer wherever it lies behind it (`Look.fadedOpacity`;
FadedLayerPictureTest, FadedLayerTest).

### Hidden and selected is seen

What is selected is always seen.

Whatever is hidden (a volume, an element, a part, an assembly, a construction plane, line, ray or point) is drawn while
it is selected, from any place (the elements panel, Ctrl+Space, a link), or the pointer is on its row: its volumes
see-through and picked like a tool volume, its construction geometry as when shown. One rule for every kind
(`PartView.revealed`), held by `HiddenSelectedShownTest`; a sketch selected is drawn on its plane, as before
(SelectedSketchesTest). It stays hidden: once it is neither selected nor pointed at, it is not drawn.

### One look with the host

dittoCAD wears the shared ditto design: its colours, type, corners and parts come from compose-lib's `ditto` package, which
the editor module host draws its tab bar, menu, quick search, Preferences and dialogs with too. A shared part is used as it
is, never copied or drawn again here. What is still Material's gets the design's colours, type and corners from `DittoOnHost`,
inside the host's theme; `DittoTheme` is the same with the design's theme round it, for what stands in no window of the
host's. Colours, type and icons are read from `Ditto` and `DarkColors`, never from `MaterialTheme`. `OwnLookOnHostTest` checks that
Material's parts agree with it and that every place that shows the host's editor has `DittoOnHost`; nothing calls the host's own runners
(`runEditor`, `runBrowserEditor`), which leave Material's parts as they come. Text and icons that name no colour take the
design's text colour wherever they stand, so a page with no surface under it never reads black on dark:
`PreferencesWindowTest` reads every text on every page. Preferences, the host's for every app, lists its pages down a rail
at the left, each with its icon and whole title, never as tabs across the top, and opens in the
window, never as a window of its own.

The app is shown by its own artwork on every platform, in its own colours, never tinted and never by another icon in its
place: the borderless mark on the start page, About and the opening card, and the rounded tile as the window's,
taskbar's and browser tab's icon.

## 1. Every input is standard

- **Every action is a command.** It has a stable id, a name in [terminology.md](terminology.md)'s words, and keys
  that can be rebound in Settings (Keys), the editor module host's keys page over the host's keymap (`CadKeys`). No key
  is hard-wired into a view. Keys bound in a narrower scope (in a sketch) win over the same keys bound everywhere, and
  each command's keys may act in any of dittoCAD's scopes, each a toggle on its row (report 366).
- **No selection-order rituals.** An action that is symmetric takes its inputs in any order. Where roles matter (the
  face that moves, the face it is linked to), Swap roles in the action bar swaps them (PickRolesTest): the face that
  moves is the one a link moves, a joint moves, a turn turns about the edge they share and a typed angle or distance
  moves; the point that moves is the one put on the other. No word on the model names the roles (no "Moves" or
  "Stays" tag): a typed value shows which moves as it moves it.
- **Picked faces pull together.** Two or more faces picked each show their own arrow, as one picked alone does, on any
  block, drawn or written as code. Dragging any arrow, or tapping it and typing its size, moves every picked face as
  far along its own normal, parallel or not: each by what moves it alone (its block's size, its script's number, or
  its own extension or cut), never one combined element, all one step to undo. The pull goes as far as every face can
  and is locked where any face's size is (PulledTogetherTest, MultiFacePullTest, TwoFacesPickedTest).
- **A face stops where a fillet beside it stops it.** A face pressed, pulled or typed to a distance, where a fillet or
  chamfer made after it rounds one of its edges, goes only as far as that blend still holds and stays there, the blend
  as it was made. Nothing is added to go further, no extension or step of its own: past there, the user extrudes. Where
  two fillets meet across a flat face (a rib's side pushed in, a groove's wall pulled out) the stop is worked out from
  the geometry and is part of the handle's reach. Any other stop the drag finds itself, and nothing is made for it on
  hover: once a step fails because of the blend, the face is held at the last step that held, and the stop is sought
  aside between those two steps only, making only the blend, to the micrometre; the face then goes up to it. Taken back
  past the last step that held, the drag forgets the stop. The drag never waits for it. A distance typed past the stop
  is never changed to fit: past a stop the geometry gives, it is refused and says how far the face moves at most ("Move
  it 1 mm at most"); past any other, it is made as typed and the blend says why it fails, one undo away
  (FaceStopsAtFilletTest).
- **A tap on any handle opens its size.** Every handle, on every kind of face, takes a tap the one way
  (`Session.tapped`): its size opens for typing with the keyboard in it, and what is typed moves the face
  (EveryHandleTypedTest). In a tool's edit context a tap on a handle takes only the edge or face right under it that the
  tool picks (report 345); a region of its sketch, a curve or a volume beneath stays the handle's, so an extrusion in
  progress opens its distance (HandleTapInToolTest). A drag snaps the number the handle sets to whole steps, not the handle's travel: a fillet's
  radius lands on a step as a block's height does (HandleStepsTest).
- **Anything can be selected with anything.** Faces, edges, vertices, volumes, construction geometry (planes, lines,
  rays, points), sketch curves and points, and elements can be in one selection together. An action takes what it
  needs from the selection; a selection that holds the inputs of an action offers it. A face and a plane picked
  together offer the line where they meet. Today construction geometry is picked together with faces, edges and
  vertices (Shift and a click, in either order, or Ctrl and a click on its row in the elements panel,
  ConstructionWithPicksTest); rows of other elements are picked together on their own.
- **A face's own length that ends on a round is set past it.** Where a fillet or other round runs between a face and
  the flat face square to its length, setting the length moves that flat face, as pulling it does (regression case 513).
- **Any two picks show the least distance between them.** Faces, edges, vertices and construction geometry, two of
  any kinds: a face or edge within its bounds, a construction line or plane without end, a ray from its point.
- **A held press lists everything under it.** Pressing and holding still on the model lists every vertex and edge
  seen within reach (the first is what a click picks), the construction geometry there, every face under the press,
  nearest first, and the vertices and edges within reach hidden behind the model; then what the nearest is in: its volume, the element that made it and each composite element holding
  that, or, looking at the document whole, its part. The list is the shared `HeldList`:
  the button let go over a row picks it, let go where it was pressed leaves the list open for a click, and Escape
  closes it; a row pointed at lights what it stands for (HoldListTest).
- **A problem in code is shown at its line** (regression case 605). The code's problem underlines where it is, in the
  error colour, with a mark at the end of that line whose tooltip says what is wrong and how to fix it; where a fix is
  known to work, a fix mark beside it makes it on a click or Alt+Enter, as JetBrains IDEs do (ScriptEditorTest).
- **A held press on a round face offers its rims and their centres** (regression case 630). On a round face already
  picked, the list adds the face's circle and arc edges after it. While something waits for a place (a handle's target,
  the move tool's origin or points), a held press on a round face lists instead each rim's centre and its point nearest
  the press, nearest rim first, then the face itself; letting go of the press snaps nothing, and the row chosen snaps
  there. A snap to a rim's centre is linked as that centre and follows the round. In an open sketch, a held press on a
  circle or arc picked, or wanted by a constraint waiting for picks, lists it and its centre (RoundPicksTest).
- **Looking at the document whole, Ctrl adds another part's face or edge to a part's face.** A click picks a part
  whole (report 148); a face or a straight edge of another part then clicked with Ctrl picks the face clicked first and
  it. Join joins two faces; Pattern parts and Mirror parts repeat the first face's part along, round or in the second,
  waiting for no click where it gives them a way (PartPatternUiTest).
- **Any axis input takes a round thing.** Wherever an action asks for an axis (a revolve, a circular pattern, a
  hinge, a line, a direction), a cylindrical, conical or toroidal face, a circle or arc edge, a hole, or a round sketch
  curve gives its own axis. The axis is linked to what gave it, as every link is (it follows edits and can be
  unlinked), and the action says it inferred it ([§5](#5-inferred-actions-say-what-they-did)): "Axis from cylinder".
  Built so far: a construction line or ray from a cylinder, a cone or a hole, or from a circle or arc edge round one
  ("Line from cylinder", "Line from circle"), linked to the round face, unlinked to stay where the axis lay
  (RoundAxesTest); a circular pattern repeated round a round face picked in the view, or round any construction
  line, "Axis from cylinder" said as it is picked (PatternRoundAxisTest); a face turned or volumes moved about a round
  face's axis; a revolve about a round face picked in the view, where its axis lies in the sketch's plane
  (RevolveRoundAxisTest).

## 2. Keys: tap, hold and release

A key bound to a tool can be tapped or held, and both mean something. The same holds for a tool's button pressed with
the pointer.

- The construction tools have keys of their own: P plane, L line, O point (with whole volumes picked, M and R
  open the move tool with its arrows or its rings, and with one volume picked S opens the scale tool; with two points picked, M moves point to
  point; in a sketch, L and R are the sketch's line and rectangle).
- **Tap** (pressed and released before the hold time, Settings, General, "Hold time", 300 ms at first; every hold, a
  key's, a button's or a press on the model's, reads that one setting, never a constant; report 626, the hold felt
  long): runs the command. A tool started by a tap is used once and ends: one circle, one plane, one point.
  - The line tool is the exception the user chooses: Settings, "Line tool repeats" (on by default). While it is on, a
    tapped line tool keeps drawing joined lines until Escape, Enter, or another tool.
- **Hold** (still down at the long-press time): the tool's button lights at once, so the hold is seen to be
  recognised. While the key is held:
  - the tool can be used again and again: a circle, then another circle, without pressing anything;
  - releasing the key ends the tool, as a tapped tool ends after its one use.
- **A construction tool's key held** (P, L, O) opens its hold menu at once, as its button held does, whatever is
  picked, nothing included: "Create plane from ..." first, then every method. Let go, the menu stays
  open to choose from (InferredToolsTest, ToolKeysTest).
- **A sketch tool's key held, unused, then released**, on any sketch tool with a hold menu ([§3](#3-hold-menus)), by
  one path (`HeldKeys`): the hold menu opens when the key is released, so a method can be chosen. If the tool was used
  while the key was held (a curve drawn or begun), the menu does not open. Held, a sketch tool draws again.
- **A hold is one input.** The key's repeats while it is held (the platform sends the key down again and again) do
  nothing at all: they never choose a row of the menu the hold opened or a method of an open tool by their letter, and
  never run the tool again (`HeldKeys.repeats`, InferredToolsTest).
- **No sticky input.** Nothing stays in effect after the input that made it has ended, unless the user turned it on
  where they can see it (a setting, a toggle that shows lit). A held key's effect ends with its release; a modifier is
  read while held, never latched; a tool does not stay armed after its key is released; a text field does not keep
  the keyboard after Enter, Escape, or a click anywhere else ([§6](#6-editable-text-in-place)). Every place that takes
  input is held to this by a test (ToolKeysTest for tools' keys).
- **Held commands.** A command that acts only while its key is down is listed in `CadKeys.HELD` and goes through one
  path (`Workspace.holdKey`): on while its key is held where its keys act, off as it is let go, wherever. Its key may be
  a modifier alone (its default; the host's key recorder takes no modifier alone yet); a modifier held so still modifies other keys.
  "Look under the tool" (Ctrl in a tool) is one: the volumes drawn as they were before the open tool, what it acts on
  lit, so what it took away can be picked out again (report 648). `PeekUnderToolTest`.
- **Every key goes through the keymap.** A dialog's or popup's keys are `dialogKeys`: the keys bound to Apply confirm
  it, those bound to Cancel close it, so rebinding them rebinds every dialog; a field's are `valueKeys`. No other raw key
  handler: `KeyHandlersTest` scans the sources and lists the few places where every key typed is the text itself.

## 3. Hold menus

A tool that can be done more than one way (a plane: on a face, through three points, offset from a plane, ...) has a
**hold menu** listing each way. Its button carries the shared action bar's hold mark, a small dim triangle at its lower
right corner. It says that a menu is there; it does not set the button apart from the others. The hold menu opens by
holding the tool's key
or its button ([§2](#2-keys-tap-hold-and-release)), at once by a right click on the button (regression case 612), or by a
click on the button's corner round the mark.

- **Each way is a command of its own**, with its name ("Plane from 3 points"), its icon, and its own rebindable key;
  the palette (Ctrl+Space) lists each one. Its tooltip, its palette row and its menu row name the keys that reach it:
  its own, or its tool's key and then its letter in the menu, "P F" (regression case 627; HoldInputsTest). Keys pressed one
  after another are written with a space between them, never a comma, which would read as separate shortcuts: "L C", not
  "L, C".
- **Every way can be chosen, whatever is picked.** An every-way menu's rows never move, vanish or grey out (the
  layout never shifts); the first row the picks place is lit. Each method of an inferred tool is chosen in the tool. A way chosen whose picks place it is placed at once. A way chosen
  whose picks are not all there opens as an operation ([§11](#11-tools-open-set-up-show-confirm)), what is picked
  already its first picks: the heads-up place and its panel say what it waits for ("Pick 3 points"), each click on the
  model is added to its picks, or taken out where it was there, in any order, what it places shows as soon as they
  place something, and Enter or Apply makes it one edit while Escape or Cancel takes it all back
  (ConstructionOperationTest).
- **Each tool says how it offers its methods** (`HoldKind`):
  - **Every method** (the sketch's rectangle, circle, arc, trim, and fillet or chamfer): a tap takes its first method; the hold menu lists
    every method, the first the picks place lit.
  - **Inferred** (the construction plane, line and point): a tap runs the one method what is picked places, and says
    which it chose ([§5](#5-inferred-actions-say-what-they-did)); where several do, or none, nothing picked included,
    the tap opens the tool. The hold menu is always there, its hold mark always shown: its first row is "Create line
    from ..." (plane, point), which is lit and opens the tool, then every method in the tool's order, each with its
    letter. A method chosen with its picks not all there opens as an operation, as above.
- **The construction tool** opens as an operation ([§11](#11-tools-open-set-up-show-confirm)) with its inspector's
  **Method** field listing Automatic and every method, each with its letter. Pressed in the tool, a method's
  letter chooses it (L, R, a click on a circle: a line from the circle). With Automatic, the method is the first the
  picks place, recomputed as each pick is added or taken out (L, two points, Enter: the line between them; L, a
  circle, Enter: its axis). Enter or a click on empty space makes it; Escape cancels it (InferredToolsTest).
- **Keys in the menu.** The arrow keys move between rows, Enter runs the lit row, each row's letter, at its
  right end, runs it, and Escape closes the menu. A click elsewhere closes it, and the
  click goes on to what it was on.
- **Dismissable as every popup is.** Escape closes the newest popup, hold menu or menu wherever the keyboard is
  (PopupEscapeTest).

The construction tools' ways, as they are named on the menus, each named as "*what* from *what it reads*", in the same
words as the undo list. A menu lists only the ways that are built; those still to build are in italics, and join the
menu when they are.

| Tool | Ways |
|---|---|
| Plane | Plane on face (linked to the face, its offset out from it, 0 mm to start, open to type at once and dragged by an arrow); Plane offset from plane (a construction plane, 0 mm to start, typed or dragged the same); Plane tangent to cylinder at point (along the line of it nearest the point); Plane square to curve at point (a curved edge and a point, facing along the curve where it passes nearest the point, following both); Plane of circle (the plane a circle or arc edge lies in); Plane from 3 points; Plane through line and point; Plane through 2 lines (in one plane, meeting or parallel); Plane normal to line at point; Plane parallel through point (parallel to a flat face or plane); Plane midway between 2 planes (flat faces or planes, side by side or crossing: it halves the corner two faces sharing an edge make, and the smaller angle between any others); Plane at angle about line (a straight edge or construction line; its angle, 45° to start, open to type at once and dragged by a ring about the line; from a flat face the edge bounds, positive out of the volume, or for a construction line from the model's plane that holds it, said at the heads-up place; regression case 614) |
| Line | Line along edge (any straight edge, in any direction); Line through point (along Z); Line from 2 points (pointing from the first to the second); Line where 2 planes meet (construction planes or flat faces, along any direction: slanted, fixed by numbers); Line from cylinder (its axis, linked; also from cone or hole); Line from circle (the axis of the round face a circle or arc edge bounds, linked); Line normal to plane at point (a construction plane or flat face); Line tangent to curve at point (a curved edge and a point, along the curve where it passes nearest the point, through that place on it, following the curve); Line normal to line at point (a straight edge or construction line: off the line, from it to the point; on it, its angle about the line open to type at once and dragged by a ring, from the face the edge bounds or the model's plane that holds the line); Line parallel through point; Line midway between 2 lines (parallel) |
| Rectangle (sketch) | Rectangle from 2 corners; Centre rectangle (a construction diagonal's middle held on the centre); Polygon (regular, by its centre and a corner on a construction circle, sides held equal; its radius typed, and its sides after a comma, "20, 8"; 6 sides until another count is typed) |
| Circle (sketch) | Circle by centre and radius; Circle from 2 points (across it); Circle from 3 points (on it) |
| Arc (sketch) | Arc by centre; Arc from 3 points (its ends, then a point it passes through) |
| Fillet or chamfer (sketch) | Fillet (the corner rounded); Chamfer (the corner cut off) |
| Point | Point at vertex; Point at midpoint (of 2 points or a straight edge; between corners or on an edge it is linked to them and follows them, unlink fixes it where it lies); Point at centre (of a round face, circle or arc); Point at centroid (of 3 or more points, or of faces); Point where line meets plane; Point where 3 planes meet; Point along edge (any edge, straight or curved, linked to it, its portion of the way along, 0.5 to start, open to type at once) |

Each plane way has its line counterpart and each line way its plane counterpart, where the two mean anything: on a face
and along an edge; offset from a plane, or through a point parallel to a plane, and parallel to
a line through a point; from 3 points and from 2; through 2 lines and where 2 planes meet; normal to a line at a point
and normal to a plane at a point, or normal to a line at a point; midway between 2 planes and between 2 lines; at an
angle about a line, and normal to a line at a point on it, at an angle; of a circle and from a circle (its axis);
tangent to a cylinder and from a cylinder (its axis). A new way of one comes with its counterpart, or says here why it
has none.

Wherever a way reads a point, a vertex and a construction point are the same to it, in any mix, picked on the model
or as rows of the elements panel (regression case 613); a straight edge and a
construction line are the same line; a flat face and a construction plane are the same plane.

A ray is not a tool: it is the word for a line without end one way, a line whose Runs is set one way in its inspector
(report 608).
There is one line tool and one line menu.

## 4. Heads-up questions answer by key

The heads-up place, at the top of the viewport, shows what a drag has changed while it lasts, signed ("+12 mm",
"-5°"). When the app asks something there ("Create link?", "Use the face's outline?"), the question must not be
missable or slow to answer:

- **It is the shared question** (`Prompt`): outlined in the accent, a line more under it where it needs one, its
  answers as buttons beneath, the likely one the filled pill at the right end, in red where it deletes.
- **Enter gives the filled answer, Escape the one that changes nothing.** No answer shows a key. Neither acts while a
  text field has the keyboard. A question over the window (Save, Don't save, Cancel) answers the same.
- **It does not block.** The model can still be orbited, picked and edited while it shows; an edit, undo or redo that
  makes the question moot drops it. A drag, a pick waited for or an open tool holds the place until it ends.
- **One at a time, the first asked first.** The shared questions (`Questions`) order them: a second question waits behind
  the first, whatever it asks, and the view's notices wait until none is left. A question held back by a drag or a pick
  keeps its place in line (QuestionOrderTest).

**The rows of a menu have letters**, in hold menus ([§3](#3-hold-menus)), right-click menus and the menu behind the
title bar's hamburger: while the menu is open, the letter runs the row and closes it. No letter is underlined; a hold
menu shows its letters at the rows' right ends, as keys. A right-click or hamburger menu's rows are commands whose
titles carry no mark, so each row takes the first letter of a word in its title as shown that no row above it has,
else any free letter of it, else one a row above it gives up by moving to another of its own (so a new row never
leaves an old one without a letter), else none; a row that cannot run now does nothing (MenuLettersTest). Since the
letter is read from the title in the user's language, a translated menu needs no table to keep.

## 5. Inferred actions say what they did

Whenever the app chooses an action for the user from what is selected or under the pointer (the one valid way of a
hold menu, an axis taken from a round face, a sketch's plane taken from a face, a link made by a snap, the faces deleted
with one that cannot go alone), it says so:

- the heads-up place **pulses the name of the action it chose**, in the same words as its menu row and its undo step:
  "Line from cylinder", "Line from circle", "Plane from 3 points";
- it shows at full strength long enough to read at a glance (1.5 s, plus 40 ms for each character past 20), then fades
  over 0.3 s; a newer one replaces it at once; it never blocks a click;
- it shows only what was inferred: an action the user chose by name (a menu row, the palette) is not announced.

Held by HoldToolsTest.

## 6. Editable text in place

Names shown on the model or in the heads-up place (a selection group's name, a size's expression) are edited where
they are shown, never in a dialog.

- The text shows with a small pencil beside it; a click on either starts editing, with the whole text selected so
  typing replaces it (LeadingValueTest).
- Enter, Tab, or a click anywhere else takes what was typed; Escape puts it back (ValueKeysTest, RenameTest).
- After either, the keyboard goes back to the viewport at once: the field is not left holding keys
  ([§2](#2-keys-tap-hold-and-release), no sticky input).
- The user is never prompted to name something: a name is offered for editing, never asked for.

## 7. Selection groups

A **selection group** keeps a selection to pick again later, as an RTS game keeps groups of units. There are nine, by
number, kept for each part with the document: saved with it, and found again by name when it opens.

- **Ctrl+1 to Ctrl+9** sets the group to what is selected now. Setting a group that has a name keeps the name.
  Setting it with nothing selected empties it, and its name goes with it.
- **1 to 9** selects the group, replacing the selection. **Shift+1 to Shift+9** adds it to the selection, where the
  two can be picked together (faces, edges and vertices together; volumes and elements together). Pressing the number
  of the group that is selected already frames the view on it, first entering the lowest edit context that holds
  everything in the group where another is open: the element its picks were made in, the part where they were made in
  several, the document looked at whole for a group of parts. A feature open in its own context stays open
  (GroupContextTest). A number whose group holds nothing does nothing.
- A group holds its picks by reference, as the selection does: they follow edits, and a pick whose face or element is
  gone drops out of the group; a group left with nothing goes.
- A group belongs to the edit context it was set in, and its picks are found in what that context draws, hidden
  bodies included. Changing context, stepping back and forward, or hiding never changes a group: it follows edits
  while its context is open, and catches up the next time it is. Selecting it from another context enters its own
  first, and adds it alone, as picks of two contexts are never picked together. A group whose context is deleted
  becomes the part's (GroupSurvivesContextTest).
- While a group is selected, its name shows in the heads-up place as editable text with a pencil
  ([§6](#6-editable-text-in-place)): "Group 3" until it is renamed. Picking anything else ends it. A blank name gives
  back "Group 3". The user is never asked to name a group.
- The keys are rebindable commands ("Select group 1", "Set group 1", "Add group 1", ...). They act outside a sketch
  and where no text field has the keyboard, so typing a number in a field or a sketch never picks a group.
- The standard views are on the number pad: Num 1 front (Ctrl+Num 1 back), Num 3 right (Ctrl+Num 3 left), Num 7 top
  (Ctrl+Num 7 bottom), Num 0 isometric.

Held by SelectionGroupTest, GroupContextTest and GroupSurvivesContextTest.

## 8. Confirm, cancel, back out

- **Enter** confirms: a field's value, a tool's input typed in the heads-up place, a question's default answer, the lit
  row of a menu (ValueKeysTest).
- **Escape** undoes the innermost thing in progress, one per press, never two (StandardKeysTest, PopupEscapeTest):
  1. the newest popup, hold menu or right-click menu closes;
  2. a field's typing is put back;
  3. a heads-up question is answered No (or Cancel, where it has one);
  4. a tool in use stops: one that waits to be confirmed ([§11](#11-tools-open-set-up-show-confirm)), a feature open
     in its own context among them, takes back all it showed and closes; a tool used once a click (a sketch's line, a tapped construction tool) keeps what it already made;
  5. the selection clears;
  6. isolation stops;
  7. the edit context is left, one level.
- **A right click never cancels.** It opens the menu for what is under the pointer, and the open tool, a wait for a pick, an
  unfinished shape or a drag stays as it is, what is picked for it too. Only Escape and Cancel throw work away
  (SnapBackOutTest, SketchInViewTest, MoveHandleSnapTest).
- **A click on empty space leaves a wait waiting**: for a cut's plane, a construction tool's picks, an axis, a pivot, an
  origin, a face, or what a tapped handle reaches to. Escape ends the wait and returns to the tool. Picking the curves of
  a path is the exception: there the click means the path is finished (SnapBackOutTest). **A click on empty space**
  while a constraint waits adds the constraint its picks make so far (a line's length), and with none to add stops the
  tool. A click on something the constraint cannot take says what it takes and leaves it waiting. No tool ever holds
  the pointer silently: once it stops, picks and drags work again (ConstraintBothOrdersTest). While a constraint
  waits for its picks, the sizes drawn on the sketch are only drawn: a click on one goes through to the curve or point beneath it
  (SketchInViewTest).
- **A double click on nothing of the sketch** finishes the sketch, as Finish does (SketchInViewTest, report 495).
- **A sketch offset is placed as a curve is drawn.** A click on a curve with the Offset tool (or the curves picked)
  copies its whole chain or loop, and the copy follows the pointer: its distance how far the pointer is from the
  curve, its side the pointer's side. A click, or a distance typed and Enter, places it; Escape takes it back and
  leaves the tool waiting. The placing is one undo step, and
  the distance is a dimension to edit and a side to flip afterwards (OffsetChainTest, SketchInViewTest). The copy stays
  on one side of the outline all the way round, past corners that turn in as past those that turn out, whichever way
  the outline was drawn; typing its distance moves only the copy, never the curves it copies (OffsetSidesTest).
- **Text in a sketch stays text.** The Text tool writes "Text" where it is clicked and picks it, so the inspector
  shows it to type over; its height, its angle and whether it is a thickness profile, whose letters bound regions to
  sweep, or a note only written on the sketch, change there at any time. It is picked and dragged by its letters, which
  move its anchor point, constrained as any other point (report 509; SketchTextToolTest, SketchTextTest).
- **How defined a sketch is, shown and settled where it is.** The open sketch's inspector says how many ways it can
  still move. Its list of what can move names each point with how it can go ("slides left and right", "slides along a
  line at 30°", "moves anywhere") and draws arrows on every free point those ways while it is open. At other times
  arrows show only on a free point the pointer is on or that is picked, never at the ends of an edge (a line, arc or
  side) picked or under the pointer: how defined an edge is shows in its colour and its constraint marks
  (SketchEndsAndSizeFieldLookTest).
- **What is picked in an open sketch is dragged by its handle**, the shared sketch handle: one edge shows a small bar
  on its middle, along it (none on an edge too short on the screen for it); several things, or a whole shape, show four
  arrows at the middle of their bounds; a point picked alone keeps its arrows. Dragging the handle moves every free
  point of what is picked together, as far as the constraints let them go, as one edit to undo; a held point stays where
  it is; Escape takes the drag back; a press without a drag is a click on what lies under it. There is none while a
  tool draws, while a constraint waits for its picks, while a size is typed, or where nothing picked can move
  (SketchChosenHandleTest, SketchHandleOnViewTest).
- **Fixing how defined a sketch is.** Each row of the list of what can move has its own fixes: Dimension, which adds
  distances from the origin or a radius as it is now, and Fix. Fully define does all of it at once, as one edit to
  undo. An over-constrained sketch says how many constraints cannot all hold. Its list names them, lit in the
  drawing as the pointer passes, each with Delete, and the points stay where they were drawn. Constraints that
  repeat others are counted and listed the same way. A sketch whose solving does not settle from where it is drawn
  stays where it was drawn and says so ("Does not settle"), its constraints named, lit and listed to delete as a
  conflict's are, with what to do: drag their points nearer where they put them, or delete one (SketchFixesTest,
  FreeListTest, SketchSolverTest, SketchUnsettledTest, UnsettledSketchTextTest).
- **A tangent arc goes on from a line's or an arc's end.** With the Line tool, a drag from the chain's end draws an arc
  that leaves the line smoothly, to where it is let go, and the chain goes on from there; the Arc tool's third way,
  Tangent arc (Shift+A), does the same by clicks: the end, then where the arc ends. Each arc is held touching what it
  starts from. A click that starts none, or an end straight on from the start, says why there (TangentArcTest).
- **A slot is three clicks.** The Slot tool takes the two centres and then a side: it draws both sides, touching both
  round ends, the ends as round as each other, and a construction line from centre to centre, held level or upright
  where drawn within a few degrees of it. Its length and then its width show as the pointer moves (SlotToolTest).
- **A pattern in a sketch is three actions, and its copies stay linked.** Pick the curves, then Linear pattern (P) or
  Circular pattern (Shift+P), then type how many in all and, after a comma, the step: "4, 20" for four 20 mm apart, "6" for six
  once round. A linear pattern runs along X, or along a construction line picked last with the curves; a circular one
  round a point picked with them, or the origin. Each copy is held a step on from what it copies, its circles and arcs
  as round, so a change to them, or to the step, moves every copy; the step shows and is edited as a dimension, and a
  pattern picked takes a new count typed. A copy deleted leaves the others where they stand (SketchPatternFlowTest,
  SketchPatternTest).
- **Drawing in 3D is a mode of the one sketch, not a sketch of its own.** In any open sketch, 3D (key 3) takes the
  Line tool and draws off the sketch's plane; looking straight at the plane, the view turns so depth can be seen, and
  the model stays in reach. There are two states, on the plane and in 3D: only 3D changes it, never a snap, a drag or
  an orbit, and while in 3D the view says "Drawing in 3D" at its top the whole time. 3D off turns the view square to
  the sketch's own plane, whichever way it lies. Frame all (F) faces the plane and frames the pick or everything shown.
  Press it again without moving the view to return. In 3D it only frames.
  Before each click the next segment shows dashed from the last point to where it would
  land, with its length, and a mark saying what holds it there: a ring and "On point" on a point of the sketch, its
  plane's points included; a square and "On corner" on the model's corner, fixed there; a diamond and "On edge" on an
  edge, held on its line or circle (fixed on a free-form one); a dot and "On face" on a face of any shape, held on it.
  Near X, Y or Z through the last point the segment runs along it, the axis drawn through the point in its colour and
  "Along X" said, and is held so. X, Y or Z tapped holds the next segment along that axis wherever the pointer is,
  tapped again lets go; a length typed and Enter places it that far toward where the pointer aims, held at it. A first
  point in empty space goes on the sketch's plane. A later click with nothing to give its point a depth (no point,
  model, axis or length) places nothing: the mark is a cross saying "Type a length, or tap X, Y or Z", and the click
  says what to do. A depth is never guessed. A
  point of the sketch hidden behind the model under the pointer is not snapped through it. A 3D line joined to a point
  of the plane follows that point. Escape ends the line; another drawing tool draws on the plane again. The inspector
  says how defined the 3D lines are, offers what the picks can be held by (Fix, Coincident, Distance, Along X/Y/Z,
  Length, Parallel, Perpendicular, Angle) and lists every constraint with Delete. A constraint that cannot be set up is
  left out and says its own reason: the face or edge it holds to not there now, there but not of a shape it holds to,
  or a size that does not evaluate. A piece that does not settle names its constraints and leaves its points where
  they were drawn, and the pieces apart from it are solved (SketchIn3DTest, SpaceSketchViewTest,
  SpaceSketchClicksTest).
- **A drag in an open sketch keeps up with the pointer, however large the sketch.** Each step solves only the shapes
  it moves and finds the sketch's regions once, at once, without holding the frame for anything the sketch makes:
  only the part of the drawing it moves is cut and walked again, every other part kept (LargeSketchWorkTest). The
  extrudes and sweeps of the sketch follow live: made from the newest step each time the engine is free, one at a time,
  the steps it had not started dropped (LargeSketchDragTest, EngineThreadTest, LargeSketchWorkTest, SketchSolverTest,
  RegionsTest).
- **A sketch's 3D points drag with the solver live.** With the selection tool, dragging a free point, or a line by its
  free ends, moves it on the face it sits on, or else on the plane through it that faces the view; its constraints
  hold all the way, and the whole drag is one undo (SpaceSketchViewTest).
- **A sweep can run along a sketch's 3D lines.** Its path picks them like any sketch's curves, and runs them end
  to end from the end on the profile's plane, turning out of any one plane.
- **Leaving a field** for anywhere else confirms it, as Enter does (RenameTest).
- **Ctrl+Z** and **Ctrl+Y** undo and redo, one step per user action, each step named in the undo list by the same
  words as the action ([§5](#5-inferred-actions-say-what-they-did)).
- **Delete** deletes what is selected as one step; a single face of a feature that acts on faces (a fillet's face) is
  taken out of that feature, not the whole feature deleted (report 364).
  A face of a solid read from a file that cannot go alone (one wall of a pocket, a boss's cap, half a hole) is deleted
  with the pocket, hole or boss it is part of, as one step, and the heads-up place pulses "Delete N faces together"
  ([§5](#5-inferred-actions-say-what-they-did)); where nothing can go with it, nothing changes and the heads-up place
  says why (ImportedSolidTest).
- **Dissolve** takes the faces picked out of their solids, the faces round each closing the gap, whatever made the
  solid: a wall of a prism goes and the walls beside it run on until they meet. It is an operation (Model: operations):
  nothing of it is kept. What it leaves is the solid's deleted faces, listed with the solid as any deleted faces are
  (Model: things), or, for a face of a fillet or a chamfer, that fillet or chamfer without the edge, as Delete leaves
  it. Where Delete on a face takes away what made it, Dissolve keeps what made it and changes the solid. Where the gap
  cannot close, nothing changes, nothing is left to undo, and the heads-up place says why. It has no key of its own
  to start with: it is offered beside what is picked, in its menu and in the palette (DissolveFacesTest).
  On an edge or a vertex, it goes and the faces left are joined. One standing into the solid, as the inside corner of
  a step, is closed over: the faces round it run on until they meet, and it leaves the solid's deleted faces. One
  standing out of the solid is replaced by one flat slope through the corners next to it, corner to corner, never a
  size chosen: it leaves one cutting plane, held to those corners by links, so the slope follows them through later
  edits. Where those corners do not lie in one flat face, or the faces meet smoothly, nothing changes and the heads-up
  place says why. It is offered on straight edges and on vertices (DissolveCornersTest).

- **A tool changes state, never adds an operation**. Moving, rotating or scaling sets where a thing
  stands, its one location and one rotation (and a volume's scale), values of the thing, shown in its inspector as
  Location and Rotation; applying it adds no element and no row (MoveToolTest). Nothing shows or types an origin or a
  placement in an inspector: **Set origin**, on the right button's menu and in the move tool, sets
  it on the model, nothing moved. A move, point to point or a rotation never changes an origin
  (MoveToolTest.moveThenPointToPointThenRotateKeepsItsOriginAndTheHandleOnIt).

- **A tool waiting for confirmation takes picks**. A fillet, chamfer, shell or draft just made
  stays in its own edit context: each edge, face or volume clicked is added to it, or taken from it where it has it,
  until it is applied or cancelled (ContextPicksTest). A feature open in its own context is an open tool: its panel
  heads the inspector with Apply and Cancel.

### Open tools

A tool is open while it waits for the user: the move tool (M, R), the scale tool (S), a handle clicked and waiting for what it reaches
to, an extrusion, mirror or script waiting for a face, a sweep or pattern waiting for its path, the cut tool, and a
feature open in its own context (a fillet just made, a feature opened to edit). While one is open (ToolPanelTest):

- **Its panel shows**, whatever is selected, nothing included, and opens where the inspector was folded. Its head names
  the tool, says in a line what it waits for (nothing, while it waits for no pick), and offers **Apply** and
  **Cancel**, each with the keys bound to it now in its tooltip alone. Apply is shown, not offered, while there is nothing to apply yet (a pick still to make), so the
  buttons never move.
- **A tool with modes shows one mode at a time.** Its head is a toggle of its modes, side by side as one control,
  the one it is in lit; a click on another switches the tool to it, still open, all it did kept, a pick the mode left
  waited for let go of. Each mode shows its own values and picks alone. The move tool's modes are **Move** (location,
  Point to point) and **Rotate** (rotation, Pick axis, Pick pivot); Set origin is in both. M and R open it in their
  mode, or switch it there; Space goes to the other. Each mode's tooltip names its keys; no label or line of text does
  (ToolPanelTest).
- **Scale is a tool of its own, found and never offered.** A move or a rotation keeps every size; a scale changes them
  all at once and leaves each feature's own values saying what they said, so a size is changed by its own value, and a
  scale is for what has no value to change: a volume read from a file in the wrong unit, a shape wanted larger or
  smaller whole. So Scale is never a mode of the move tool, Space never reaches it, and it is not on the action bar
  ([§14](#14-what-a-selection-offers)). It is found by its name and by what it is wanted for in the command list
  ("resize", "convert units", "inches to millimetres"), in the right-click menu of one volume, and by its key, S. Its
  panel is headed Scale, with no toggle: what it scales, its factor to type (25.4 for a file drawn in inches) or to drag
  by its handle, and Set origin, as it scales about the volume's origin. The handle stands at that origin, inside the
  volume, and always shows, whatever the view menu says of the handles. While it is open M and R do nothing, as S does
  nothing in the move tool: one is applied or cancelled before the other opens (MoveToolTest, ToolPanelTest).
- **Construction moves and shows its place as a volume does.** A construction plane, line or point picked alone and
  linked to nothing opens the move tool by M (a plane or a line by R too), which sets its location and rotation: a plane
  along its normal, a line square to itself, a ray or a point every way. Its inspector shows one place, where it really
  stands: the point it was made with until it is moved, its location from then on. While a link holds it, that place is
  shown and not set, and M and R leave it, as the link says where it is (ConstructionPlaceTest).
- **A face rotated is a rotation of the element it belongs to.** R on a flat face shows rings that tilt it about an axis
  picked (an edge, a round face's axis, a construction line) or its own axes; however often it is rotated, it holds one
  rotation per axis, an attribute of the feature that made the face, with no row of its own (report 616). A face no one
  feature makes, as one split by a later cut, is rotated by the visible extension or cut that moves it
  (FaceTurnsFoldedTest).
- **Picking while it is open** picks for it. The move tool moves what is picked, in place of what it moved; its
  panel names it ("Moving"). A pick it waits for (an origin, a point, a line to rotate about) is that pick, never a
  change of what it moves. With its rings shown (R), an edge or a construction line clicked is the line it rotates
  about at once, its angle open to type, no step first to ask for one (report 609).
- **Picking nothing**, or only what it cannot use, changes nothing it does: it stays open, its panel and its handle
  shown, until Apply or Cancel. A tool is never left open without its panel. The move tool is the exception: picking
  nothing, what it moves deselected, applies it, as Apply does, and so does making the link a snap
  offers (Yes or Always; MoveLinkCutTest).
- **Point to point links only what moves.** Where the point moved from is on what the tool moves, the place it lands
  on is offered as a link, as after any snap; the link holds that point, kept in the thing's own axes from its origin,
  so turned later the thing is carried to keep the point there, its origin untouched (MoveToolTest).
- **The move tool's handle stands on what it moves' origin, along its own axes.** Its arrows and rings point along the
  thing's own X, Y and Z as it is turned; each ring rotates from where the thing stands as the drag starts, so many
  rotations, about any of its axes or a line picked, compose into its one rotation (MoveToolTest).
- **Round things are sized by their radius** (report 485). A circle, an arc, a
  cylinder, a cone's rim and a sphere show their radius on the model and in the inspector, as their features are made;
  where a number drives it, a picked round face's radius opens to type like any driven size (ViewportTest,
  FaceRelationsTest, RoundSizesTest). Drawings keep their own choice of radius or diameter.
- **Every size drags**. Each
  size a feature is made with has a handle on the model, as it is made and whenever it is picked after: a sphere's
  radius, the scale tool's factor, a pattern's spacing, angle, count and distance along its path (MadeHandlesTest,
  SphereCommandTest, MoveToolTest). Typing the number is the second way, never the only one.
- **A face's arrow points out of the solid, whatever dragging it sizes.** A fillet's and a chamfer's too, as they are made
  and whenever they are picked after, a file's among them: the face goes where the arrow is dragged, and the size follows.
  Pulled out, an outside fillet gets smaller, coming out to the edge it rounds, and an inside one larger; pushed in, the
  other way round (BlendHandleWayTest).
- **One handle a thing, on the face it moves** (report 194). A handle stands on the face its drag moves, and no two
  handles of one solid do the same drag: a prism's radius drags by its walls, each wall's handle growing it, so it
  has no radius handle off a corner (PrimitivePlacesTest).
- **Cancel means gone**. Cancel and Escape do the same: everything
  the tool did is taken back, a feature it made with it, and the tool **closes**, its context left, back to plain
  picking. Nothing is left to undo or redo. Cancel never resets a tool and leaves it open. Apply (Enter) keeps what it
  did and closes it the same way, what it made picked.
- **The panel is titled with the tool**, never with what is picked: Move, Rotate or Scale, each with
  its own fields and no others, Scale a tool of its own. Rotate has no point to point and no pivot: it picks an axis, then an angle.
- **Every point, axis or plane is picked on the model** by a button on its row (Pick axis, Pick centre, Point to point),
  with snapping; its numbers are a readout to type into, never the only way.

## 9. Starting a sketch on a face

A new sketch with nothing picked waits for its place. The XY, XZ and YZ planes then show as small squares out from the
origin, each its own way, so the three stand apart as a corner; each is about a fifth of the view tall at any zoom and
with any model, never filling the view (regression case 493). A click takes the nearest under the pointer of these, a
construction plane and a flat face.

A sketch started on a flat face lies on it and is linked to it. As it opens, the heads-up place asks
"Use the face's outline?" ([§4](#4-heads-up-questions-answer-by-key)): Use outline (Enter), No (Escape). Use
outline adds a curve along each edge of the face, linked to the model. There is no separate button or key for it.

The curves an outline adds are curves like any other: the region they bound can be picked, extruded and cut, and each
curve can be picked, constrained, trimmed and unlinked (OutlineQuestionTest). The question shows until it is answered
or the sketch has a curve drawn in it.

Every edge is used as it is, whatever its shape: a line as a line, an arc as an arc, and a B-spline, an ellipse or a
slanted circle as a spline of that very shape, never a run of lines through points of it. Only an edge seen end on is
left out, and the notice says so (UsedSplineEdgesTest). A spline unlinked keeps its shape and moves whole.

Any other edge of the model is brought into a sketch with the Use edge tool (U, or from the command palette): a click
on the edge draws it as the curve it is, seen square to the sketch's plane, held on it as the model changes; an edge
already used is not used again. A click that uses nothing says why by where it was clicked, and what to do instead: an
edge used already, an edge seen end on, no edge there (UseEdgeToolTest). A point can be held on a spline with On the
curve, as on a line or a round: past its ends, on the line its end runs on.

A spline is offset as any curve is, alone or in a chain: its copy keeps its shape, as far off it all along, and follows
it and the offset's one size. Where a spline's copy and the next copy end apart at a corner, an arc round the corner
joins them, as far off it. Where they cross short of their ends, as offsetting in at a sharp corner, each is cut where
they cross, and the cut follows the offset's size (UseEdgeToolTest).

A spline is trimmed as any curve is: the stretch between the crossings either side of the trim goes, and what is left
keeps the spline's very shape, ending exactly where what cut it crosses it, by a line, an arc or another spline. A piece
of a spline on an edge stays on the edge (SplineTrimTest, UseEdgeToolTest).

A drag with the trim tool trims every piece of a curve it passes over, as a click on each would, and all it trimmed is
one undo step; let go where it was pressed, it is a click. A drag that crosses no curve says so at the heads-up place
("Nothing trimmed: drag across the curves to trim"), and a click on no curve says why by the click and what to do
instead (TrimDragTest).

Fillet or chamfer is one tool in a sketch (Shift+T), its two ways on its hold menu: it rounds or cuts the corner clicked
where two lines meet, at a size that always fits, a
dimension; a size typed straight after the click, and Enter, sets it, until anything else is clicked or Escape. A click
where no two lines meet says why there and what to do instead (CornerSizeTypedTest).

Trim's hold menu has its other ways, Split and Extend. A split parts the curve clicked in two at the nearest place on
it, keeping its very shape: a line two in one line, an arc two arcs, a circle two halves, a spline two stretches of it,
a piece of an edge's spline still on the edge. An extend lengthens the curve clicked from its end nearer the click, on
along its line, its circle or the edge's or offset's shape it is a piece of, to exactly where the next curve crosses
that way, and holds it there; a piece of an edge nothing crosses runs on to the edge's end. A spline of its own shape
runs on by its end's own cubic, so it is unchanged where it was. Where the end lands on another curve's end, it is
made one with that point. A fix, a dimension or a length held equal that kept the end where it was goes with the
extend, and the heads-up place says so ("Extend, without the dimension that held its end"). A circle and an end joined
to another curve are not extended, and the click says why there and what to do instead. Trim, Split and Extend keep
each piece construction or not as its curve was, whether construction drawing is on or off (SplitExtendTest,
UseEdgeToolTest).

The inside of every closed loop is a region to pick, a loop drawn inside the outline included, however many loops lie
round it: a circle inside the outline is picked and extruded alone. With nothing picked, the sketch swept whole leaves
a loop's inside as a hole, as it always has: a plate with a hole (RegionsTest, NestedRegionsTest, OutlineRegionsTest).

## 10. The other standard behaviours

Already built, each held by its test:

- a new thing opens with its value or name selected, so typing replaces it: LeadingValueTest, ElementOrderTest;
- every tool made around a value (extrude, move face, pattern, revolve, shell, draft, fillet, chamfer, sphere,
  construction offset, sweep portion) opens that value with the keyboard as it is made, on the model where its
  size is drawn and in the inspector where not; what is typed replaces it, Enter takes it, and one Escape there takes
  the tool back, wherever the field is: ToolFocusTest;
- F2 renames what is selected, Enter opens it, Delete deletes it: StandardKeysTest;
- Add box, Add cylinder and Add prism stand on what is picked: on one flat face, their own Z out of it and their X
  along the face's, at the point picked with it or else at the face's centroid; at one point picked alone (a vertex,
  a construction point, a sketch's point or a round edge's centre), unturned. A box's corner stands there, a
  cylinder's or a prism's centre. Each is a link (facing, aiming and location), so the solid follows the face and the
  point; a face or a point picked offers them beside the selection. With nothing picked, at the origin:
  PrimitivePlacesTest;
- a size typed while a sketch tool draws opens a field at that size on the model, never bare text elsewhere: each
  character drives the preview, the pointer keeps what is not typed, Tab goes on to the next size (or opens the first),
  Enter or a click draws it, and Escape or an emptied field gives the size back to the pointer. A letter keeps its own
  key until a field is open; in one, a parameter's name is taken. The field is solid and as wide as its text, as is a
  standing size's field opened on the model, so the size's line never shows through: SketchTypingTest,
  SketchEndsAndSizeFieldLookTest;
- a size typed for what a sketch tool just made, a fillet's radius, a chamfer's distance, an offset's distance or a
  pattern's count and, after Tab or a comma, its step, opens the same field where that size stands: the sketch follows
  each character, all of it one step to undo; Enter, a click or another tool keeps it, Escape gives back the size it
  had, or an offset to the pointer. Once closed it takes no more keys until the round, chamfer or pattern is picked
  again, but where the tool still waits for that size: MadeSizeTypedTest;
- every click of a sketch tool that lands on a point, a middle or a curve holds what it draws there, the edge of a
  circle, an arc's end and a slot's side as well as a line's end: SketchSnapTest;
- a sketch polygon's angle is optional: typed third after its size and sides ("20, 8, 15") it holds the first
  corner that far round from the sketch's x axis, a dimension like any other; untyped, the polygon turns freely, so a
  side can be held level or parallel at once: SketchWaysTest;
- while a text field, the palette or anything else has the keyboard, every key it types or edits with is its own, AltGr (Ctrl+Alt) too; only Ctrl+Space, Ctrl+Tab and Ctrl+Shift+Tab reach the keymap past it (report 640): TypedKeysTest;
- turning, moving or zooming the view never takes the keyboard from a field, the picks or the tool: only a click does (report 644): ConfirmToolTest;
- whatever a command makes opens as a tool, however the command was started: Enter applies it, Escape takes it back; a tool still waiting for picks says what it waits for (report 658): EveryToolEndsTest. What is made waiting for a pick of its own it can do without, as a pattern made without its line waits for one, is open as its tool all the while: Enter applies it as it stands, Escape takes it back (RepeatCommandTest);
- a key for the selection that cannot act on what is picked says why and what to pick, never nothing; M moves whatever is picked: one face in the move tool, its own location and rotation; several faces as Move face (report 649): SelectionKeysTest;
- a double click on a face, a vertex or a construction item selects what it belongs to whole, and a second one opens
  that, one edit context at a time: ClimbingTest (report 292). This holds for a face too: a double click on a face of
  what is not selected (a code block, a volume, a composite) selects it and opens nothing; only a double click on it once
  selected opens the feature that made the face (report 647). What a feature selected whole shows is
  what stands of it in the edit context: its own faces there, and each face of an edge treatment after it (a fillet, a
  chamfer, a corner, any blend) that lies between faces of its own, or that took one of its faces over whole; a blend
  between its face and another feature's that is still there is not its. A face the edit context no longer has is never
  selected or lit. An element selected whole shows its features' faces so: BlendsStandInTest (report 704);
- a double click on an edge selects its chain of linked edges: on through each corner while the next edge leaves it
  within 30° of the reference plane, that of a face next to the edge selected before, else of the edge's face the view
  sees more squarely; a box's face comes as one chain, its upright edges left out: EdgeChainTest. A
  fillet or chamfer blends its edges as picked, never their tangent chain on its own: BlendCommandTest (report 501);
  no blend holds a setting for edges that run on smoothly. **Select tangent edges** is a way of picking, shown in a
  tool that picks edges (a fillet or chamfer waiting for picks, or a blend in its edit context) and nowhere else, not
  in the inspector: with it on, a click on an edge picks every edge it runs on into smoothly with it, and the pointer
  over the edge lights that whole run first. It acts only on
  that click: switching it changes nothing already picked, and it is no edit, so undo and redo pass it by
  (TangentPickTest). An edge a file holds in pieces, as a nut's where its round top touches a flat, is
  picked the same way in the fillet and the chamfer tool: with the switch on, a click on one piece lights and picks the
  others too; with it off, that piece alone. The blend names the pieces picked, and those alone are blended
  (SplitEdgePickTest);
  edges picked that make a whole chain are kept as that chain, found again on what the features before the blend
  leave, so moving a feature above or below the blend, editing it or putting one in makes what picking the chain then
  would: a corner round dragged above a fillet of a loop adds its edge to the loop (report 642, ChainReorderTest,
  BlendChainPickTest);
- the right button's menu is the item's under the pointer, and on empty space the view's: ContextMenuTest;
- a long press on the model opens the hold menu of everything pickable under the pointer, nearest first: vertices and
  edges, construction geometry, faces, then the sketches there and their regions (WindowContentTest, report 286). With a
  tool open it lists what that tool takes and nothing else: a sketch being placed, the planes through the origin, the
  construction planes and the flat faces; a tool that takes profiles, each sketch's region, then the flat faces. A list
  that asks which to take waits for the choice: letting go of the press picks nothing (ProfilePickingTest);
- construction geometry is clicked where it is seen, a point before an edge or a vertex it lies on; one hidden behind
  the model is drawn faint (a ring alone), is not clicked, the face in front is, and is listed by the hold menu:
  ConstructionPickingTest;
- Ctrl+C and Ctrl+V copy and paste; Ctrl+V pastes a linked instance of an element, a part or an assembly wherever one
  can stand (in the document copied from), and Ctrl+Shift+V (Paste as copy) pastes a copy of its own, linked to
  nothing. Both take the whole selection copied, and both are rebindable: CopyPiecesTest;
- On the model and in a sketch, Shift, Ctrl or Cmd held with a click adds what it picks to the selection, or takes it
  out again: MixedPicksTest. In a list such
  as the hierarchy, Shift picks the range from the last pick to this row, and Ctrl or Cmd adds or takes out this one
  row alone (report 558): RowRangeTest;
- Ctrl+A selects everything in the edit context: SelectAllTest;
- Ctrl+D duplicates what is selected: DuplicateTest;
- the arrow keys step through the elements panel's rows: Up and Down to the next, Right opens a row and then goes into it,
  Left folds it and then goes to the row holding it: RowStepsTest;
- Tab and Shift+Tab move between the inspector's fields, taking what was typed: TabFieldsTest;
- the inspector shows what is selected, at the innermost level: in an open sketch, the points, curves, constraints or
  regions picked, each with its values and its sizes to edit and only the constraints that involve it, what can be done
  to it first; the sketch's own controls (name, Suppress, Delete, plane, every constraint) only while nothing in it is
  picked: SketchPicksInspectorTest;
- a sketch selected outside it is drawn on the model on its plane, in the picked colour, whatever is made from it or
  hidden, and only while it is selected: SelectedSketchesTest;
- the mouse's back and forward buttons and Ctrl+Alt+Left/Ctrl+Alt+Right step through recent selections, as JetBrains'
  IDEs go back and forward; Ctrl+Tab brings to front the tab used before, Ctrl+Shift+Tab the one used longest ago
  (report 585, TabCommands, ShortcutsTest).
- F6 takes the keyboard round the window, the title bar, the panels and the view, Shift+F6 the other way; it stays where
  that takes it, while a click anywhere but in a field leaves it with the view (SharedBehaviourTest).
- **Shortcuts work whatever has the keyboard** (report 585). A key held with Ctrl, Alt or Cmd reaches the keymap before
  whatever has the keyboard; a text field keeps its own Ctrl keys but Ctrl+Space and Ctrl+Tab. A click leaves the
  keyboard with the window unless it lands in a text field, so no button, row or card keeps it, and Space or Enter held
  with a modifier never presses one (ShortcutsTest: a press on a card cancelled by moving off it, then Ctrl+Space, opens
  the palette and nothing else).
- **A dialog closed gives the keyboard back.** However it closes, every key of the window's own, with nothing held too (F,
  F12), acts again without a click (KeyboardHomeTest). `--window-check --ui-edit dialog-typing` types into every dialog
  that asks for text, a key at a time in the real window, and presses F after each: a new dialog with a field joins it.
- Unlink, by its button or Ctrl+Alt+G, cuts the one link of what is selected at once; an element or a feature with
  several links, which is valid, opens the list of them, each named by what it follows, to pick which to cut, or All
  links: UnlinkChoiceTest. Ungroup is Ctrl+Shift+G, as Ctrl+G groups: GroupCommandsTest. A pattern's copies are its
  links: Unlink on a copy's volume makes it a feature of its own at once, standing where it stood, and on the pattern
  lists its copies: CopyUnlinkTest.
- A sketch has an eye as a volume has. On, it is drawn whenever a tool takes profiles (below); off, it is not drawn,
  picked or listed under a held press then. An element's eye hides and shows the sketches in it with the rest.
- A row of the elements panel shows an eye only where it holds something of its own to hide; a hold between faces
  leads to the faces it holds, and an edit of faces another feature made leads to the volumes it edits (report 473):
  RowEndsTest. The inspector's rows step evenly, a row of choices as tall as a row with a field (report 472):
  InspectorSpacingTest. A row of choices never clips or wraps an option's name: names that will not fit side by side
  go onto the next line, each whole (report 646): ChoiceFitsTest.
- No part stays put for being first (report 654): every part moves by M, its handles, a drag and its
  Location, the first and the one opened too, drawn where it goes; only the part open for editing, the frame its own
  context is drawn in, has no move handle there: JoinTest, MoveHandleTest. A turn of a face about a line is written in
  its element's own coordinates, so it goes wherever the element goes (report 653): FaceTurnsFollowTheirElementTest.
  So is every plane and line frozen in numbers (a sketch's plane, an up-to, mirror or cutting plane, a construction plane
  or line): FrozenInElementTest. Combine takes in each sketch only the combined use, and leaves one used elsewhere,
  linked: GroupTest. A solid Convert makes again as several features is one composite: RemadeFromFileTest.
  Inside a composite element's own edit context its children are pieces of their own; everywhere else the one solid
  they combine into: CombinedElementTest. Outside its edit context a composite is one normal solid for every feature
  applied after it (CompositeAsOneSolidTest), and for every pick, double click and Move: a
  face of it picked lights the composite's row, never a child's. One check, `compositeOf`, decides it for all of them:
  CompositeIsOneVolumeTest.
- **Edit first, then make.** A drag or a typed size changes what already makes the geometry, wherever that is, inside a
  composite element too, exactly as with that element open. Something new, an extension or a cut, is made only where no
  edit can do it, and goes after the composite, never in it, as a fillet between two of its volumes does. A face several
  of its volumes make moves whole, each of them changed: GroupedEditsTest, EditFirstTest. The same holds for every
  other way to move a face: Move on several faces, once applied, and a face linked in a plane or at a distance, whose
  own size is linked unless that would chase itself. EveryOperationTest runs every command on each sort of pick, so one
  added is held to this too.
- **Nothing outside a locked element changes it or lands in it.** An element locked, or with **Lock contents** on (off
  unless turned on, in its inspector), is a hard boundary: what is made outside it goes after it, and an edit that would
  change what it holds is refused, asking to unlock it. Lock contents leaves the element itself free to move and be
  deleted, and its contents free to edit in its own edit context. `Part.lockedRound` says where the boundary is,
  `Part.levelFor` and `Session.faceMoveLevel` put what is made after it, and `Session.edit`, which every edit passes,
  holds it: GroupedEditsTest, EveryOperationTest. Delete or Dissolve on a face of it takes the face from the solid after
  the element, what made it kept; Delete on a volume in it is refused. No link made outside may move what it holds;
  parameters and links it had already are still followed.
- The edges where a composite's children meet are real edges of the solid, named the
  same at every rebuild, so a chamfer or fillet across a join, even of children turned to one another, works and makes
  the same solid each time; the children are added together once a rebuild: CompositeJoinBlendTest.
- The view menu (the eye at the status line's end) stays open as its rows are ticked and holds how the view looks now: the projection, ortho when face-on,
  what the view orbits about (also in Settings, View: so it is at hand), the grid and Reset view.
  Orbit around offers Selection, Cursor and View in that order, each falling back to the next: nothing selected, the
  view turns about what is under the pointer; over nothing, about whichever is drawn nearer the pointer of the point
  of the model drawn nearest it and the origin of what is opened (the world's, an assembly's or a
  part's) where it is in view, so a turn started beside the model turns about the model; always as
  a turntable about the world's vertical, never rolled; with neither, about the view's centre. What it turns about is looked for once, as the turn starts, never with each
  move, and costs the same however large the model (OrbitAboutTest, OrbitPivotWorkTest, PointerRateWorkTest).
- **The view has no hidden state** (2026-11-20). How the view behaves hangs only on where the eye is, which way it
  looks, and what it actually sees, never on how it was come to. The view's centre, which it orbits about and the view
  cube turns about, is what is at the middle of the view once a pan, zoom or turn is let go: a volume there, else the
  point on the middle's line of sight nearest the middle of the volumes shown, and the ground only with none shown.
  Geometry always comes before the grid. A pan moves what was grabbed with the pointer and a wheel
  zooms towards what is under it as fast as that is far: a volume, else the pointer's ray at the depth of the view's
  centre, never the far grid: ViewHoweverComeToTest, ViewCentreOverGridTest, FlightTest.
- **A pinch zooms the view as far as the fingers move**: fingers twice as far apart, twice as near. On a touch screen two
  fingers zoom and move the model or a drawing's sheet at once, what was between them staying there, wherever they come
  down over the view, on a handle or a size too. A second finger ends what the first began where it stands (a turn, a
  drag, which is one edit to undo) and clicks nothing; a box or an arc being drawn is given up. Until the last finger has
  left, the one that stays does nothing. One finger is as the primary button. A touchpad's pinch zooms towards what is
  under the pointer, and two fingers scrolling on it zoom as the wheel does. In the browser the page itself never zooms by
  a pinch or by the wheel with Ctrl held, over the panels either; Ctrl with plus, minus and 0 stay the browser's. A view
  takes its pinches through `pinchSteps`, once a frame: PinchTest, `tools/cdp/StartCheck.java`.
- **The pointer's rate never adds work**. The same motion costs the same
  however often the mouse reports, from 500 to 40,000 times a second: hovering, dragging, panning, turning and the wheel
  each do their work once a frame, the frame's last position (or its wheel turns added up) winning. The exe's pointer
  pace hands the interface one move a frame at most; the interface follows the pointer only through its one input layer
  (`pointerSteps`, `pointerPresses`, `pinchSteps`, `taps`, `dragEachFrame`), which no other file can bypass: PointerInputRuleTest, PointerRateWorkTest (500 Hz against 40 kHz), and in the
  exe the window check's pointer rate.
- **The grid lies on the world's ground**, its red and green axes on the world's X and Y, wherever the part the view
  is drawn from stands (Support Wabeco looked sunk into a grid drawn through its first part; the RC buggy's grid turned
  as it loaded): GridOnWorldGroundTest. Its spacing goes by the view's distance as
  the last zoom or fit left it (`Camera.gridDistance`) and nothing else, so orbiting, panning, looking elsewhere or
  locking face-on never makes it finer or coarser. It shows only round the parts (`GroundField`): full to twice the
  radius of the circle on the ground that holds a part, gone at four times, near parts' fields melting into one; with
  **Dynamic grid** off it falls off with the square of how far it is from the ground under the eye. **Grid opacity**,
  20% at first, sets how strong it is; at 0% nothing is drawn. Its lines and pastel axes are the shared `GridLook`'s.
  Rings of lines ten and a hundred times as far apart carry it far enough to reach the model from any side. A frame asks
  nothing of the model for the grid, and makes its lines again only when the spacing or the
  cell it is centred in changes: GridTest. Being the ground, it shows over whatever lies behind the ground as the eye
  sees it, a model looked up at from below included, and the model hides it only where the model is nearer:
  GridPictureTest.
  Every other preference kept between runs (which sizes a face shows, when handles show, edge smoothing, selection
  through objects) is in Settings, View, and not in the menu (report 499): WindowContentTest, ViewSettingsTest.
- **Extrude starts with its arrow held.** Made with no distance, an extrusion follows the pointer over the view at
  once, no button pressed, until a click sets it; a number typed, or anything else that changes the document, lets go
  of the arrow first. Turning, moving or zooming the view meanwhile keeps the distance. Making it and its first pull
  are one step to undo.
- **A colour or a material is set in one popup**, opened by its swatch: Base or Emissive, the shared colour picker,
  the material's levels, and under them the library, where a click wears a saved material and each has its rename and
  delete. All that is set while the popup is open is one step to undo.
- **The panels over the view are compose-lib's `PanelArea`** (PanelStacksTest), each part's group a panel of its own, with a
  key in `Panel`. A press on a heading folds or opens the panel, a drag carries it to either edge, among the others, onto
  another's heading as a tab, or over the model; its menu has Fold, Dock left, Dock right and Float, and Rename where it is
  of one named thing. The free side edge sizes the column, 220 to 560 wide, and the foot the panel; a double press there
  puts the size back. Tab hides every panel while the view has the keyboard, and shows them again; an open tool shows them.
  Where they stand is kept from run to run, the same in every tab.
- **The view cube is compose-lib's `ViewCube`.** A press on a face, an edge or a corner looks from there, on the one looked
  from already from behind; its two arrows turn a quarter. A drag never turns the view: it carries the cube to another
  corner or to the middle of the top or bottom edge, an outline shows where it lands, and it stays there from run to run
  (ViewCubeTest, PlacementTest; in the real window `--window-check --ui-edit view-cube`).
- **What stands over the model stays clear of the panels.** The view cube starts at the top beside the panels at the
  right, the view menu's eye at the bottom right, beside the panels where there is no room under them (EyeCornerTest).
  Each moves aside by itself, the cube for panels at its height, the eye for those at the foot. A panel let go in the lower
  half of a side docks at its foot, in the upper half at its top.
  Bare icons over the model are drawn in the quiet text colour with a soft dark shadow, never white; words over it
  stand in a label of their own.
- **Show FPS** puts the frame rate at the viewport's top left, beside the left edge's panels, as ditto3D's viewport
  shows it: the model's frames that reached the screen in the last half second, what each cost (on the desktop the
  window's working time a frame and the GPU's time a picture; in the browser a frame's drawing time), and the way
  frames are drawn, in small
  accent mono text on a halo. It changes at most four times a second, only while frames are drawn, and nothing is
  counted while it is hidden. Ctrl+Space and Settings, View switch it; kept between runs, on at first: FrameRateTest.
- F12 (Report bug / feedback; F8 in the browser, whose own key F12 is) works from anywhere: whatever has the keyboard, a field being typed in too, in Preferences and
  the host's other dialogs, and the report opens over them (`PreferencesWindowTest`); only a keys page recording a new
  key takes it for itself.
  It opens the editor module host's feedback card, the same in every program on the host, with a screenshot of the
  window's own pixels taken before anything opens over it, to mark up and crop, and the words' field already taking the
  keys. The user says what kind it is; Enter sends it, Shift+Enter starts a new line, Escape closes. The markup tools'
  keys are listed and rebound on the Shortcuts page under **Feedback picture**.
  What the app held (`state.txt`) and this run's log (`errors.log`) go with it, each listed on the card until taken off;
  the document goes only where the user ticks it. **Submit feedback** opens it in the browser, on dittoSPACE. **Save
  feedback** keeps it in a numbered directory where Settings, Bug reports, says: report.md lists the marks, and a report
  marked with neither pixelate nor redact keeps the unmarked picture too: BugReportTest.
  Where the platform keeps no files of its own, in the browser, a report is only sent: Preferences has no Bug reports
  section, and nothing is filed without the user. Its picture has the 3D view in it, drawn once more as it is copied.

- **Warnings wait behind one sign** (report 573). Something worth
  knowing where nothing failed (two parts that overlap, a pair of parts not compared) is a warning: never written on
  the model. The warning sign and how many there are stand at the left of the view's foot, before the status, only while
  there are any. A click lists them, largest first; picking one picks what it is about, draws it (an overlap see-through,
  in the colour of a cut, only while its parts are picked) and frames it. A part set to **Skip overlap check** in its
  inspector, or in an assembly with it on, is never looked at for overlaps and costs nothing; **Check for overlaps**
  off in the settings or on the document looks for none at all. The
  document's **Overlap warning threshold** (0 mm until set, kept as typed and compared exactly, no tolerance anywhere)
  leaves out overlaps no thicker than it: they are counted at the foot and listed there by their two parts, each picked
  as a warning is: CollisionTest, InterferenceTest. A failure is not a
  warning: it is a problem, marked on the model where it is (Failures).

- **Inherited values are a mark, never a sentence** (report 621). A control whose value comes from elsewhere (an
  instance's from its source, a part's from its assembly) has `InheritedMark` beside it: a small icon whose tooltip says
  where it is set ("Set on Felni_1:1"), a link like any other, lighting the source while pointed at and selecting it on
  a click. No caption under the control says so: InheritedMarkTest. The same goes for every note about a control or a
  name: why an action cannot run is the tooltip of its button, shown disabled ("Cannot be made independent: …"); what a
  part is (reflected) is a mark beside its name with a tooltip; settings that differ across what is picked show
  "Mixed" in the field itself, as switches do.

- **Work that takes long is cancelled where it says it goes on.** Past 0.7 s, the status line's "Evaluating" has Cancel
  beside it: it does what undo does, the tool that is open closed or the edit taken back, and the kernel stops within a
  step. Undo and Escape stop it the same way. In the browser the kernel shares the window's thread, so there it can't.
- **What stood before a failure is a trace, never in the way.** The last good result is drawn faint behind the model as it
  now is: seen where something is missing, and never through a face that is there: GivesWayPictureTest.
- **A refusal says what failed and what to try, never how the search went.** The kernel's own working (its methods, steps,
  distances off a surface, balls, nets, contacts) is no user's: said in words is what of the model failed, where it is on
  the model, and a hint that starts "Try". All of what was found, numbers too, goes into the bug report. The large
  heads-up names what failed ("Fillet 2 failed") and leaves the reason to its card: PlainRefusalsTest.

- **Warnings are yellow, failures red** (report 618). Something worth knowing
  where nothing failed (an overlap, a drop refused, two commands on one key) is in the theme's `WarningColour`, with
  `WarningContainer` behind its words where they need a ground; `colorScheme.error` is for what failed alone (a
  feature that failed, a value that cannot be taken, constraints that cannot all hold): WarningSurfaceTest.
- **Names of things are links** (report 620). Wherever the inspector names something
  picked or something another thing lies on, it is a `PickLink`: underlined, pointing at it lights the thing, a click
  picks it. Parts picked are counted as parts, assemblies as assemblies, never as volumes: WarningSurfaceTest.
- **A part's state is a mark on it, the document's settings under the document** (regression case 622). How a part moves
  is a lock beside its name with its tooltip; nothing of a part's stands under the "Document parameters" heading, which
  comes last: WarningSurfaceTest.

- **A face's arrow is drawn as a thing in the model**: its full length seen square on, shorter as
  it turns towards or away from the eye, never one length whatever way it points; its head never more than a share of
  it. HandleForeshorteningTest; exe check face-arrow-foreshortened.

- **A cut forks a fillet, never splits it**. Where a cut divides a volume a fillet or chamfer
  rounds, a row for each half stands under the fillet's row, with the fillet's icon and a link button at its end:
  linked, the half's handle and size set the fillet's own; unlinked (one click, one undo step), they set the half's own,
  which starts at the fillet's. Linking it again keeps the half's size stored; with the cut gone the halves go and their
  sizes stay. Clicking a half's row picks its faces. BlendHalvesTest, BlendForkTest.

- **A chamfer is typed as two distances or as a distance and an angle**, either at any time, and
  only the two distances are stored. In the tool or inspector, keep Distance and switch between Second distance and
  Angle. Switching edits nothing, even when the angle shown is rounded. The angle is measured from the face the first
  distance runs along. Typing an angle greater than 0° and less than 90° sets the second distance to the first times
  its tangent. Changing Distance in Angle keeps the angle; in Second distance it leaves an independent distance alone.
  Expressions keep reading their parameters. Until set separately the second distance follows the first and one size
  is drawn. Separate distances are drawn along their own faces. Dragging the handle scales both together. Which face
  takes the first distance is stored by its name. ChamferDistancesTest, BlendSizesTest.

- **A parameter is locked until made drivable.** Each parameter's row shows a lock, always: closed where it is
  locked, open where it is drivable, a click turning one into the other in one undo step, its tooltip saying which and
  what a click does. The open lock is in the main accent and the closed one in the standard text colour (no
  colour of its own, never yellow). A size a parameter gives always shows its arrow;
  dragged, the heads-up place says "name = value". Locked, the size stays as it is however far it is dragged, the
  heads-up place showing the closed lock, and on letting go it asks the unlock question. **Every lock asks one
  question, one card**: a locked parameter dragged or typed over, and an element, a volume or a part
  an edit would change, each ask "name is locked" at the heads-up place, the closed lock and "Unlock it to change it"
  under it, with Unlock (Enter) and Dismiss (Escape); never a "That was not done" card, never "Keep locked"
  (UnlockQuestionTest). A sketch being solved never moves it. Drivable, the value follows the drag live. Editing the parameter itself
  always changes it. A lock is an attribute of the parameter (Model: attributes), never a row: ParameterLockTest.
- **The Parameters button.** Beside the plus at the top of the elements panel, a Parameters button (icon and tooltip)
  shows in the inspector the parameters of where the work is: the part or assembly picked, else the part being edited,
  else the document.
- **Every size on the model looks alike.** A size measured and a size a number drives, a length and an angle, are drawn
  in the same colour, each once: a size that can be typed into is not drawn a second time beside it (RelationEditsTest).
  An angle reads with the degree sign, 90°, wherever an angle is read (on the model, in the
  inspector, in messages); typing takes 90° and 90 deg alike, and what is kept in a file stays as typed.
- **No key in a button's label.** A button says its word alone, Apply, Cancel, Save report; the keys that do it are in
  its tooltip, as the keymap binds them now, so they follow the user's own keys.
- **A main action looks like every main action.** The one action that does what a card or tool is for (a tool's Apply,
  a failure's first fix, Unlock) is the filled accent pill, at the right end; the others beside it (Cancel, Dismiss) are plain ones,
  every one of them the shared button (regression case 695; OneButtonLookTest).
- **Edit, Suppress and Delete are icons** in the inspector's row of actions and in a list of constraints, named in
  their tooltips, Delete last, at the row's end, in red. A failure card, which offers one or two ways on, says them in
  words (regression case 696; PausedIsNoFailureTest).
- **A row's note is one line.** What a row says under its name (why it failed, is paused or dimmed, what it now cuts) is
  one line, cut short where it is long, the whole of it in its tooltip; a row never grows with what it says. A failure
  never says its reason twice (PausedIsNoFailureTest, FailureCauseTest).
- **Paused is not failed.** A feature left doing nothing because what it acts on is gone is often wanted or passing: its
  row says "paused: ... is gone", dimmed; nothing is marked on the model, the status counts no problem, it is listed
  behind the warning sign, and its inspector card is a warning, still offering to pick a face in place of the one gone
  (regression case 693; PausedIsNoFailureTest).
- **An edit context never changes the tree.** Entering an element's edit context lists every row as it was, at the same
  depth and in the same order; the element, and those it is in, stand open, and rows outside it are dimmed. Nothing
  moves, goes or comes (regression case 697; EditContextTreeTest).
- **A volume or an element looks the same wherever it is listed.** The list under a held press offers what the nearest
  face is in as the elements panel lists it: the volume once (never a volume and an element of one name), then each
  element that holds it, each with its row's icon, name and grey kind (HoldListTest).
- **A row never changes size for being picked or pointed at.** Nothing comes onto a row when it is selected or hovered:
  no lock button. A locked row carries a lock mark, an icon with its tooltip, never a button; Lock and Unlock are on the
  right button's menu, the action bar and Ctrl+L (LockVolumesAndPartsTest).
- **Ctrl held looks under a tool only where there is something under it** (report 648): a blend, a shell, a face move
  acting on volumes already there. In the edit context of what makes its own volumes, a code block or an extrusion,
  Ctrl hides nothing (PeekMakesNothingVanishTest).
- **No time limits on user interactions.** Nothing the user is doing ends because time passed: a value box, a drag, a
  menu or a tool stays until the user ends it. A value typed in a box on the model is taken live once typing pauses and
  the box stays open and focused; only Enter closes it, all it took one undo step. Escape cancels the whole edit: the
  value from before the box opened comes back, the box closes, and nothing is left to undo or redo. A size that is only measured (not a
  dimension yet) is taken on Enter alone. Timing only tells gestures apart (a long press, a double click) and fades a
  notice: CodeHandleTapTest.
- **Every handle's tap opens a number to type.** A tap on a handle opens its size where it is drawn; where no
  dimension shows it (a code volume's height on its top face), a value box opens at the handle, focused with the number
  selected, and Enter sets the handle to it: CodeHandleTapTest. A whole round face's handle keeps its side as the face
  is dragged bigger or smaller: RoundFaceHandleSteadyTest.
- **Material is inherited.** A volume with no material of its own, in a group or not, is drawn in its part's colour,
  never a colour generated for it; the inspector says "the part's" for it. Only a material the user gave, or colours a
  file gave, differ: GroupColoursTest.
- **Every holder shows its parameters where it is picked.** A part picked shows its own parameters, then the
  document's; an assembly picked shows its own, which every part in it reads, then the document's, each table with the
  same rows, locks and Add parameter. Going to a parameter by its name picks the nearest that gives it:
  AssemblyParametersUiTest.

- **Settings of several** (report 623). With several parts or assemblies picked,
  the inspector lists each as a link, then the settings every one of them has, each once: Skip overlap check, and for
  parts the material and the parameters of one name and one dimension in all of them. Where their values differ the
  control says Mixed (a switch's dash, a grey swatch, an empty field). A change sets it on every one in one undo step
  named for how many it changed ("Skip overlaps on 17 parts"); an instance stands for its source, once. Parameters
  only some of them have are left out, as a value set on all could not reach them. Built from the per-item settings,
  never by hand for each kind of selection: BatchSettingsTest. Several features picked share the values typed into a
  box that all of them are made with, by label and dimension (two extrusions' Distance). Enter with several rows
  picked opens them together (decision 15): the first shared value box takes the keys; with none, the inspector does;
  none of them is opened alone (EnterEditsEveryPickTest).

- **Adding keeps the selection's level** (report 625). With parts picked whole, a click with Ctrl or Shift on a face
  adds that face's part, or takes it out where it is picked; faces stay faces only where faces are picked. The face
  clicked on each part is remembered: two parts picked by their faces offer the joint those faces suggest, and Join, Add
  stops, Pattern parts and Mirror parts take the two faces as before: SelectionLevelTest, JoinTest, PartPatternUiTest.

**A drag held at a list's end scrolls it**. While anything is dragged anywhere in the window (a
row carried, a handle, a slider, text being selected), holding the pointer over either end of a list that scrolls, over
its arrow or the faded band it stands in, scrolls that list that way: slowly at first, faster the longer the drag stays,
stopping as the drag leaves the end, ends, or the list can go no further. One mechanism for every list: the window
follows every drag (`followsDrags`) and each scrolling container reads it (`scrollsWhileDragging`); `ScrollColumn`,
the lists, the action bars and the code editor all use it, and anything new that scrolls uses it too.
`DragScrollTest` checks it.

**A raised surface is one colour to its edge**. A panel, dialog, card, menu, popup or tooltip
that stands over what is behind it casts its shadow only outside its own shape (`Modifier.outerShadow`, compose-lib),
never under it: a see-through panel otherwise shows its own shadow through itself, a lighter rim round a darker
middle, so its edge and its background never match. No surface sets `shadowElevation` or `Modifier.shadow` of its own;
`RaisedSurfacesTest` checks the sources and that a dialog's fill is the same at its edge as in its middle.

**Notices and notice bars**. What the app tells the user without a question over the window is one
compact line at the top of the view, centred: an icon, the words, then its actions. What only tells goes away by
itself; what failed has the error's icon and a cross, and stays until it is closed. Never checkboxes: a choice such as
"Don't ask again" is one more action. An offer about the whole app that waits for an answer is the shared bar across
the window under the title bar (`NoticeBar`), its height only while it stands; the file types offer is one, and
FileTypesOfferTest checks the bar stays one line high. What a notice says is written short enough to read whole, and a
list names a few and counts the rest. A question about one document that nothing has to wait for (an import's rounded
edges that are nearly Fillets, `NearFillets`) is a floating notice too, under the tab's own: asked once for all it is
about, never once each, its actions the answers, the last of them leaving things as they are, so it has no close
button. The model stays free to work on, and the question is no part of the document. What it takes long to find or do
is done behind the window, the notice saying so meanwhile, and what could not be done is told in numbers.
NearFilletsTest.

**A label is never cut short**. A menu row's title stays on one line, whole, and a menu is as wide
as its widest row with its keys. No label of a row, in the settings, an inspector, a tool or a popup, ends in "…" or
runs under what stands beside it, nor wraps. `LabelsWholeTest` checks every text of the settings
and of the part's and document's inspectors. A name in the inspector that has to be cut has the whole of it in its
tooltip.

**A rail title is whole.** The settings' pages stand down a rail at the left, each with its icon and whole title.

**One row for every value.** Every typed value, in the inspector, the settings and a dialog, is the shared
`NumberField` in the shared `PropertyRow`: its label at the left, its field in the column at the right, so the values
of a panel line up. X, Y and Z are three fields side by side with a coloured left edge each and no letters
(`XyzField`), and a point's or a rotation's stand under one another where they do not fit. No row sizes its field
itself.

**A value is drawn one way, everywhere**. Every value, in a box, in a sentence, in the status
line or on the model, is drawn by one piece, `valueText`: an angle in degrees with the degree sign against its number,
90°, never "90 deg"; any other unit smaller and dimmer than its number, a narrow no-break space before it, so 10 mm reads as one
thing and never as a number and a word; thousands of a measured number stand apart by a no-break space, 5 026.5 mm². The app's own `Text` draws every text through it, and the labels on the model too; ValueTextTest fails a file that draws text past them. A box shows an angle it holds with the degree sign and
takes both as typed; what is kept stays as typed, and a value left untouched is never taken anew for being shown
otherwise. Every value's box shows a plain number to the document's places, as the rest of the app shows it, a small one
to its first three figures, and draws its text at one size: a number too long even so is never drawn smaller, it is
shown to fewer places marked "…". The whole of it is back as the box takes the keyboard (ValueFitTest).

**No number shows a double's rounding.** 0.30000000000000004, 19.999999999999996 and 1.0E-7 are never shown, and never
kept. A size a drag, a pick or a new dimension sets is written to four places (`Units.written`). A place found on the
model (a location, a point, a line or plane unlinked where it lay) is kept to nine (`lengthWritten`), finer than two points
are told apart, so it stands where it was found. A size measured on the model is rounded as it is shown, never as it is
measured. A document that already holds such digits opens unchanged and shows the decimal they stand for. Only files
another program reads are written to a double's last bit. `NumbersShownRuleTest` reads the compiled app and fails any code
that makes a double into text past the formatter; `VisibleTextTest` reads every text of the window.

**A unit typed takes the place of the one shown** (2026-12-24). A value's box that takes the keyboard selects its value
and leaves its unit, so a number typed alone keeps the unit: 25 over 20 mm is 25 mm. A unit typed after the number
replaces the one shown, never stands beside it: 2.5 cm over 20 mm is 2.5 cm, and 25 mm is 25 mm. It is done once, in
the shared field, for every typed value (ValueKeysTest).

**A location carries no unit** (2026-12-31). The X, Y and Z of a Location are bare numbers in the document's unit, since a person keeps track of world units; a unit typed after a number still counts (2 cm is read as 2 cm), and every other value keeps its unit.

**A click on a value lands on the value.** What acts on a value, as a parameter's Remove and lock, stands beside its
field, never in it, so a click on the field never removes, locks or resolves anything (`InspectorLooksTest`, the
`parameter-hover` window check).

**A value is typed in its own unit**. A value's box writes and reads the kind of number it sets: an
angle in degrees (°), a length in the length unit, a count or a scale as a plain number. A handle's box takes its kind
from the handle (`Handle.dimension`): a ring's is an angle, never a length (`MoveToolTest`).

**Typing back a value puts the model back**. A value typed live that the model refuses can be
undone by typing back the value the box opened with: the model stands as it did, nothing of the edit left to undo
(`LiveValueEscapeTest`).

**A link is text**. What something links to (a sketch it follows, a face, a part) is named as a text
link, in the link colour and underlined, never as a button. Cutting a link is a cross at the row's end, named Unlink
under the pointer; Link again is the link icon, named so.

**Settings and elements are searched**. The settings have one search box, the host's over
Preferences' list of pages: what is typed shows, from every page at once, the settings it finds by their names, their
headings and other words for them (`otherWords`); Escape empties it. dittoCAD's pages add no search of their own. A
setting is written with `SettingRows` (`row`, `switch`, `whole`), which gives the host its name and words, so a new one is
searchable as it is written; a command that opens one setting scrolls to it and lights it (`openSettings(showing)`).
dittoCAD's own lists are searched with the shared `SearchField`. The elements panel's search opens with Ctrl+F (Search
elements), over its rows: a row is found by its name, listed with every row it stands in, open, whatever is folded; the
model and the folds never change. Escape empties it, and empty, puts it away. `SettingsSearchTest` and
`ElementsSearchTest` check them.

**A gesture never changes a number it passes over.** Only a drag that is a slider's own sets a value: the first
button's, or a finger going sideways (`PointerStep.slides`). A finger going up or down scrolls, the other buttons turn and
move the view, and a press something else took is left alone. `GestureKeepsValueTest` checks it.

**Quick actions** (as JetBrains' Actions). The user's own list of commands, quicklists among them,
made on the Quick actions page of the settings (each moved, taken out, or added from a search). With nothing typed in
the command palette they stand first, numbered 1 to 9 then 0, a line under them; a number pressed there runs its action,
and only there: once something is typed, a number is typed. One that cannot run where the window is says so beside its
name, keeping its number. The palette is the shared `QuickSearch`, its box and rows never drawn here.
`QuickActionsTest` checks them.

- **No word chips on the model.** Nothing is written on the model to explain what is picked or what a pick will do:
  no tags such as "Moves" or "Stays", no volume or area labels. The model carries only sizes, measures and handles; a
  state is an icon (a closed lock, a link symbol) beside what it is about, in the standard text colour with the black
  edge text on the model has, and what it means is said in its tooltip or the inspector (TwoFacesPickedTest).
- **Handles light white.** Every handle under the pointer or held, a face's arrow and the move handle's arrows,
  squares, rings and point alike, lights white (`HANDLE_LIT`), never yellow (HandlePickingTest).
- **Nothing moves or resizes on hover, focus or click.** A control's size and place never depend on whether the
  pointer is over it, it has the keyboard or it is pressed: a button shown only under the pointer (a parameter's
  Resolve) keeps its room while hidden, and a field's frame is always drawn, only its colour changing
  (ParameterHoverTest).
- **The pointer says what is under it.** Text to type shows the caret; a button, in a field or anywhere, shows the hand,
  never the caret (ParameterHoverTest).
- **A locked arrow shows its lock.** A handle whose size a locked parameter gives is drawn with the closed lock beside
  its head, always, before it is pointed at or dragged (TwoFacesPickedTest, ParameterLockTest).
- **A held constraint shows on the model** (report 191). A handle whose drag keeps a constraint shows that
  constraint's icon beside its head, on the side away from a lock, always: each wall of a prism held Regular shows the
  hexagon, and once Regular is removed none does. Its name is in the handle's description and under Constraints in the
  inspector (PrimitivePlacesTest).

## 11. Tools: open, set up, show, confirm

A tool that makes or changes something from inputs (the cut, the move tool) has one life, the same for every tool:

1. **Offered by the selection, chosen without one.** A tool whose first input is selected shows among the selection's
   tools (and the right-click menu, and the palette); with nothing it can use selected, it is not offered beside the
   selection. It can still be chosen from the palette, its button or its key, whatever is selected, nothing included,
   and is never greyed out for want of a pick (regression case 641): chosen so, it opens, puts down what was picked, says
   what it waits for ("Pick edges, faces or volumes to round") and takes each click on the model as a pick, added or
   taken out, in any order; as soon as the picks are enough it opens on them as if they had been selected first.
   Escape or Cancel closes it and picks again what was picked.
2. **Opens on the selection.** Its command opens it. What is selected fills every input it can, in any order
   ([§1](#1-every-input-is-standard)): with a volume and exactly one plane, flat face or profile selected, the cut opens
   with both set, and the heads-up place pulses what it took ([§5](#5-inferred-actions-say-what-they-did)): "Cut with
   plane". An input with more than one candidate selected is left to pick.
3. **Waits for what is missing.** While an input is missing, the heads-up place says what it waits for ("Pick a plane,
   a flat face or a profile to cut with"), and the next click on something that fits, on the model or its row in the
   elements panel, fills it. A click on something that fits once filled replaces it; a click on anything else does
   what it always does.
4. **Shows what it will make, as it will be.** Once its inputs are there, the model shows the result, recomputed as an
   input changes; nothing is made yet. Its inspector shows its inputs and Apply and Cancel, in the same places for
   every tool.
5. **Confirmed by Enter or a click on Apply.** Never by filling its last input: what was set up from the selection
   still waits. What it made becomes **one** undo step, named as the action, and is selected. Enter with an input
   still missing does nothing.
6. **Cancelled by Escape, a click on Cancel or Undo.** Everything it showed is taken back, no undo step
   is left, and it closes, back to plain picking ([Open tools](#open-tools)). Undo (Ctrl+Z, its button, its menu row)
   while a tool is open, a command waiting for its picks included, does exactly what Cancel does and undoes nothing
   more: a person undoes what a tool shows as readily as what it made. A feature open in its own context makes each
   change a step already, its making too: undo takes those back one at a time (each can be redone), and with none left
   since it opened, leaves it. Undo is offered whenever a tool is open, an edit to undo or not, and its tooltip names
   no step then (ToolPanelTest).
7. **One at a time.** While a tool is open no other tool opens; its Enter and Escape win over the same keys
   elsewhere (Settings, Keys: "In a tool").

The cut follows it (CutToolTest); the move tool follows it, with its handles as inputs (MoveToolTest).

8. **Enter and a click on nothing confirm** (report 611). Enter in any of its value fields takes the value,
   changed or not, and confirms the tool, which ends and leaves its context; a click on empty space confirms it as well,
   every tool alike that has something to apply; one still waiting for a pick waits on (ConfirmToolTest).
9. **Never left open half done** (report 590). Going anywhere else while a tool is open (another
   edit context, a part or the document whole, another tab, another tool started from a key, a button or the palette) ends it first, by one path (`Session.leaveTool`): what it
   has to apply is applied, as clicking away from a move keeps it; one with nothing to apply yet, waiting for a pick, is
   cancelled. Undo cancels a tool (item 6); a handle's wait for a pick after an edit already made is let go of and
   that edit undone (report 576); redo cancels a tool too, and keeps a feature open in its context as it is. ToolLeavesTest goes through every tool and every way out.
   An image put in the document ends an open tool the same way, so it is an edit of its own (ImagesTest). With the document
   looked at whole, a click for a waiting tool that works within a part opens that part and is its pick there; Escape
   closes a waiting tool and nothing else with it (WaitingToolsTest).
10. **No fault reaches the user bare** (regression case 593: a raw "Error" dialog after an ordinary drag). Whatever nothing
   else caught, on any thread, is logged whole, takes back what was under way (a drag, an open tool), and the tab's
   notice says what failed and where (`Workspace.caught`, FaultsTest).
   A viewport that cannot draw the model says why in its middle and what to do about it, never blank and with no
   progress shown over it: a browser without WebGPU, or with no graphics it can use (`ModelSurface.draws`,
   WorkBeforeFirstPictureTest, StartCheck).
   Graphics that stop while the app is used, as when their driver starts again, take nothing with them: the model comes
   back by itself on new graphics, the page not loaded again and nothing asked, with the document, its edits not saved
   and its undo as they were. Only while none can be had does the view say so, and saving works all that time; in the
   browser, where the interface may have none either, the page offers a Save for each document with changes. Graphics
   are asked for again at once, then after ever longer waits (`GraphicsAgain`): LostGpuTest, StartCheck, and
   `graphics-lost` in the exe's window.
11. **Nothing is a state a tool passes through**. Every size a tool sets starts at 0 (an
   extrusion's distance, a plane's offset), and 0 is no failure: it makes and changes nothing until dragged or typed.
   So does any edit whose right answer is the part as it is: a fillet or chamfer of an edge with no corner, a shell whose
   walls leave no room for a hollow. An element made before stays, says no problem, and acts once it has something to
   change. An edit that has something to change and cannot is a failure, never a part left as it was
   (NothingToChangeTest).
   **What changes nothing leaves no trace** (NoTraceTest): no step to undo, what there was to redo still there, nothing
   unsaved, no element. So for a value set to what it is, a drag or a live value that comes back, a tool applied with all
   as it was, and an operation applied as it is made that changes nothing, which is not made, the heads-up saying so
   ("Nothing to change: no fillet made"). One whose size a parameter or a link sets is made, as it acts once that changes.
   So is a shape with a size, added wholly inside a volume or cutting where nothing is: it is a shape to see and move,
   and the heads-up says so ("The cut changes nothing right now").
   A tool cancelled gives back what there was to redo.
   Nothing picked is no failure either: a Ctrl or Shift
   click takes out a tool's last pick as any other (a fillet's or chamfer's last edge), and the tool stays open. Every tool that works on picked geometry shows how many are
   picked and a small cross beside them that lets go of them all without closing it (`Session.clearToolPicks`). Applied with nothing picked, a tool makes nothing (ToolPicksTest, BlendTest).

## 12. Checklist for anything new

Before a change that adds or alters interaction lands, it is checked against this list, and each line that applies
has a test:

1. Its action is a command with a rebindable key, in the palette, named in terminology.md's words.
2. It reads a mixed selection in any order, and takes a round thing's axis where it wants an axis.
3. Tap and hold do what [§2](#2-keys-tap-hold-and-release) says; nothing it does is sticky.
4. If it can be done several ways, it has a hold menu with each way a command, filtered by the selection, running the
   only valid way at once.
5. Anything it infers is pulsed by name in the heads-up place.
6. Any question it asks is in the heads-up place, answered by Escape and Enter.
7. Escape backs out of it one step at a time, and it is one named undo step.
   A tool that stays open shows its panel with Apply and Cancel and their keys, whatever is selected (§8, Open tools).
8. Its text is from labels that can be translated, a hold menu's with their letters marked in the label.
9. The layout does not move when it appears, is disabled, or goes.
10. A tool that makes something from inputs lives as [§11](#11-tools-open-set-up-show-confirm) says: offered by the
    selection, set up from it, showing its result, confirmed by Enter or Apply, cancelled whole by Escape.
11. If it adds a row to the elements list, it passes the [Object model checklist](#checklist-for-every-new-tool).
12. In any inspector it adds to, its controls come before what it shows to read ([§13](#13-inspectors-and-context)).
13. It shows no context that is already shown on screen ([§13](#13-inspectors-and-context)).
14. It joins [§14](#14-what-a-selection-offers)'s matrix: every selection holding its inputs offers it, no other does.
15. What it makes goes where [§15](#15-what-is-made-goes-where-it-belongs) says: as narrowly as its selection allows,
    after what it depends on.

## 13. Inspectors and context

- **Controls before calculations**. In every
  inspector, everything that edits the selection (its name, fields, choices, switches, its material, its links) comes
  first, and what is read but not edited (sizes measured, areas, centres, axes, counts, what it acts on) comes under
  all of it. A face picked shows its feature's controls and the face's Material, then the face's sizes, Area and
  Perimeter; a flat round face its Centre and Normal too. A curved face shows no Diameter, Centre or Axis: its Radius
  says it (report 673). A volume, a composite element, a feature or several picked read their Volume, or a cut what
  it Cuts, last (report 674). Each read-only value is a `ReadRow`, tagged as a reading; InspectorOrderTest picks
  every kind of thing in the sample model and fails where any control stands under a reading. Links that only pick
  something else (a face an edge lies on) are not controls.
- **The path at the top of the view says where you are** (`Breadcrumbs`): each level from the document or part down to
  what is edited, the last one standing out; a click on a level goes out to it, as Escape goes out one. Beside it,
  while something is isolated, is the pill that ends the isolation (WindowContentTest, OperationContextTest).
- **A panel's header adds only to what the panel lists**. Beside its title, a panel's header has only the one plus that
  adds to what it lists: the elements panel's plus offers Add part and Add assembly (an element holding what is put in
  it, at the top of the part). New drawing is on its key and in the palette.
- **The hamburger holds files and the app** (replacing her 2026-11-16 placement of New drawing and
  Add part there): the host's own New, Open, Save, Save as and Close, then dittoCAD's under its name: Save as
  project…, Export, Print; the imports; then the host's Preferences and Report bug / feedback, the latter also on the start tab. Quick search is on the title bar. Nothing that is on
  the title bar already (Undo, Redo, the Start tab), and
  nothing that models (a solid, construction geometry, a sketch, an element, a part, a drawing, Delete, a view
  command): those are on the toolbar, in hold menus, beside the selection, on their keys and in the palette. With no
  document in front, as on the start tab, it lists only what runs there: Save, Export, Print and
  the like are not shown, never shown greyed (AppMenuTest).

- **A list of items, each deleted on its own** (reports 584, 672). A list has a heading (a face's "Face adjustments").
  Each item is a block a shade above the panel, with no outline, headed by its title, with a cross alone to delete it
  at the title's end, named Delete by its tooltip; its own rows follow inside it, and items stand a small gap apart.
  Every such list is drawn by the same shared part (ImportedSolidTest, FaceAttributeItemsTest;
  FaceAdjustmentsFitTest).
- **A value or a name in an inspector is shown whole** (2026-12-13). Rows are laid out by measuring what they show,
  never by fixed shares: a point's x, y and z stand beside the label where all three fit, else on the line under it
  across the row, else each on its own line (`XyzField`); a select field's choice wraps onto another line rather than
  end in "…" (`SelectField`). A tooltip is no substitute for a value cut short (FaceAdjustmentsFitTest, at three
  widths).
- **A section is a panel of its own.** What an inspector shows stands in panels one under another, each headed in the
  accent, folded by one press on its heading. A heading's buttons (Parameters' +) stand at its end, before the arrow;
  an empty panel shows its heading alone (InspectorLooksTest).
- **A list in a panel is the shared one.** Links, constraints, face rotations and locations, joints, the volumes
  a cut acts on, a drawing's dimensions, changed files and commits are `ItemList`s of `ListItem`s, never pieces drawn here: a
  name that goes somewhere is `onFollow`, what is wrong with one `wrong`, its rows `settings`, a button at its end `trail`.
  A parameter's row is the shared `RangeRow`: no card, and only its controls take a press. The sliders button opens its
  least and most values under its value, coloured once one is set and yellow while the value is past one; a drag stops
  at either, typing goes past; the cross removes it. A double click on its name, F2 or its menu renames it (RenameTest,
  ParameterRangeTest). A failure said in a panel is the shared `NoticeBar` (ProblemsReadableTest).
- **An element's constraints come after its fields** (report 191). The constraints an element holds, a prism's
  Regular among them, stand under one Constraints heading after every field of its own, so no field reads as a
  constraint and the section ends where the next heading or the panel does (ConstraintsSectionEndsTest).
- **Every divider is one of two rules**. A line across a panel or a menu is `Rule`, as wide as
  what holds it; a line between a bar's groups of buttons is `UprightRule`, as tall as a bar's button, or as tall as the panes it
  parts. Both are one
  pixel of the outline colour; no file draws a divider of its own (ValueTextTest).
- **Picks name what they belong to**. One face, edge or vertex picked, or several on one volume, is
  titled by what it is or how many, then "of" what it belongs to, a link that selects it ("3 edges of block"); never
  "on 1 volume", never with no owner. A face picked shows its face adjustments too, each card's title linking its face.
- **Every problem can be read wherever it shows** (report 694). The status line's count opens the list of problems,
  each its failure card; a row's error icon and a marker on the model say the failure in full on their tooltips; the
  inspector of what has a problem (the feature, its element, its volume) has its card at its foot. A problem found in
  what a feature made is that feature's, the feature that made the face it is about, never the volume's first maker,
  and its card says "Problem in", not "failed", where the feature was made.
- **A failure says where by lighting it, never by numbers** (UX-33). A face a failure cannot name in words (a file's
  face, a numbered side, a fillet's face) is "face A", "face B", the same letter wherever it says it, and the letter is
  drawn on the face, beside the marker where the marker stands on it, while the card shows (over the model, or in the
  inspector with what failed picked). A face named in words (top of "block") stays so. A face no longer there is
  named only in words, or not at all, since nothing can show it. A move says "cut" or "extended" by the size the
  inspector shows, never a signed distance (FailureLettersTest, `failure-letters`).
- **Enter edits what is picked**, whatever kind of pick it is. On what has an edit context Enter
  opens it; on what has none, as a face, it opens the size of its first handle to type, as a tap on that handle does,
  which clicking off takes and Escape puts back; edges, vertices, picks of several kinds and a volume, which show no
  handle of their own, open the one thing they belong to, as one level up of them is. It never answers with a message
  that Edit does not apply (`EnterEditsEveryPickTest`, `DeselectTakesTypedValueTest`).
- **Every menu is the app's**. A menu the platform gives, as a text field's Cut, Copy, Paste and
  Select all, works as the platform's does and is drawn in the app's menu colours (`PlatformMenus`), never white.
- **One selector for one thing** (report 672). Choosing one of the part's things (a plane, an axis, a path) is one
  select field, the same for every tool that reads one (a mirror's plane, a cut's, a draft's neutral plane): it shows what is chosen, and its list holds every option, the chosen one ticked, and last, where the
  thing can be picked on the model, "Pick ... on the model", after which the field says it waits. What is chosen is
  shown whole, on more lines where it is long. No button beside it, and no row of pills for a choice of things
  (`SelectField`).
- **A reference is picked where it is** (2026-12-13). A field that takes one thing of the model, as a face rotation's
  Axis, is a pick field (`ReferenceField`), as every CAD's selection box is: it shows what is picked, whole; a click on it
  waits for the pick on the model, the field outlined in the accent and saying what it waits for (the heads-up place
  says it too; no tool head is put above it, so nothing in the panel moves), and the pick, another click or Escape ends
  that. Never a list to choose from. What has no place to click on the model, the model's X, Y and
  Z, are buttons at the field's end (FaceAdjustmentsInspectorTest).
- **A switch says what it does** (report 672). An on/off setting is a switch named for what on does ("Separate
  volumes"), with a tooltip saying it in a sentence, never a pair of pills whose words need explaining. It stands
  beside what it belongs to (Separate volumes right under a cut's Type) and only where it can do something: Separate
  volumes on cuts, intersections and cutting planes, never on what adds; a new cut has it on.
- **Coordinates carry their unit once** (report 675): "90, -18, 0 mm", never a unit after every number
  (`Notation.coordinates`).

## 14. What a selection offers

The action bar offers, for what is selected, **every action that acts on it and no other**. An action that would
ignore part of the selection (a fillet with a vertex picked too) or do nothing useful with it (rotating two points) is
not offered; an action whose inputs are all picked is, whatever the order they were picked in. Two points offer a line
through them, three a plane, three or more their centroid; a round thing offers its axis and centre; a face offers to be
moved, sketched on, cut with and built from; two planes offer where they meet, or midway between them; whole volumes
offer Move, Rotate and Cut, and two points Move point to point. Scale alone acts on a volume and is kept off the bar,
in its right-click menu: the bar offers what a design is built with, and a scale is a repair
([Open tools](#open-tools)). A volume with a face, an edge or construction
geometry picked beside it offers what takes both: Mirror in a flat face or plane, Pattern along an edge, a line or an
axis, Cut with a flat face or plane; Move, Group and Delete, which would leave the pick beside it out, are not offered.

**An image is not material**: it offers neither Cut nor Scale by a factor, and nothing is built from it but a sketch.
**Sketch on it** draws on what the image lies on and links to that, so deleting the image leaves the sketch as it is;
only an image that lies on nothing carries the sketch itself.

**Profiles picked together offer every sweep that takes them**. Sketches whole, regions of them and
flat faces of the model are profiles however each was picked: a face or an edge clicked with Ctrl beside a sketch, or a
sketch's row or region clicked with Ctrl beside faces, is kept with the rest. Several of them offer Extrude, Revolve
and Sweep, each made of every profile in one step to undo. The tool asks for what is missing: a straight edge picked
with them is the axis they revolve about and edges picked the path they sweep along; with none, each revolves about its
own axis, and a sweep waits for the path clicked next, which every profile then takes. Held by ProfilesTogetherTest.

**A tool that takes profiles shows them all.** When creating or editing an extrusion, cut, revolve, sweep or loft,
every sketch whose eye is on is drawn over the model, even inside a volume or behind a face made from that sketch.
With its eye off a sketch is neither drawn nor picked. A click inside a region picks that region alone, the one in
front where several overlap. A held press lists the regions and faces there. A click on a sketch's outline picks
the sketch whole while waiting for a profile, for Loft the region there. A tool with one profile switches to the
region clicked in another sketch. Numbers show the order of the profiles picked. Held by ProfilePickingTest.

**A loft runs through the profiles picked together.** Two or more sketches, regions and flat faces, with no edge beside
them, offer Loft, which makes one volume through them all; two faces that share an edge do not, as nothing runs between
them. Parallel profiles are run through by where they lie, however they were picked; others in the order picked. It opens
as a tool: every sketch's regions are drawn over the model, and a click on one, or on a flat face, adds it or takes it
out. Each region is a profile of its own, two of one sketch too, with a profile in another plane between them; two next
to each other in one plane are refused, as nothing runs between them. A sketch picked whole that has several regions is
narrowed to the one clicked. On the model each profile is numbered in that order, at the top of its outline. Its
inspector lists its profiles in order, each put earlier or later or taken out. Held by LoftToolTest.

**A selected sketch's points are picked as vertices are** (CON-03). While a sketch is selected and not open, its points
are drawn as small dots over the model; a click within a vertex's reach of one picks that point in place of the region
it is in, Ctrl or Shift adding or taking out another, the last taken out leaving the sketch selected. Construction ways
take them as they take any point, and what they make is tied to the sketch's points. A point drawn on a handle (the
sketch's own move handle at its origin) is lit and picked there, not the handle, whose rest still grabs it. Held by
SketchPointPicksTest.

**Every action takes the whole selection**. An action that acts on one thing picked acts on several
picked together, however they were picked: rows of the elements panel, volumes or faces on the model, parts of the
document; done to each, it is one step to undo (`Session.oneStep`). Actions read the selection one thing at a time
through one path, `Selection.items`, never by matching a single pick, so none can act on one thing alone by accident.
Delete takes everything picked at once (`Session.deletion`). `MultiSelectionCommandsTest` runs every selection command
on two things alone and on both together; a command that acts on each but not on both fails it. The few that act on
one thing by their nature are listed there, each with why: Edit opens one editor, Rename names one thing, Convert to
code writes one code element, and Material opens one part's material. Copy, Duplicate and Copy as instance copy each
thing picked as they copy one alone, as one step, and pick everything they made.

Three places offer commands, each only what applies where it is:

- **In an open sketch** the action bar always shows Extrude, Cut, Revolve, Sweep and Finish. With little room between the
  panels the constraints go under More first, then the last drawing tools one by one (BarWidthTest).
- **The action bar** holds what acts on the selection's shape, its tools alone ("slick"). What every selection can do
  (Hide, Isolated view, Frame selection, Duplicate, Delete) is in the menu and on its keys; whoever wants buttons for those
  chooses "clicky" on the first run or in Preferences, Interface, and they stand at the bar's end, Delete last in red
  (ClickyBarTest). Not on it either way: what sets what the inspector
  already sets (Rename, its Name; Material; Make cutting plane or plain plane, its Type), copies and instances
  (Copy as instance), and one-off conversions (Convert to code, Unlink, Separate by element, Clone for each
  interaction, Keep pieces together, Open its document), and files written of what is picked
  (Send to slicer, Export mesh…, for parts and assemblies, one or several, or the document with nothing picked).
- **The right-click menu** holds the bar's actions and all of those, for what was clicked, in one order everywhere, a
  line between two groups: the tools, what it is and what is made of it, how it is looked at, where it is sent, and
  Delete last, alone. Construction, which few tools take, has one group and Delete (`menuOrder`, ContextMenuTest).
- **The palette** (`Ctrl+Space`, the host's quick search) lists every command that can run now and no other: nothing
  greyed out. On the start tab that is the window's own commands (New document, Open, Settings), never Add part, Undo,
  Save or Export.
- **Keys only**: Move up and Move down (Alt+Up, Alt+Down) are on neither the bar nor the menu; the palette has them
  while they can run.
- **Fillet or chamfer is one tool.** The bar and the menu offer it once; its panel's Shape switches between the two,
  and the element's type, icon and name follow, unless it was named by hand. Fillet and Chamfer each keep a key and a
  place in the palette, opening the tool in that shape (BlendCommandTest).
- **Whole volumes** are not offered it beside them; edges and faces are. Rounding every edge of a volume is reached
  from the palette and its key. Shell is offered beside a volume, a body or an element whole, which it hollows closed
  all round (regression case 645).

Each is a property of the command (`inBar`, `offeredFor`, `Commands.FOR_ANY_SELECTION`), the same for every selection; MenuFitTest holds the
menu and the palette, this table the bar.

What is offered is held by SelectionOffersTest, which picks each row below in a model and checks the bar offers
exactly what the row lists; the test also checks this table is its own matrix, so neither changes without the other.
A new action joins the row of every selection it acts on, and a new kind of selection joins as a row.

| Selection | Offers |
|---|---|
| 1 vertex | Line through point, Point at vertex, Create plane from ..., Add box, Add cylinder, Add prism, Cut with a box, Add a box onto it |
| 2 vertices | Line from 2 points, Point at midpoint, Move point to point, Swap roles, Create plane from ... |
| 3 vertices | Plane from 3 points, Point at centroid |
| 4 vertices | Point at centroid |
| 1 construction point | Suppress, Lock, Combine, Move, Line through point, Create plane from ..., Create point from ..., Add box, Add cylinder, Add prism, Cut with a box, Add a box onto it |
| 2 construction points | Line from 2 points, Point at midpoint, Create plane from ... |
| 3 construction points | Plane from 3 points, Point at centroid |
| vertex and construction point | Line from 2 points, Point at midpoint, Create plane from ... |
| 1 straight edge | Edit, Dissolve, Fillet or chamfer, Line along edge, Point at midpoint, Plane at angle about line, Point along edge |
| 2 straight edges meeting | Edit, Dissolve, Fillet or chamfer, Plane through 2 lines, Create line from ... |
| 2 straight edges apart, not in one plane | Edit, Dissolve, Fillet or chamfer, Create plane from ..., Create line from ... |
| circle edge | Edit, Fillet or chamfer, Line from circle, Point at centre, Plane of circle, Point along edge, Add box, Add cylinder, Add prism, Cut with a box, Add a box onto it |
| straight edge and vertex off it | Plane through line and point, Plane normal to line at point, Point at centroid, Line normal to line at point, Line parallel through point |
| flat face | Edit, Dissolve, Select the element that made it, Fillet or chamfer, Shell, Draft, Cut with this face, Move, Plane on face, Point at centroid, Sketch on it, Extrude, Cut, Sweep, Rotate, Create line from ..., Revolve, Add box, Add cylinder, Add prism, Cut with a box, Add a box onto it |
| 2 flat faces meeting | Edit, Dissolve, Select the element that made it, Fillet or chamfer, Shell, Draft, Move face, Rotate face, Make parallel, Swap roles, Line where 2 planes meet, Point at centroid, Cut, Plane midway between 2 planes, Extrude, Revolve, Sweep |
| 2 parallel flat faces | Edit, Dissolve, Select the element that made it, Fillet or chamfer, Shell, Draft, Move face, Link distance, Swap roles, Make coincident, Plane midway between 2 planes, Point at centroid, Cut, Create line from ..., Extrude, Revolve, Sweep, Loft |
| 3 flat faces meeting | Edit, Dissolve, Select the element that made it, Fillet or chamfer, Shell, Draft, Move face, Point at centroid, Point where 3 planes meet, Cut, Extrude, Revolve, Sweep |
| cylindrical face | Edit, Dissolve, Select the element that made it, Fillet or chamfer, Shell, Draft, Move, Line from cylinder, Point at centre, Cut, Create plane from ... |
| flat and cylindrical face | Edit, Dissolve, Fillet or chamfer, Shell, Draft, Move face, Rotate face, Make tangent, Swap roles, Point at centroid, Cut |
| flat face and vertex | Plane parallel through point, Point at centroid, Line normal to plane at point, Add box, Add cylinder, Add prism, Cut with a box, Add a box onto it |
| construction plane | Suppress, Lock, Combine, Move, Rotate, Sketch on it, Plane offset from plane, Create line from ..., Create point from ... |
| image | Suppress, Lock, Combine, Move, Rotate, Scale by dimension, Sketch on it |
| 2 construction planes meeting | Line where 2 planes meet, Plane midway between 2 planes, Create point from ... |
| 2 parallel construction planes | Plane midway between 2 planes, Create line from ..., Create point from ... |
| 3 construction planes meeting | Point where 3 planes meet |
| construction plane and flat face | Line where 2 planes meet, Cut, Plane midway between 2 planes, Create point from ... |
| construction line | Suppress, Lock, Combine, Move, Rotate, Plane at angle about line, Create line from ..., Create point from ... |
| construction line and plane | Point where line meets plane |
| construction line and point | Plane through line and point, Plane normal to line at point, Line normal to line at point, Line parallel through point |
| construction line and flat face | Point where line meets plane |
| construction plane and point | Plane parallel through point, Line normal to plane at point |
| volume | Edit, Combine, Select the element that made it, Pattern, Mirror, Move, Rotate, Shell, Cut, Set origin |
| extrusion | Suppress, Lock, Edit, Combine, Pattern, Mirror, Move, Rotate, Shell, Cut, Set origin |
| volume and flat face | Select the element that made it, Cut, Pattern, Mirror |
| volume and cylindrical face | Select the element that made it, Pattern |
| volume and straight edge | Select the element that made it, Pattern |
| volume and construction plane | Suppress, Lock, Edit, Combine, Cut, Mirror |
| volume and construction line | Suppress, Lock, Edit, Combine, Pattern |
| 2 volumes | Suppress, Lock, Edit, Combine, Ungroup, Cut, Move, Rotate |
| flat face and straight edge | Edit, Fillet or chamfer, Rotate face, Point at centroid, Point where line meets plane, Extrude, Revolve, Sweep |
| sketch | Suppress, Lock, Edit, Combine, Extrude, Cut, Revolve, Sweep |
| element | Edit, Combine, Ungroup, Lock, Move, Rotate, Shell, Cut, Set origin, Pattern, Mirror |
| fillet across elements | Suppress, Lock, Edit, Combine, Shell, Cut, Pattern, Mirror, Move, Rotate |
| part | Lock, Move, Rotate, Cut |
| assembly | Edit |

A part imported from another document, or an assembly of them (report 516), offers what a part or an assembly does, and Open its document on its menu. Its row is marked with the open-in-new mark, which opens its document, and so does its inspector's title, "Imported from …". Only its name, its place and its parameters change here.

In an open sketch the same holds for its own points (report 532): two points picked offer Line from 2 points and
three Circle through the 3 points on the sketch's bar, drawn through those points so they move with them, offered only while
the points alone are picked and the drawing is possible (SketchPointDrawingTest).

Measures are not actions: the distance between two points, or along an edge, shows on the model as a size, typed into
to set it (PickedSpans).

The selection is the input: the bar lists exactly the actions it completes, each one press, and the matrix keeps it so.

## 15. What is made goes where it belongs

The elements panel is a graph of what the model is, not a history of what was done. A feature made on the model
(fillet, chamfer, shell, draft, face move, cut, mirror, pattern, anything a command or tool makes) is placed by
what it acts on, never at the bottom of the part because it came last:

1. **As narrowly as its selection allows.** It goes into the innermost element that holds everything it acts on and
   reads: a fillet of a block's edges goes into the element holding the block, after the block; one of edges on two
   elements goes into the element holding both; one on the part's own volumes stays at the part's level.
2. **After what it depends on.** It applies after every feature that made or changed what it acts on. A fillet of an
   edge a cut outside the element has changed goes where the cut is, after it, since an element is made whole before
   anything outside it applies.
3. **Wherever it was asked for.** With nothing open for editing, or an element around the place open, the place is
   the same and nothing more is opened; an element open for editing that the place lies outside gives way to the
   place, which opens.
4. **A row's place stays the user's say.** A row dragged elsewhere afterwards stays where it was put.
5. **Every row is placed alike** (regression case 458). A row that takes no place in the order, as a sketch, stands right
   after what it builds on (a sketch on a face after the volume making it) and before what builds on it; one that
   builds on nothing listed, as a sketch on a base plane, right before what builds on it, else at the end of its
   level, never at the top; one lying in another, as a sketch in a sketch, right after it and a step in. A row dropped
   on another row's top or bottom third goes beside it, as a sibling; only a row's middle third takes it in, and only
   where it can lie there (an element takes anything, a sketch a sketch). A drop that would put a row before what it
   builds on, or after what builds on it, is refused, and the place says why (RowsByDependencyTest).
6. **Separate by element** (regression case 452). A fillet, chamfer, shell or draft whose edges or faces lie in more than
   one element is offered Separate by element on its menu: it becomes one of its kind in each element, each placed
   there as point 1 says, all reading one new parameter for the size they are made around, so a value typed into
   either, or a drag of either, changes all. The geometry does not change (SeparateByElementTest).
7. **Clone for each interaction** (report 451; 2026-11-18). Any
   feature that acts on more than one volume, an add, cut or intersection, a fillet or a chamfer alike, at one level
   or several, is offered Clone for each interaction on its menu, by the one path: it acts on the first volume alone,
   in the element nearest it, and a linked copy of it, straight after it, acts on each other volume alone, in the
   element nearest that one, as point 1 places each. Every one stands where the feature stood and names what it makes
   as the feature did, so no geometry, face, edge or link changes (it changes nothing), and an edit of
   any is made on all. Unlink on a copy makes it a feature of its own, where it stood (CloneForEachTest,
   CloneChangesNothingTest).
8. **The hierarchy stays coherent** (2026-11-20). Every row added or moved stands right after the last of what it
   builds on, with no unrelated row between them: an extension of a block right after the block, not after another
   block made later. Where two rows have nothing to do with each other, the order they apply in is no dependency and
   does not part a row from what it builds on. A row that acts on several still comes after all of them
   (CoherentRowsTest). A construction made from picked model geometry (a point at a corner, a round face's centre or
   where three faces meet, a line where two faces meet, a plane through two edges or of a circle) is linked to it,
   follows it and stands after what made it (LinkedConstructionsTest). The setting "Rows that build on nothing at the
   top" (Modelling, off by default) lists a row that builds on nothing there, as a sketch on a base plane, at the top
   of its level instead of where it was made.
9. **A row's place speaks for itself** (regression case 529). No row carries words about where it stands ("placed
   before ..."): its place in the list says that, and words give nothing to act on. A problem a row shows names
   something the user can see and says what to do about it; a drop that is refused says why at the drop.

A feature that acts on whatever its volume meets when it applies, as a cut with no listed targets, is made where it
was asked for. Model `ScopedPlacementTest` (one element's block, blocks of two elements, a block three elements deep,
a block a cut outside its element has changed), app `ScopedFeaturesTest` (fillet, chamfer and shell by the commands).

## 16. File pickers

Every file or directory dittoCAD asks for (Open, Save, Save as, Save as project, Export, Import, a theme, a directory
to export into) is asked by the shared `FilePicker`, drawn in dittoCAD's own window over everything else, never the
system's dialog: the same layout, keys and behaviour as in every other app of the design. `NoSystemFileDialogsTest`
fails any module that uses a system file dialog (AWT's, Swing's, Windows' or a native library's). The picker itself is
never drawn or changed here; what it lacks is asked of the shared library. What dittoCAD gives it (`FileQuestions`):

- **What is asked for**: the files' types with their words, where it starts, the name to save as, whether several may
  be chosen. Export asks for the format in its own panel first.
- **A project is saved into a directory of its name.** Save as project makes it where there is none; one that is there
  and empty, or holds only git's files, is saved into, and any other opens to be looked in, so a project never lands
  among files of something else. Save as offers the project as a type beside the document's own (FileQuestionsTest).
- **Save as project** adds **Set up git** at the foot, which reveals a **Repository URL** field (`.git` URLs and
  `https` web links) to start git and set `origin` in the saved project's directory.
- **A file is never replaced unasked**, and a new document is made at once: where it goes is asked by its first save.
- **Closing gives the keyboard back.** However the picker closes, the window's shortcuts act at once.
- **It is modal, as every dialog is.** While one shows, the keymap, a tool's keys and holds, a question's answers and
  the window's back and forward run nothing, by whatever path a key arrives (ModalKeysTest).
- **Checked in the real window.** `--window-check --ui-edit file-pickers` saves, saves over, exports, chooses a
  directory and opens, all by keys, in the off-screen window, and saves each picker's picture.

The browser's app is apart: a page cannot read the disk, and the browser hands it a file only through its own file
picker or a drop. Its Open is a dialog as every other. It leads with one place for a file from the computer: a dashed
area saying **Drop a file here**, the types Open takes under it, and **Choose a file on this computer** (the browser's
picker, for those types). Under it, the files **kept in this browser**, each with its icon, one click opening it; with
none kept, that list is left out rather than said to be empty. A file dropped anywhere on the page answers Open, and
one of another type is refused under the area saying why. Dropped while nothing asks, files open as Open opens them, a
hint over the page saying so while they are dragged. A file from the computer is kept in the browser under its own
name, numbered where the name is taken, never over one kept there.

**An image is placed by dropping its file on the model**, or by **Import image…**, in the desktop app and the browser
alike (PNG, JPEG, WebP, GIF, BMP):

- **The place shows before the drop.** While the file is held over the model, an empty dashed frame shows where it will
  lie and how large, with what it will lie on: "Place image on face", "Place image on XY plane". It lies on the flat
  face under the pointer, else on the principal plane turned most to the eye. Over the start page it makes a new
  document. A browser that does not say which file is held shows no frame, only "Place in the document"; a file
  dittoCAD cannot read shows none either, and says which.
- **The command needs no pointer**: the image lies on the selected flat face or plane, else at the middle of the view.
- **It is linked to the plane it lies on** as anything placed on one is, and moves and turns within it. Its name is the
  file's, without the ending; a photo stands the way its file says is up.
- **Width and Height keep the proportions**: typing either sets the other, and the one typed is kept as typed.
- **Scale by dimension** (S, the action bar, its inspector) gives it its true size: a line is drawn on it as the sketch's line
  tool draws one, a click at each end, and its real length typed. The image is sized about its middle, the line staying on
  its spots. It is an [open tool](#open-tools): one line, nothing snaps, either end can be dragged after, Enter or a click
  on nothing applies it as one step, and Escape in the length puts back what was typed before it closes the tool. The
  line is gone with the tool, never an element or a sketch (ImageScaleTest).
- **A sketch open on its plane is drawn over it**: the image shows at full strength, before the faded part, and clicks go
  to the sketch.
- **Large images cost nothing while the view turns**: the pixels go to the GPU once (ImagePictureTest), and reading and
  saving them never holds the window (ImagesTest).

**A project in a repository on GitHub** is worked on without git, in the browser and on every desktop alike:

- **Open from GitHub…** (start page, menu, under Open…) opens a project there; **Connect repository…** (menu) and
  **Project on GitHub…** among the types of Save as save the document in front into one. All are left out where signing
  in is not offered, never shown to fail.
- **GitHub's own page grants access**, to the repositories ticked there; what works on one can reach no other. dittoCAD
  never shows or asks for a key, a token or a password.
- **A person signs in once.** The browser's cookie or the system's credential store keeps it, never a file, until
  Disconnect. GitHub is asked again only where that has ended, and when something needs it: opening, saving and staging
  need no access, once a project was read here.
- **A save is no commit.** Saves stay on this computer or in this browser until they are committed in the Git panel; a
  commit is on GitHub at once, so there is no Push. Where both sides changed a file, one is chosen in the panel.
- **Branches are GitHub's own**: made, renamed, merged and deleted there at once, for everyone. Going to another brings
  the changes along, or asks to commit or discard them where a file differs there; there is no stash. A merge or a revert
  that needs no choice is committed at once. Else each file changed on both sides shows each value as Ours and Theirs, and
  one side is chosen, and the commit finishes the merge or revert; until then either is aborted. The main branch is
  neither renamed nor deleted, as GitHub leaves that to the repository's owners (BranchesTest).
- **A repository is no element.** Where a project is belongs to the project's place, as a directory does: nothing of it
  is a row, an element or a stored kind.
- **No address but our own** and GitHub's shows while signing in. Domains are settings, never code (GitHubUiTest,
  EndpointTest).

## 17. Saves and crashes

- **A save is all or nothing.** A project's save leaves every one of its files as it was or as saved. One that fails
  puts back what it changed and says why, naming any file it could not. One cut off by a kill or a power cut is settled
  the next time the project is opened or saved: finished where every new file was on the disk already, else undone
  (`ProjectSave`). A saved file is flushed to the disk before the save says it is done.
- **Unsaved work outlives a crash.** Each document with work unsaved, a file or a project, has a copy written every
  minute it changed in, under `~/.dittocad`, never beside the document. The next start offers it back in one bar: open
  it, one step to undo back to what was saved, or let it go. Saving, closing or quitting takes the copy away.
- **One window, one work.** A window never offers what another still has open, and what several offer goes to the first
  that opens it. Work that cannot be opened is kept, and where it is is said.

## What is still to build

Nothing from the reference list of 2026-11-16 is left to build; new items join here as they come. The distance between
any two picks is drawn on the model, edges within their ends and faces within their edges (`LeastBetweenTest`).


## Localization

Every word the interface shows lives in `dittocad-ui/src/fluent/strings/<language>/*.ftl`, with English the reference
and a message a language lacks shown in English. Fluent (fluent-kotlin 0.2.0, swappable mode) generates one `Strings`
interface and a compiled class per language; `Language.spoken` is the one in use. A new choice in Settings applies at
once: lists of words (commands, options, names) are getters, never values made once at start. Languages:
English, German, Swedish, Simplified and Traditional Chinese, Japanese, Korean. Terms follow docs/terminology.md in each
language: one word per idea. New text is a message in every language's `interface.ftl`, never a literal in code. What the model and the kernel say
when something cannot be made stays English in their code and is said in the language spoken by `FailureWords`, from
the sentences in `problems.ftl` (`PROBLEM_CATALOGUE`): a new sentence there needs its message in every language, and
`ProblemCatalogueTest` fails for one that has none.
