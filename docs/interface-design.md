# dittoCAD interface design (M2)

The design the interface is rebuilt to, before it is built (plan §7, §12 M2). It follows the manifesto (§4, §5, §7),
the reference decisions (one app on every platform, composable elements edited in place, production grade, nothing
faked) and, where those do not decide, this layout: panels floating over a viewport that fills the window.
Drafted 2026-11-08 for the reference review; nothing here is built until it is agreed.

## Principles

- **One environment.** No workspaces, no ribbon of tool categories, no modes that hide the rest of the app. What a
  selection or the element being edited allows is offered where it is, and every command is in the palette.
- **The model is the interface.** Sizes, angles and clearances are drawn on the geometry and edited there; panels hold
  what has no place on the geometry.
- **Keyboard first, pointer complete.** Every action is a command with a stable id and a key that can be rebound; every
  command can also be reached by pointer from where it applies.
- **The same conventions everywhere.** One way to enter a number, an expression or a unit; one way to select, preview,
  confirm and undo; one way failures are shown.
- **Calm.** No dialogs that block the model, no toasts for routine events, nothing moves unless the user moves it.
- **One look, one meaning** (owner, 2026-11-09). Each way of drawing means one thing everywhere: stripes mean
  a face hidden behind something or seen from behind, and nothing else. What is selected is tinted in the accent where
  it is seen, lightly for a volume, element or part selected whole, so it still reads shaded, and striped only where it
  is hidden; a tool volume is shaded and see-through, as the model is.
- **Good UX does not have to explain itself** (owner, 2026-11-09). No
  tooltip, note or hint tells the user how to use a control or what keys do: what a thing does shows by what it is
  and how it answers. A tooltip names an icon-only button, and says nothing more.
- **Heads-up while interacting** (owner, 2026-11-09). What an interaction has to say while it lasts
  shows large, at one fixed heads-up place at the top of the viewport, and goes when the interaction ends: the size a
  drag sets, the mode it is in, what a click will do. On the model, the interaction draws only what it changes, as
  dimensions are drawn everywhere else.
- **Nothing turns about empty space** (owner, 2026-11-09). The view turns about the middle of what is selected, or about
  where the view's centre meets the model, else the XY plane, as the view menu chooses; that point stays where it is on
  the screen.
- **Cut, never subtract** (owner, 2026-11-09). Taking material
  away is a cut, whatever does it; a slice is a cut with a plane, or a plane from a face, not a different thing.
- **Nothing is in a layout fight.** A handle and its face's area each have one place, the area on the tail side of the
  handle; a size goes where its line is over empty space first, then another body, then another face of its own body,
  over the picked face last, and lies in the picked face's plane unless the face is seen nearly edge-on; then it is set
  off square to its line, on the side the face looks out of the part, never on the part or its edge (owner report
  112). A size's text slides along its line off a handle in its way. A size too short on the screen to read, or seen
  nearly end on, is not drawn.
- **The action bar follows the edit context; a right-click menu follows its item** (owner, 2026-11-10). The bar offers
  what the part, the element, a cut's own context or the sketch open allows; a menu offers only what acts on what it
  was opened on, and on empty space the view's commands and what can be made there. Nothing appears where it does not
  apply.
- **The layout never shifts with what the content holds** (owner, 2026-11-09). A row, a panel or
  a bar keeps its place whatever is beside it or in it: in the elements panel every row at a level stands in the same
  place, and an element's fold button sits in the room left of its icon, which every row has.
- **Standard behaviour everywhere, for everything** (owner, 2026-11-09). Selecting what a field holds when it is
  focused, renaming in place (a slow second click or F2), dragging to reorder, showing and hiding, and priority hold in
  every list and field and for every kind of element, a composed element included: nothing is special-cased, and no case
  waits to be asked for. The standards in full, with what is still to build, are in [ux-standards.md](ux-standards.md).
  The conventions, each held by a test (the standard-UX audit, 2026-11-11):
  - a new thing opens with its value or name selected, so typing replaces it: LeadingValueTest, ElementOrderTest;
  - F2 renames what is selected, Enter opens it, Escape backs out, Delete deletes it as one undo step, Ctrl+Z and
    Ctrl+Y undo and redo: StandardKeysTest;
  - Enter takes a field's value and Escape puts it back, in every field: ValueKeysTest;
  - leaving a field for anywhere else takes it as Enter does: RenameTest;
  - a double click opens what has an edit context, one level at a time: ClimbingTest;
  - the right button's menu is the item's under the pointer: ContextMenuTest, RenameTest;
  - Escape closes the newest popup wherever the keyboard is: PopupEscapeTest;
  - Ctrl+C and Ctrl+V copy and paste: CopyPiecesTest;
  - Ctrl+A selects everything in the edit context: SelectAllTest;
  - Ctrl+D duplicates what is selected: DuplicateTest;
  - the arrow keys step through the elements panel's rows: RowStepsTest;
  - Tab and Shift+Tab move between the inspector's fields, taking what was typed: TabFieldsTest.
- **Elements, not history** (owner, 2026-11-10). A drag or command edits the element that already defines what it
  changes: an extrusion's face its depth, a cylinder's side its radius, a face a later cut bit into still its maker's. A
  new element is added only when no existing one can take the change, and then it is a thing (an extension, a cut),
  never an operation.
- **Prevent errors rather than report them** (owner, 2026-11-10). What
  would fail is not offered: a handle stops where the model allows, a pick offers only what the command can use, a
  reference follows its target through edits, and a value outside what works cannot be entered. A failure shown is a
  last resort, and each one is a bug to design away.

## Layout

```
┌ title bar ────────────────────────────────────────────────────────────────────────────────────┐
│ icon dittoCAD ≡ │ Bracket ×  Lid ×  +                       Commands  Ctrl+Space   ↶ ↷   – ▢ × │
├───────────────────────────────────────────────────────────────────────────────────────────────┤
│ ┌ elements ─────┐   Part › Bracket › Boss     (breadcrumb while editing in place)  ┌ view ┐   │
│ │ Bracket       │                                                                  │ cube │   │
│ │ ├ ⊕ Plate     │                                                                  └──────┘   │
│ │ ├ ⊕ Boss  ◉   │                    viewport, the whole window                  ┌ inspector ─┐│
│ │ │  ├ ⊕ Disc   │                                                                │ Boss       ││
│ │ │  └ ⊖ Bore   │                 ┌─ actions by the selection ─┐                 │ parameters ││
│ │ └ ⊖ Slots     │                 │ Push/pull  Sketch  Fillet …│                 │ targets    ││
│ └───────────────┘                 └────────────────────────────┘                 │ code       ││
│                                                                                  └────────────┘│
│ ● evaluated in 4 ms · 2 faces selected                                       mm · ±0 · grid 10 │
└───────────────────────────────────────────────────────────────────────────────────────────────┘
```

- **Title bar** (the host's, done): the app's icon and name, the menu, the start page, a tab per open document, the
  command search, undo and redo, the window buttons.
- **Viewport:** fills the window under the title bar. Panels float over it with the theme's rounded corners. A press
  on a panel's heading folds it to its heading or opens it; a drag on it carries the panel anywhere over the viewport,
  where it floats, or docks at the edge it is let go near; its inner edge resizes it. Where each is is kept per user.
  An empty part offers what to start with in the middle of the viewport, dismissable.
- **Elements panel** (left): the part's composition, not a history. Each element lists what it is made of: additive
  volumes (⊕), subtractive volumes (⊖) and further elements, with each one's state (up to date, evaluating, failed with
  its reason), visibility and lock. Order inside an element comes from dependencies, effects and priority (plan §4);
  where order matters it is shown, never a timeline to roll back.
- **Inspector** (right): what is selected, or the element being edited: its parameters and expressions, the volumes
  it acts on, each with a switch that keeps it out wherever the element stands, its code for a code element, its diagnostics. With nothing selected it shows the part:
  its parameters, units and material.
- **View cube** (top right): the camera's orientation, with the axes along its edges in their colours; a
  click turns to a face, an edge or a corner view, and a click on the view already shown turns to the opposite one.
  Looking straight down or up keeps the view's turn about the vertical, to the nearest quarter. While the pointer is
  over the cube, two curved arrows by its top right turn the view a quarter turn about the vertical, the way each
  points, the model turning on the screen the other way. The camera never rolls: Z stays up. A drag carries the cube to
  another corner or the middle of the top or bottom edge.
- **Move handle** (on the model): whatever is selected with an origin of its own (an extrusion of a rectangle or a
  circle, a sketch placed by its own origin, a construction plane or line, a code volume, whose script's zero it is,
  an element, which everything it holds stands from, a part, among the document's parts, a draft's neutral plane, a
  pattern's centre, a principal plane a mirror or a cut names) shows moonshine's move
  gizmo at that origin, one shared handle for all of them:
  an arrow along each of X, Y and Z in the axis's colour, the same length on the screen at any zoom, and a square in
  each plane of two of them, put away as it turns edge on, and at the origin a small cube lying in the model as the
  arrows do. Construction geometry has only the arrows that move what it places: a plane one along its own normal,
  whichever way it faces; a line those square to it; a ray and a point all three. Dragging an arrow moves the
  origin along its axis, a square across its plane, the point across the view and exactly onto any corner or edge of
  something else it comes near, snapping as every handle does, each coordinate drawn live from the axis's zero, as one
  edit that undoes at once. A click on an arrow waits for a target to bring the origin to, any corner, edge or face on
  either side of the origin or in line with it, and opens the coordinate for typing past the arrow's head; a click on
  the cube waits for the place to bring the origin to in all three axes at once. What has no origin of its own (a
  sketched extrusion, which starts on its sketch, a sketch on a face or plane) shows none: never one at a centre.
  Everything in an element or a part is placed from where it stands: an origin, a principal plane, a sketch on one,
  construction geometry; what follows a face follows it wherever it went.
- **Handles** (on the model): every handle is found before anything else in the view, anywhere on it, its arrow's head
  and its foot included, whatever is in front of it; the one under the pointer, or held, lights whole in moonshine's
  highlight. A volume's face handles show near the pointer, as the view menu says, and its move handle whole while the
  pointer is on what it moves, however far its origin stands from it; one under the pointer always shows, and while one
  is dragged the others stay as they were. A drag edits what already defines the thing before it adds anything (owner
  reports 281, 283; the document stores elements, never operations): a picked face drags its maker's size where that
  size moves it, its name on one body, though a later feature trimmed it (an extrusion's depth or sides, a circle's
  radius, a code volume's own handles, a sketched wall); a face moved before drags the face move that moved it. Only a
  face nothing defines that way, a piece one cut split or a piece a cutting plane left, a face of a script without a
  handle there, adds one element, the face moved alone along its normal, its neighbours stretching to meet it, as far as
  they allow (272), on its own body where its name is on several, and that element is the face's from then on: dragging
  it again, or the element's own handle when it is selected, edits it. The face move is a thing, not an operation: an
  extension where the face went out, a cut where it went in, the kind following the sign, with the add and cut icons and
  colours; its inspector has Type (Extend, Cut) and a Distance never negative; its undo steps read "Extend <face>" and
  "Cut <face>". What it leaves is one volume, no seam. A drag sets a parameter only where the element it sizes is the
  only reader of it; a parameter other elements or parameters read stays as it was and the element's own number is set
  instead. The face stays picked as it moves. What a revolve, a pattern or a shell made drags the number that made it,
  one way for every kind (275): an arrow on a face it made, out the way that face goes as the number grows, each
  millimetre along it the number's share: a revolve's angle on its end, up to a whole turn; a pattern's spacing on its
  first copy and its count past its last, along its axis or round it, and short of a whole turn its angle on its last
  copy; a shell's thickness on its walls. The arrow says the number it sets, an angle in degrees, a count whole. A
  fillet or a chamfer has no arrow: its size is set in the inspector. Of a size's two sides the one turned most to the
  eye of those that drag shows, so an extrusion's depth has its handle from every side. A sketch swept while it is seen
  square on turns the view three-quarters about it, from the side it was seen from, so the new volume's depth and its
  handle read at once.
- **Extrude from a face** (Extrude, E, in a picked flat face's actions and right-click menu, the same command that
  sweeps a sketch): a new volume swept out from the face, 10 mm to start, linked
  to the face by how it was made, so it follows the face through edits and waits while an edit makes it vanish; its
  distance drags from its end. Its inspector says what it follows in the part's words. **Unlink**, on such a volume or
  on an element holding one, keeps the outline it sweeps now and lets the face go; offered only where the face is
  there to keep.
- **Links made by snapping** (regression case 289): whenever a handle is snapped to something, a click on it and then on
  a vertex, an edge, a face or a principal plane, or the move handle's origin point dropped on a vertex or an edge,
  the heads-up place asks "Create link?" with Never, No, Always and Yes, and nothing waits on the answer; the next
  edit takes it as No. Always and Never are kept as "Link when snapping" in Settings, General, where they are changed
  back. A link keeps the handle reaching that place, dragged the way it was snapped (the arrow, the origin point's
  three, the size or the extension), as the place moves; it is named by the faces it lies on, so it lasts through
  edits, and a vertex a cut took away is still where its faces' planes meet. Nothing is offered on what the handle
  itself moves. Whatever sets a number a link holds, a drag, a snap, a typed value, its parameter or its script, lets
  the link go and the number stays as set. A link is a dependency like any other (report 315): what its place reads
  applies first, and a snap that would make a cycle offers no link. Its links are listed in its inspector with Unlink,
  and the element's Unlink ends them too.
- **Construction geometry** (over the model): construction planes, lines, rays and points drawn where they pass the
  model, a plane as a see-through sheet painted in depth with the model, hidden where the model is in front of it and
  over what is behind it, with a line where it meets the model, a line dashed across the model, a ray from its point
  with an arrow its way, a point as a dot in a ring; none has an edge where it is drawn to, a plane, a line and a ray
  fading out towards their reach so they read as without end; the selected one and the one under the pointer in the
  accent. Their reach is about the model, as wide each way as most of it, in steps that double, so it moves only when
  the model outgrows it, never while a handle is held. Each is picked with a click, as the model is: a point or a line
  within a few pixels, before a face; a plane wherever its sheet shows, by the one fade that draws it, where it is in
  front of the model, never through it. Construction geometry shows only while its part is edited, in the context of
  the element that holds it or one inside it, and hides and shows from its row, its element's and its part's, and
  with Hide, Isolate and Show all, as any volume does; its rows carry its kind's icon in yellow. The action bar and the right button's menu add a plane, a line, a ray or a point,
  placed from what is picked where it places one (a flat face or three points for a plane, a straight edge along an
  axis or a point for a line or ray, a point for a point), else at the origin, by the numbers read off the geometry
  now. A line runs both ways or, as a ray, along or against its axis; a plane through three points edits its points.
  An extrusion runs up to a construction plane, or up to a flat face picked in the view, which it follows.
- **Status line** (bottom): evaluation state and time, the selection in words, the units, problems with a click to
  the first, and at its right end the eye: the view menu (orthographic, perspective, or perspective with ortho faces,
  the default; overall sizes or every edge's; what the view turns about; reset the view).

## Editing in place

- A document is an assembly of parts, and everything made is in a part. A new document starts in its one part. The
  part being edited is what selection reaches; the other parts stay drawn, dimmed and fixed. Escape out of a part, or a
  click on the document in the breadcrumb, looks at the document whole: there a click picks a part as a whole, on the
  model or in the elements panel, and a double click opens it.
- Parts are joined by their faces, with the document looked at whole: a click on a face picks its part whole, and a
  face of another part added to it (Shift) picks the two faces; Make joint holds them as their shapes suggest, two flat faces
  mated against each other, two round faces on one axis, a round face resting on a flat one, any other two running
  the same way (perpendicular and fixed, two parts held as one, are chosen in the joints list), and the parts are placed
  at once so it holds, the first part staying put. The document's inspector lists its joints: how each holds, which
  can be changed, its distance or angle where it holds one, why where it cannot, and a way to remove it. Parts are
  placed anew whenever one changes, so a joint holds through any edit. A drag that starts on a part picked whole moves
  it, as near the pointer as its joints let it, the parts joined to it following as they must, one edit in all: a pin
  in a hole slides and turns on its axis; a part no joint holds goes where it is dragged. The first part, and the part
  last edited, from which the rest are drawn, are not dragged. A part let go with a flat face lying against another
  part's, facing it, or a round face on another's axis, is offered that joint over the model (Make joint or Not now),
  never made unasked. Add stops, on the same two picked faces, keeps them within
  stops as parts are dragged: where the second runs square to the first, flat face, how far it may lie from it (a
  slider's travel), else how far apart they may turn (a hinge's swing), its From and To typed in the joints list; Moves holds
  them at a size typed between (a hinge set to an angle, a slider to a travel), and Sweep runs the parts from one stop
  to the other and back, leaving them as they were. A joint's ends are faces, or the origin of a part or of one of its
  elements, chosen in the list; two parts picked whole are held as one at their origins. A
  part picked whole says how it can still move, in its inspector and over it on the model: held fast, free of every
  joint, or the ways it slides and turns, drawn on it as an arrow along each way it slides and an arc round each axis
  it turns about. Where placed parts take up the same space, the overlap is drawn see-through in red with
  the document looked at whole, out of the pointer's reach, and said in the document's inspector and each colliding
  part's, with how much space they share; it is found again once a drag ends, not at each step of it.
- Double-click an element, in the viewport or the panel, or press its edit button: it opens where it is. The rest of
  the part stays drawn, dimmed and fixed; the breadcrumb at the top of the viewport says where editing is
  (Bracket › Part 1 › Boss, shown while an element is open or the document has several parts); Escape or a click on
  the breadcrumb goes back up.
- Inside an element, its volumes and elements are what selection reaches; new volumes are added from the palette or
  the selection's actions (a sketch on a face, then push/pull; a primitive; code).
- A volume or an element moves into another element by dragging its row onto that element's row in the elements
  panel, and back to the part's own level onto the part's row. In the panel, what is inside an element stands one step
  right of it.
- A cut, add or intersection opens in its own context the same way, from a face it made or its row: what it changed
  is drawn as it left it and is what selection reaches, so the faces it made are worked on there; its tool volume is
  drawn see-through over everything, red for a cut. The breadcrumb names it, and Escape leaves it first.
- An element is a unit of caching (plan §4): what is drawn while editing is the element's own cached result, and
  leaving it recomputes only what depends on it.

## Selection and its actions

- Hover highlights what a click would select; a click selects it; Shift adds or removes; Escape clears. A selection
  filter (faces, edges, vertices, bodies, elements) narrows what clicks reach, by keys.
- The selection's actions appear in a small bar beside it, without moving anything else, and first in the palette:
  - a planar face: push/pull, sketch on it, offset, its sizes;
  - a cylindrical or conical face: its diameter and axis, hole and shaft actions;
  - an edge: fillet, chamfer, its length or radius;
  - three points: a plane through them; several points: their midpoint, centroid;
  - two bodies: their clearance and minimum distance, align, relate;
  - an element: edit, isolate, hide, duplicate.
- The right mouse button opens the same actions as a menu. No selection order is required for symmetric actions;
  where roles matter, they are shown and can be swapped.
- The mouse's back and forward buttons, anywhere in the window, and Alt+Left and Alt+Right ("Previous selection",
  "Next selection", rebindable) step through the last 50 selections and edit contexts of the part being edited:
  enough to step back over a run of mistaken picks. Picking what is already selected adds no step; stepping back and
  then picking something new drops the steps ahead. The history is apart from undo: it changes nothing in the part.
- Hiding, showing and isolating destroy nothing (report 362): each is a step Ctrl+Z undoes and Ctrl+Y redoes, named
  "Hide", "Show", "Show all", "Isolate" or "Stop isolating" in the undo list. While isolating, the path at the top of
  the viewport says "Isolated" with a "Stop isolating" button; Escape with nothing selected, Isolate again on what is
  isolated, and Isolate with nothing selected stop it too, hiding again what was hidden before.

## Tools

Every tool (move, rotate, scale, and those to come) behaves the same way (owner, 2026-11-16):

- It opens on what is picked, by its key or its action, set up with whatever of what it takes is picked already; what
  is still missing it asks for, one pick at a time, in the inspector and the heads-up.
- The inspector shows the tool while it is open, with its values, Apply and Cancel. Its handle shows on the model.
- What it does is shown on the model as it goes: dragging its handle, typing a value, picking a target all edit the one
  element the tool is making or editing, never a new one, and none of it is an edit yet.
- Enter or Apply makes all of it one edit, one undo; Escape or Cancel takes all of it back, as if the tool had never
  opened. Ctrl+Z while it is open cancels it. A tool that would change nothing makes no element.
- Opening a tool on an element it made edits that element in it.
- Every place picked on the model, by a tool, a handle clicked and then a target, or the move handle dropped, is aimed
  at the same way: a vertex, the middle of a straight edge, or the centre of a round edge or a flat face within a few
  pixels of the pointer, else the nearest point of an edge, else the point on the face under it; each is marked as
  what it is (a dot, a triangle, a ring round a dot, a diamond, a ring) while the pointer is there.
- The move tool: M opens it with its arrows, R with its rings, S with its scale handle, on the volumes picked; Space
  switches from one to the next, the move as it was. The scale handle is an arrow from the pivot, up and out: dragged
  out it grows what it moves, the same every way about the pivot, in step with its length; in, it shrinks it. A ring dragged rotates about its axis through the pivot, by 5° steps (15° with Ctrl, 0.1° with Shift).
  Each has its own panel, titled Move, Rotate or Scale, with only its own fields: Move how far, and Point to point;
  Rotate the axis, picked on the model with Pick axis (an edge, a round face's axis, a construction line) or X, Y or Z
  through the middle of what moves, and the angle; Scale the factor and the centre, picked with Pick centre. The
  centre picked stands the handle there, moving nothing and linking nothing. Dragging the
  move handle of something placed by its own origin opens the tool too, the drag setting that origin.
- Moving, rotating or scaling is never an element (owner, 2026-11-16): the tool edits where the volumes stand, the
  placement of the feature that made them, shown under Placement in its inspector and in the inspector of each volume it
  made. Nothing is added to the elements list; a volume moved again is placed anew. Files from before (format 82) read
  their move elements as those placements.

## Sizes on the model

- Lengths beside their edges, diameters across their circles, radii from their centres, angles as arcs, clearances
  between nearest points, each with arrows, already drawn for the selection (`dittocad-viewport`'s annotations).
- A size that a parameter or expression drives is edited on it: a click opens a field at the size, with the
  expression as written (exact, with units); Enter evaluates and the model follows, Escape leaves it. A size a code
  volume's script writes as a number is edited the same way, rewriting only that number.
- Every size is dragged by its text to where it reads best and stays there, as one undo: a sketch's in the sketch, a
  volume's with its feature (format 28), from the middle of what it measures, so it moves with it.
- A size nothing drives is shown as measured, and offers to become driven (a constraint or a parameter).
- Angles to the global and local axes are drawn only where they say something.
- A number that drives a size reads on whatever measures it is picked: a face, an edge, two vertices (`thickness = 20`),
  through one matcher (`drivenAt`), edited there the same way.
- A length on the model is its magnitude, never `-50`: a number negated whole is shown and typed without its minus,
  its way shown by where it is drawn, and set keeping its sign (`DrivenSize.negated`).
- A value that follows a parameter or a link has the link mark before its text.
- No line is ever drawn through text, a size's own or another's: every line stops at every text's box.
- A size set off beside a face has an extension line at each end, starting a small gap off the measured edge's end,
  running in the face's plane parallel to its edges, on past the size's line (`witnessed`); `--ui-edit face-sizes` draws one.

## Numbers, units and expressions

- One field for every number: it shows the definition as typed (`20 mm`, `thickness / 2 + 1 in`), checks it as it is
  typed, shows the evaluated value beside it through the one formatter, and never replaces the definition with its
  value unless the user asks ([numbers.md](numbers.md)).
- Units are shown with every value; the part's units are a setting, and each field accepts any unit.

## Commands, keys, menus

- The palette (Ctrl+Space, the shared quick search) finds commands, elements, parameters and faces by name, the selection's
  actions first.
- The menu holds the same commands, grouped by what they act on.
- A keybinding editor in Settings (the host's page): every command, its keys, conflicts shown as they are made,
  kept per user.

## Face links

- Two flat faces picked offer "Make parallel", or where they are parallel "Link distance" and "Make coincident"; two
  faces with a round one among them offer "Make concentric" and "Make tangent". The second picked is linked to the
  first (Model: links), made as snapping makes a link and stored on the attribute it drives: parallel, the face's
  rotation; at a distance or in the plane, the length of its extension or cut; concentric or tangent, its location. It
  moves there at once and follows the first face from then on. A linked distance is drawn between its faces and typed
  where it is drawn. No element is made for a link.

## Failures

- A failed element is marked in the panel and its involved faces and edges are highlighted in the viewport; the
  inspector says what failed, where, why, which input changed, and what would fix it (manifesto §6). Nothing blocks
  the model: the last good result stays drawn, faded.
- Every failure goes one way, whatever its source (a feature that fails, an edit the model refuses, a constraint that
  over-constrains its sketch, a reference whose face is gone): what failed, why as the model said it and never more,
  its faces lit and a marker where it is, and fixes to click (change its value, bring back what made a face it reads,
  suppress it, undo), in one card by its marker and in the inspector. One with nowhere on the model has its card at
  the top of the viewport. An edit refused says so until the next pick.
- No failure is left without a place or a row. A problem that names no faces or points of its own (a loop, a size
  with no value, a listed volume that is gone, a row that cannot go where it was put) is shown where its element is
  at work: the faces it made or changes, else those it reads, else the middle of a volume it names, the sketch it
  sweeps, or where it is drawn (`workOf`, found once for each evaluation and scene). An edit of a volume's faces has no
  row of its own, so its failure shows on that volume's row, named; a failure inside an element shows on the
  element's row, and says why while the row that failed is folded away.
- A cut, an intersection or a cutting plane that meets no volume where it stands changes nothing, and its row says
  so ("meets no volume"), dimmed as a suppressed one is. What a failure says uses the words of `terminology.md` as
  everything else a user reads does (`EveryFailureTest` holds thirteen kinds of failure to that, to a row and to a
  place).

## Code

- A code element's script is edited in the inspector, which widens for it, or beside the viewport; literals are
  controls that can be dragged or typed and rewrite the source in place; the same element can be edited in the
  viewport, and the script follows (plan §5).

## Start page and settings

- A new tab opens the start page: new part, open, import, recent files, samples. Settings open
  as a tab: units, display, keys.
- The start page is one column at most 580 dp wide, centred across and standing from the top (it never moves as the
  recent files come and go): the app's icon on a raised tile beside its name, with one muted line of what it makes;
  then cards (a small icon in the accent, a semi-bold title and one muted line, the keys that do the same at the end),
  New document and Open… first; then Recent, a small bold section name in the accent, with a card per file (its name,
  its directory under it) or one muted line while none was opened; then Samples, the samples dittoCAD ships. The cards
  are borderless filled tiles (a fill a step above the page, 12 dp corners, 10 dp apart; hovering changes only the
  fill), and space alone separates the sections: no outlines, no horizontal rules. Text at ditto3D's compact sizes in
  the theme's styles: the name 20 sp semi-bold, card titles 12.5 sp semi-bold, every muted line 11 sp, section names
  12 sp bold. Theme colours only, as ditto3D's start lays them out.
- Every choice a user can make lives in Settings, shipped with the feature that brings it (regression case 289). A quicker
  place, such as the view menu, may offer a choice too, but never instead of Settings.

## Style

- cardSTUDIO's roles with dittoCAD's lavender (done); panels on the theme's raised surfaces with 12 dp corners and no
  heavy borders; Roboto; Material outlined icons; dense spacing suited to CAD, with targets no smaller than 24 dp.
- One look for each kind, wherever it is listed (rows, the palette, menus): a feature's icon says what it does to the
  volumes, its caption what it is. An extrusion is an "extrude" whatever its operation; its icon is the operation's: a
  cube for a new volume, a plus for an add, a minus for a cut, the overlap for an intersection (owner reports 215, 228).
  Construction geometry shows its shape: a plane a slanted sheet, a line, a ray an arrow, a point a ring (226). What
  reshapes a volume in place (a shell, draft, fillet or chamfer) shows its command's icon; a face move shows the
  add's or the cut's, as an extension or a cut.
- Colours of those icons, one meaning each: green, what makes or adds volume; red, what takes it away (a cut, an
  intersection, a cutting plane) and failures; yellow, neutral construction geometry, which adds nothing; the accent, a
  sketch; the muted text colour, what reshapes a volume in place; grey, what does not apply.

## What exists and what is to build

| Part | State |
|---|---|
| Title bar, theme, palette, opening card, icons | Built; the palette finds commands, the selection's actions first, then the part's elements, features and parameters |
| Sizes on the model (read) | Built for faces and clearances |
| Viewport | Built, painted on the GPU through Skia in an exact back-to-front order: the vertex, edge or face under the pointer lit, a vertex first within a few pixels, then an edge, then the face; Shift to add to the selection; a picked edge shows its length or radius, a vertex where it is, two edges their angle or distance, two vertices theirs; orbit, pan, zoom towards the pointer |
| Floating panels, elements panel, inspector, view cube, status line | Built: panels collapse to their edge, move sides and resize, their places kept per user; the view cube turns to 26 views with an eased turn; the elements panel reads each body's composition from what its features did, until elements are in the model |
| Editing in place, breadcrumb | Built on the model's elements (plan §4): an element opens in place from its edit button, a double click on its row or on a face it made, or Enter; its own result is drawn with the rest of the part faded and out of reach; what is added goes into it; the path at the top and Escape go back. A cut, add or intersection opens in its own context the same ways, its tool volume drawn see-through New elements, an element made of a feature, and deleting one are commands |
| Actions by the selection, right-click menu | Built for what the model does today: frame, hide, isolate, select the feature that made a face, suppress, delete; actions that make geometry from a face wait for sketches and face references (plan §4) |
| Sizes edited on the model, the one number field | Built for extrusions: a selected feature shows the sizes its definition drives (width, height or radius on the end of the sweep facing the viewer, and the distance along an edge), each with the expression that drives it; a click opens the one number field there, which checks as it is typed and keeps the expression as typed. The same field holds every number in the inspector. Measured sizes offering to become driven, and angles, are to build; exact values come with exact numbers (plan §2) |
| Sketches | Built: a new sketch, on the flat face picked or on a plane, opens facing it, with the rest of the part faded; line (chained), rectangle, circle and arc tools snap to points and hold near-level and near-upright lines so; picks take constraints from the bar beside them and dimensions edited on the model; free curves and points show in the accent until fully defined; free points drag; Escape steps back out; the inspector lists constraints, those repeated or in conflict marked; Extrude sweeps the sketch's regions |
| Start page, settings tab, keybinding editor | Built: a new tab opens on the start page (a new part, the samples); the settings tab lists every command with its keys, rebound by pressing new ones, a collision shown before it is made, kept per user; panel places can be put back. Open, import and recent files come with open and save; units and display settings with the one formatter |
| Failures in panel, viewport and inspector | Built: a failed feature is marked in the panel with why, a failed edit of a volume's faces on that volume's row and a failure inside an element on the element's row; a problem that names no place is marked where its element is at work; the faces a failure names are lit in the error colour and a marker stands where it failed, which says what failed and the fix when pointed at and selects the feature when clicked; the inspector shows the problem and its fix; the status line names the first problem. the faces of the last good result a failure changed or took away are drawn beside the model, faded and see-through, out of the pointer's reach |
| Code element editing | In the inspector: the script, run when asked, and its literals as number fields that rewrite it in place; Kotlin scripts run in the app on every platform (plan §5) |
