# dittoCAD terminology

One word per idea, everywhere a person reads it: labels, menus, the inspector, problems, undo names, tooltips, the
script language, docs and these reports. Code inside the app may keep other names where renaming would break files,
but nothing a user reads does. When a word here changes, every use changes with it.

Each entry: the word, what it means, and the words never used for it. Words marked **rare** are for the few places
the distinction matters, never the everyday word.


## Model rules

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

## Forbidden concepts

These are not things in dittoCAD and no word for them is used anywhere a person reads, nor as a kind in the code:

- **move**, **turn** as elements or rows: moving and rotating are operations that set attributes (location, rotation)
  or make links. Never a Move or Turn row, kind or file entry.
- **hold** for a dependency: a face kept parallel to, concentric with, tangent to, at a distance from or in the plane
  of another is **linked** to it, a **parallel link**, a **concentric link**, and so on, made as snapping makes a link.
  Never "hold", "held", "holds" for one, nor a row, kind or file entry for it. No radius or diameter of a face is kept
  apart from what made it.
- **timeline**, **history**, **feature order** for the hierarchy: the hierarchy of elements holds what a person has,
  ordered by dependencies and priority. Never "timeline", "history", "rollback".

- **row** when speaking to the maintainer or a user: ambiguous between an element and a constraint.
  Say **element** for an element, and **constraint** for a constraint listed in an element's inspector, which can be
  removed. The word may stay in the code and in these docs for the elements panel's lines.

## Things in a document

- **file** and **project**: a single self-contained dittoCAD file is a **file**, "a dittoCAD
  file"; a dittoCAD directory is a **project**, "a dittoCAD project", never a "folder". So "project" always means the
  directory kind and "file" always means one self-contained file, in every label, message, doc and backlog item. Any
  other directory is a **directory**, never a "folder", but where the system's own setting is named so.
- **document**: what is open in a tab, read from a file or a project, holding one or more parts. Never "workspace".
- **project**: a document saved by **Save as project…** for version control (decision 16): its own file at the top,
  `project.dittocad` or `<project name>.dittocad`, whose header says it is a project's, and a `.dittocad` file for
  each assembly, part and top-level element in directories beside it. Every file is YAML and named `.dittocad`.
  Opening its own file opens the project; opening an assembly's file opens that assembly with all in its directory, and
  a part's or an element's file opens that part, each by itself, with only what it names read besides (the file system
  is composable). The same document as one file holds. Never "folder", "document
  folder", "repository" or "workspace" in a label; the directory it lives in is only ever named by
  its location.
- **repository**: a repository on GitHub a project is in, by its name there, `owner/name`. It is **connected**, never
  "linked", "synced" or "mounted"; a **commit** puts what was saved there. In German, Japanese and the others, GitHub's
  own word for it.
- **part**: a separately made object in a document, with its own elements; exported on its own. Never "component",
  "body", "model" (the model is everything shown).
- **prism**: a volume made by sweeping a regular polygon, by its radius to the corners, its sides, its angle and its
  depth; **Add prism** makes one, as Add box and Add cylinder make theirs. Never "polygon extrusion" on a label. It is
  regular by its **Regular** constraint, listed in its inspector: while it is there, a wall dragged moves every wall
  alike; removed, each wall drags on its own.
- **element**: anything listed in the elements panel: a volume, a sketch, a plane, a composite element. What the
  document stores is elements, not history. Never "feature" or "operation" in anything a user reads;
  "feature" is the code's name for what defines an element.
- **composite element**: an element that holds other elements, opened and edited as one. Dissolving it puts its
  children in its place. Never "group" or "folder". Its **Type** says what its one volume does, as a volume's does:
  **New volume** (its volumes its own), **Add**, **Cut** or **Intersect**, on the volumes it meets, listed under
  **Volumes** with a switch each.
- **complex element**: a higher-level composite element of one **complex element type**, as a Hole or a Gear, with
  that type's sizes, inspector and tool; it holds ordinary elements its sizes keep in step .
  **Convert to composite element** makes it a plain composite element. Never "managed composite", "abstracted element"
  or "abstraction".
- **Combine**: the command that puts what is selected into a new composite element. One word,
  never "Group" or "Group into a new element"; Ungroup takes it apart.
- **assembly**: parts and other assemblies (sub-assemblies) held together and moved as one. A document is an assembly
  (report 71). A part is never inside a part: STEP and F3D open each product or component as a part, each sub-assembly
  as an assembly inside its assembly, and each further use of a product as an instance of its part. **Add assembly**
  (the elements panel's +) adds one in the assembly selected, else at the document's level. Never an element and never a
  composite element.
- **lock**: an element, a volume or a part locked keeps all it holds, however deep, and where it stands (a volume, the
  sketches it is made from too): an edit that would change any of it is refused, saying it is locked, until it is
  **Unlock**ed (regression case 487; volumes and parts). Its row shows a closed lock, which unlocks it;
  the row selected of one unlocked shows an open lock, which locks it. A rename changes nothing a lock keeps. Never "freeze", "fix", "pin".
- **lock contents**: a composite element's switch, off unless turned on: what it holds changes only in its own edit
  context, and what is made outside it goes after it. The element itself still moves, and can be deleted. **Lock** keeps
  the element and all it holds, everywhere. Never "lock internals", "protect", "seal".
- **volume**: a closed piece of space an element makes, shown shaded; what is cut, added to, measured and exported.
  In scripts, `volume(...)` makes a `Volume`. Never "body", "solid" (see below), "shape", "mesh".
- **solid**, **solid volume** (rare): a volume that is filled, as opposed to a tool volume, when the two must be told
  apart. Never as the everyday word for a volume. Also the kind of an element given as it is, as a solid read from a
  STEP file: the file is where it came from, never its kind ("import" is not a kind of geometry).
  A shape is a way of making a solid, never a kind: a **sphere** is a solid, still called Sphere where a user reads it
  (its name, icon, radius handle and inspector), as any later shape will be.
- **tool volume**: the volume a cut, add or intersection uses on the volumes it changes; drawn see-through.
- **derived volume**, **piece**: one of the volumes a volume falls into when a cutting plane or a cut divides it; it
  follows its source's edits and takes its own on top. Never "split body", "copy".
- **Level or upright** is one sketch command. It chooses the nearer direction and applies the corresponding
  **Level** or **Upright** constraint. Using the command again switches between the two.
- **sketch**: a drawing on a plane or face, of curves, points, dimensions and constraints, which may also have lines
  drawn off its plane in 3D. A sketch may hold sketches. Only to tell the two apart: a **2D sketch** is flat, all on
  its plane; a **3D sketch** has lines off it. Both are the one sketch element, and drawing on the plane or in 3D is
  the sketch's mode at the time, never mixed up.
- **image**: an image file placed flat in a part, an element with a width, a location and a rotation.
- **3D** (in a sketch): drawing the sketch's lines off its plane, about the model: **3D** on the sketch's bar. Never
  "space sketch", "3D mode"; never a "3D sketch" tool or element of its own.
- **drawing**: a sheet of views of a part, with dimensions, kept in the document and made again from the part as it
  is; exported as PDF, DXF or SVG. Never "drawing file", "layout", "blueprint"; a sketch is never called a drawing.
- **view**: one picture of the part on a drawing's sheet, seen along one direction. A **base view** looks along the
  part's own axes; a **projected view** is the part turned a quarter from another view, kept in line with it; a
  **section** is the part cut along a line across a view, its cut faces hatched; a **detail** is a circle of a view
  drawn larger.
- **profile**, **region**: a closed area a sketch's curves bound, the thing extruded, revolved or swept. "Region" is
  one such area; "profile" is what an operation takes (one or more regions).
- **Select tangent edges**: the switch, in a tool that picks edges, that has a click on an edge pick the edges it runs
  on into smoothly too. A way of picking, never a value of a feature: never "Include tangent edges".
- **tangent arc**: an arc drawn on from the end of a line or an arc, leaving it smoothly; it is held **touching** it
  there, the constraint's word. Never "fillet arc", "continuing arc".
- **path**: the curves a sweep or a pattern follows.
- **equation curve**: a sketch curve a formula draws, y of x, x and y of t, or r of t, from its anchor. Listed as
  "Curve y = ...". Never "spline", "function curve" or "equation-driven curve".
- **construction geometry**: planes, lines and points that place things and add nothing to any volume. Drawn
  yellow. Never "datum", "reference geometry" in anything a user reads.
- **line** (construction): a straight construction line; each way from its point it runs without end, or not at all
  (its Runs: both ways, along, against). **ray** is only the word for a line without end one way: never a tool, an
  element kind, a command or a menu (report 608).
- **plane**: a flat, unbounded construction surface; a principal plane is XY, XZ or YZ. A **cutting plane** is a plane
  whose cutting is switched on, drawn red; it divides every volume it crosses.
- **face**, **edge**, **vertex**: the surfaces, curves and corners of a volume. Never "surface" for a face, "point" for a
  vertex.
- **material**: what a volume or a face looks like, chosen in the inspector: its **base** colour, how **metallic** and
  how rough it is (**roughness**), its **emissive** colour, the one it glows in whatever the light, and its **opacity**.
  A volume read from a file is shown in the colour the file gives it until a material is chosen. Never "appearance",
  "texture", "finish", "shader", or "colour" for the whole choice; never "transparency" or "alpha" for opacity.
- **parameter**: a named value elements and sizes read, edited in one place. A part's own are read by the part; an
  assembly's by every part in it, however deep; the document's by every part. Where two give the same name, the one
  nearest the part decides. A size follows a parameter while its box's text reads it; a plain value typed there
  unlinks the size and leaves the parameter as it was.
- **locked** / **drivable** (of a parameter): a parameter is locked until made drivable. Locked, only editing the
  parameter itself changes it: no drag of a size it gives, and no sketch being solved, changes it or leaves its link.
  Drivable, dragging changes the parameter. Its field shows a closed lock or an open one, which a click
  turns into the other; a locked size's arrow still shows, and letting it go offers **Unlock**. Never "fixed", "frozen", "driven" or "held" for it.
- **link**: a lasting connection that keeps one thing following another (a sketch on a face, a face snapped to a face).
  A link is made of **parts**, each one dependency (a location on a corner, facing a face), each unlinked alone. A part
  whose target is gone is **not holding**, said under its row with why; it holds again when the target is back. Never
  "broken" or "invalid" for it.
- **half** (of a fillet or chamfer): where a cut divides a volume a fillet or chamfer rounds, its row forks: one row
  per half under it, named after it (Fillet.1, Fillet.2), linked to its size until unlinked by the link button at the
  row's end. The fillet itself is never split or rewritten; a half's own size is kept on it, through relinking and
  while the cut is gone. Never "split fillet" or "copy" for it.

## What making and changing does

- **add**: puts a tool volume's space into the volumes it meets. Never "join", "union", "merge", "combine".
- **combine children**: a composite element's switch, on unless turned off: its volumes are added together wherever they
  meet, one solid. Off, each stays a volume of its own, as an imported file's solids do. The reference name for it
  (2026-11-16); with the Combine command, the only places "combine" is said; never "add all" or "join all".
- **cut**: takes a tool volume's space out of the volumes it meets, whatever made the tool (an extrusion, a plane, a
  pushed face). A slice is a cut with a plane, not a different thing. Never "subtract", "difference", "remove material",
  "split" (for the act itself; the pieces it leaves are derived volumes).
- **suppress**: an element suppressed stays defined and in the list, and the model is made as if it were not there;
  **Unsuppress** makes it act on the model again, on one element or several picked, one step named for how many
  ("Unsuppress 4 elements"). Never "Apply" for it: **Apply** is only what confirms an open tool (Enter). Never
  "disable", "deactivate", "resume".
- **left empty**: what a cut or intersect leaves of a volume it takes all the space of. The volume, its element and
  everything that depends on it are kept and come back as soon as the tool moves; nothing is ever "used up",
  "consumed", "destroyed" or "gone" (report 544: nothing is destructive).
- **intersect**: keeps only the space a tool volume shares with the volumes it meets. Never "common".
- **extrude**, **extrusion**: a profile carried straight along a distance. An extrusion that cuts, adds or intersects is
  still an extrusion, iconed by what it does to other volumes.
- **revolve**: a profile turned about an axis by an angle.
- **sweep**: a profile carried along a path.
- **loft**: a volume through two or more profiles, in order. Its **profiles** are sketch regions and flat faces.
- **extension**: material added as a separate piece: a face carried outwards where it has to fork the solid, or past a
  boundary the user set (a face of a composite element with its contents locked); shown and edited as an extension. A face simply moved changes
  its own element and is no extension.
  Pushed inwards it is a **cut**. Never "press-pull", "pull", "push" as an element's name (report 283).
- **fillet**: a rounded edge; **chamfer**: a bevelled edge; **blend** is the code's word for both and never shown.
- **Corners** on a Fillet or Chamfer: **Tool-accurate** follows the cutting tool, so the arc can narrow to a point.
  **Even** keeps the full arc of the rounded upright at every size.
- **what stands of a feature**: what a feature selected whole shows in the edit context: its own faces still there, and
  the fillets' and chamfers' faces after it that lie between its faces or took one over whole. Never a face the edit
  context no longer has.
- **chamfer**: an edge cut flat by two distances, each back along one of its two faces: **distance** and **second distance**; its **angle** is how they are typed, never stored.
- **shell**: a volume hollowed to a wall thickness. **draft**: faces tilted by an angle about a
  **neutral plane**, where each keeps its place: a plane, a flat face or a principal plane through a point, which the
  draft follows; the **pull** runs along its normal, out of the solid for a flat face.
- **pattern**: copies placed along a line, round an axis or along a path; along a line in two **directions**, a grid.
  **Unlink** a copy to make it a feature of its own, placed where it stood.
  **mirror**: a copy reflected in a plane.
- **instance**: an element, a part or an assembly linked to another of its kind, its source, and placed: it stands for everything the source holds, its
  elements and features however deep, every volume the same as the source's but for where it stands, and an edit made on
  it is made on the source. Never a kind of its own: an instance is an element, as its source is, marked as linked. An
  assembly's instance holds an instance of each part
  and assembly its source holds. **Copy as instance** makes one of what is selected, and **Paste** (Ctrl+V) one of what
  was copied; **Paste as copy** (Ctrl+Shift+V) pastes a copy of its own instead; **Make independent**
  makes any instance, a clone of a feature too, a thing of its own, holding a copy of what it held where it stood;
  **Unlink** is for links a thing follows, never for being an instance. Never
  "reference", "linked copy". **Clone for each interaction** (report 451) makes a linked copy of a
  feature for each other volume it acts on (an add, cut or intersection, a fillet or a chamfer): a feature linked to
  its source, of its source's kind.
- **import from file**: a part, or a document's parts as an assembly, brought from another dittoCAD document or STEP
  file and kept linked to that file: made again whenever the file changes, standing where it is placed here, its
  parameters' values set here kept. What it is made of is changed in its file, which its row's mark opens. **Find the
  file…** links it to its file where the file is now; **Make independent** makes it this document's own, holding all
  it held. Never "external reference", "xref", "derived part".
- **location**: where a thing stands, three lengths, X, Y and Z, from where what holds it stands: an assembly, a part,
  an element, a volume. Every thing has exactly one.
  Its origin stands there. Never "position", "offset", "move by", "placement".
- **rotation**: how a thing is turned, three angles, A, B and C, about X, then Y, then Z, through its origin. Every
  thing has exactly one, apart from its location. Rotating again, by a ring or about a line picked, composes into the
  same three angles. Never "angles", "orientation", "turn axis".
- **face rotation**: how a flat face is rotated, an angle about an axis picked for it (an edge, a round face's axis, a
  construction line, X, Y or Z through a chosen point, or one of the face's own two axes its rings stand on). An
  attribute of the element the face belongs to, edited in that element's inspector; never a row of its own. Never
  "turn", "tilt". An edge picked as the axis is named by the faces it runs between ("Edge between F2 bottom and F5
  side"), never "Edge" alone. Rotating a face again about the axis of its last rotation sets that rotation, however
  the axis was picked (an edge by its faces in either order, a fixed line wherever along it); about another axis it
  adds one, as rotations about different axes are not one rotation. Its field is labelled **Axis**, never "About".
- **face adjustment**: a face rotation or a face location, one item each under the heading "Face adjustments", in the
  inspector of the element that holds it and in the inspector of the face itself; the item's title links its face.
  Never "face change".
- **origin**: a thing's own point, in its own coordinates, that it rotates and scales about and that stands at its
  location; where its move handle stands. Only **Set origin** (right button, or in the move tool) changes it, and it
  moves nothing. A thing never moved and never given one has its origin at its middle. Never "pivot", "centre".
- **pivot**: the point the move tool's rings rotate about while it is open, picked on the model with Pick pivot. Part of
  the tool, never kept: what moves keeps its origin, and the rotation about the pivot sets its location and rotation.
  No row, field, arrow or tip that sets where a thing stands says "origin": a rectangle's or circle's extrusion and a
  code volume show Location only; one that makes no volume, as a cut or a sketch, calls where it is drawn its Location.
- **mode**: one of the ways a tool works, chosen by the toggle at its head, one at a time: the move tool's Move
  and Rotate. Never "handle" or "tab" in what a user reads.
- **move**: changing where something stands, its location and rotation, by the move handle, a value typed, point to
  point or a ring. Never "transform", "translate". A move is an operation: it is never an element, adds no row and
  never changes an origin.
- **stop**: where a drag goes no further: the face would run into its own volume there, or a fillet or chamfer after it
  would no longer hold. Said with the distance, "at most": "Move it 1 mm at most". Never "limit", "clamp", "max".
- **scale**: growing or shrinking a volume the same every way about its origin, by a factor, with the scale tool. A
  tool of its own, never part of a move: a move keeps every size. Never "resize", "stretch".
- **operation**: anything a person does to elements (move, rotate, scale, delete, edit). An operation changes the
  parameters of the elements it acts on, and is never an element itself, never a row, never stored: the document is
  state with dependencies, not operations. See
  [ux-standards.md §0](ux-standards.md#0-object-model).
- **snap**: a drag landing exactly on something; it may make a link.
- **snap action**: anything that brings one thing exactly onto another, a snap by a drag or by picks (point to point
  with the move tool, a handle clicked and then a target); each offers to make a link afterwards. Setting an origin is no
  snap action: nothing moves, so nothing is offered.
- **point to point**: a move from one point picked to another, the first point landing on the second; a snap action.
- **unlink**: ending a link, leaving the thing where it is.
- **dissolve**: taking a thing away so that what is round it closes over where it was. **Dissolve** on a face takes
  the face out of its solid, the faces round it closing the gap; on an edge or a vertex it joins the faces left, closed
  over where it stood into the solid, by one flat slope from corner to corner where it stood out; on a composite
  element or a pattern it puts what it holds in its place. It is something done, never an element. Never "remove
  face", "delete and heal" or "defeature".
- **convert**: giving an element its other form: **Convert to code** writes the script that declares the same volume,
  **Convert to visual** makes the element a script declares, **Convert to extrusion** and **Convert to revolve** make a
  solid read from a file again as a sketch and an extrusion of it (a prism) or a revolve of its half section (a turned
  solid, as far round as it turns); **Convert to extrusions** and **Convert to revolve and extrusions** where it takes
  several, extrusions stacked on the first or cutting holes, pockets, slots and flats into it, and **Convert to
  extrusions and revolves**, **Convert to revolves** and **Convert to revolves and extrusions** where revolves cut too
  (a drilled hole with its point, a ball-ended hole, a dimple). In a read solid's inspector, **Convert** says which on
  pointing at it, or, disabled, "Cannot be converted: …" and why. What reads it keeps reading it. Never "bake", "flatten",
  "export to code".

## The window

- **elements panel**: the list of elements. Never "tree", "browser", "history", "timeline".
- **inspector**: the panel showing what is selected, to edit it.
- **action bar**: the bar of what the edit context allows. Never "toolbar", "ribbon".
- **edit context**: what is open for editing (a part, an element, a sketch), shown in the path at the top; Escape goes
  back out. Never "mode", "workspace", "environment".
- **isolated view**: the view showing only what is picked, everything else hidden until it is left: **Isolated view**
  (I) enters it, **Exit isolated view** leaves it, the banner at the view's top saying "Isolated view". A cut or other
  operation that changes nothing in its reach shows its tool, see-through. Never "isolate", "solo", "focus mode".
- **heads-up**: what an interaction says while it lasts, shown large at the top of the view.
- **FPS**: frames a second, as the readout at the view's top left says it; the command is **Show FPS** (Hide FPS while
  shown). Never "frame counter" or "stats".
- **size**: a length, angle or count drawn on the model and edited there. In a sketch, a size that holds the sketch is a
  **dimension**.
- **handle**: something on the model that is dragged to change it: an arrow, a ring, the move handle.
- **notice**: a message banner, neutral; a **problem**: what failed and why, in the error colour. Never "error" in a
  label. A **notice bar** is a notice across the window under the title bar that waits for an answer, its actions small
  links on its line.
- **mesh export**: STL, 3MF or OBJ, the volumes written as triangles; its **detail** is Low, Medium, High or Custom:
  **surface deviation** (how far a triangle may stray from the exact surface), **normal angle** (how far the surface may
  turn across one triangle) and **longest side**. Never "tessellation", "resolution", "quality" in a label.
- **slicer**: the printing program a mesh is sent to; **Print** (Ctrl+P; never "Send to slicer") writes one mesh of what
  is picked, or of the
  document, and opens it in the slicer last chosen in **Export**, whose last kind is **Slicer** (none chosen yet: the
  first found on the computer). Each slicer in Settings has a name, a form and how it starts: a program and its
  arguments, or an address; `$file` is the mesh's path and `$uri` its `file:` address. The list starts as the slicers
  **installed** on the computer, found where they are; **Find installed slicers** looks again.
- **warning**: something worth knowing where nothing failed, such as two parts that **overlap**, listed behind the
  warning sign at the view's foot, in the warning colour; never written on the model. Parts **overlap** where they take up
  the same space ("A and B overlap by 12 mm³"); a screw in its tapped hole is its **thread engaged**, not an overlap.
  **Skip overlap check**, on a part or an assembly (every part in it), leaves it out of the check for overlaps with
  other parts: none is looked for or warned of, at no cost (a press fit, a spring). **Check for overlaps**, in the
  settings and on the document, switches the whole check off; each level follows the one above it. A part's own
  pieces are never checked against each other: a part is the combination of its children. The document's **overlap warning threshold** is the thickness, as typed and read exactly, an overlap must be
  thicker than to be warned of: 0 mm, every overlap, until it is set. Never "interference" in a label. Where the
  search for overlaps, or one it finds, is named (code, docs, logs), it is a **collision** and the **collision
  search**; never "clash".
- **paused**: a feature that does nothing for now because a face it acts on is gone; its row says "paused: side 2 of
  "plate" is gone". A warning, never a problem or a failure.
- **hold menu**: the menu a long press opens: on the model, over everything that can be picked there; on a tool's
  button or key, the ways that tool can be done (for a construction tool, the ways what is picked places, and "Create
  line from ..."). A button with one carries the **hold mark**. Never "dropdown", "flyout".
- **method**: one of the ways a tool can be done ("Line from circle"); a construction tool's **Method** field chooses
  it, or leaves it **Automatic**, the method what is picked places. Never "way", "variant", "mode", "type" in a label.
- **heads-up question**: a question asked in the heads-up place, each answer with its underlined letter. Never
  "dialog", "popup", "prompt".
- **file picker**: where dittoCAD asks for a file or a directory, drawn in its own window; one for opening, saving,
  exporting, importing and choosing a directory. Never "dialog", "file browser", "explorer", "chooser" in a label.
- **location**: where a file or directory is on the computer (`D:\parts\lid.step`), as the file picker's location
  shows it and takes it typed or pasted. Never "path", which is what a sweep follows, nor "address".
- **Choose a file on this computer**: in the browser's app, Open's button for the browser's own file picker; files
  saved by the browser's app are **kept in this browser**. Never "upload", "browse", "local storage".
- **places**: the side of the file picker: home and its usual directories, the drives, network drives and volumes.
- **Choose directory**: the file picker's main button when it asks for a directory. Never "Choose folder", "Select
  folder", "Pick folder".
- **shortcut**: the keys that run a command, changed on the **Shortcuts** page of the settings. Never "keybinding",
  "hotkey", "key binding" in a label (those words still find the page by search).
- **quicklist**: one word; a list of commands the user puts together, opened by its own shortcut as the palette with
  those commands alone, made on the **Quicklists** page of the settings. Never "quick list".
- **quick action**: two words; a command the user keeps at the top of the command palette, set on the **Quick actions**
  page of the settings.
- **selection group**: a selection kept under a number, 1 to 9, to pick again. Never "selection set", "control group".
- **bug report**: what went wrong, written from inside the app (**Report bug / feedback**, F12, in the browser F8), with a **screenshot** of the
  window, cropped to what matters and **marked up** (pen, highlighter, arrow, rectangle, ellipse, text, pixelate,
  redact); each drawn thing is a **mark**. **Feedback** is the host's word on the card it is written on, of any kind. Never "annotation" or "drawing" for a mark (a drawing is a document's
  drawing sheet). Never "ticket", "issue", "snapshot" (a snapshot is the off-screen picture
  the checks draw).

## Numbers

- **mm**, **deg**, **°**: lengths and angles as the document's units say; values are kept exactly as typed. An angle
  reads with the degree sign, 90°, everywhere, its boxes too; deg and ° are both typed, and kept as typed. A unit is
  never a word of a sentence: it is drawn smaller than its number, a narrow space before it (`valueText`). In a
  translation the number, its narrow space and its unit stay together as one value, in that order.
- **count**: how many, always a whole number.

## Open

Questions not yet decided by the maintainer:

- Whether "feature" may appear anywhere a user reads (the inspector's kind words, for example), or only "element".
- Whether "profile" or "region" is the word shown on an extrusion's input row.
- **Dismiss**: the answer that closes a question or a card and changes nothing, everywhere the same word; never "Keep
  locked", "Cancel" or "Close" for that.
