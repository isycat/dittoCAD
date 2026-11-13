# dittoCAD terminology

One word per idea, everywhere a person reads it: labels, menus, the inspector, problems, undo names, tooltips, the
script language, docs and these reports. Code inside the app may keep other names where renaming would break files,
but nothing a user reads does. When a word here changes, every use changes with it.

Each entry: the word, what it means, and the words never used for it. Words marked **rare** are for the few places
the distinction matters, never the everyday word.

## Things in a document

- **document**: one file, holding one or more parts. Never "project", "workspace".
- **part**: a separately made object in a document, with its own elements; exported on its own. Never "component",
  "body", "model" (the model is everything shown).
- **element**: anything listed in the elements panel: a volume, a sketch, a plane, a composite element. What the
  document stores is elements, not history (owner, 2026-11-10). Never "feature" or "operation" in anything a user reads;
  "feature" is the code's name for what defines an element.
- **composite element**: an element that holds other elements, opened and edited as one. Dissolving it puts its
  children in its place. Never "group", "folder", "assembly".
- **volume**: a closed piece of space an element makes, shown shaded; what is cut, added to, measured and exported.
  In scripts, `volume(...)` makes a `Volume`. Never "body", "solid" (see below), "shape", "mesh".
- **solid**, **solid volume** (rare): a volume that is filled, as opposed to a tool volume, when the two must be told
  apart. Never as the everyday word for a volume. Also the kind of an element given as it is, as a solid read from a
  STEP file: the file is where it came from, never its kind ("import" is not a kind of geometry).
- **tool volume**: the volume a cut, add or intersection uses on the volumes it changes; drawn see-through.
- **derived volume**, **piece**: one of the volumes a volume falls into when a cutting plane or a cut divides it; it
  follows its source's edits and takes its own on top. Never "split body", "copy".
- **sketch**: a flat drawing on a plane or face, of curves, points, dimensions and constraints. A sketch may hold
  sketches.
- **drawing**: a sheet of views of a part, with dimensions, kept in the document and made again from the part as it
  is; exported as PDF, DXF or SVG. Never "drawing file", "layout", "blueprint"; a sketch is never called a drawing.
- **view**: one picture of the part on a drawing's sheet, seen along one direction. A **base view** looks along the
  part's own axes; a **projected view** is the part turned a quarter from another view, kept in line with it; a
  **section** is the part cut along a line across a view, its cut faces hatched; a **detail** is a circle of a view
  drawn larger.
- **profile**, **region**: a closed area a sketch's curves bound, the thing extruded, revolved or swept. "Region" is
  one such area; "profile" is what an operation takes (one or more regions).
- **path**: the curves a sweep or a pattern follows.
- **equation curve**: a sketch curve a formula draws, y of x, x and y of t, or r of t, from its anchor. Listed as
  "Curve y = ...". Never "spline", "function curve" or "equation-driven curve".
- **construction geometry**: planes, lines, rays and points that place things and add nothing to any volume. Drawn
  yellow. Never "datum", "reference geometry" in anything a user reads.
- **plane**: a flat, unbounded construction surface; a principal plane is XY, XZ or YZ. A **cutting plane** is a plane
  whose cutting is switched on, drawn red; it divides every volume it crosses.
- **face**, **edge**, **vertex**: the surfaces, curves and corners of a volume. Never "surface" for a face, "point" for a
  vertex.
- **parameter**: a named value elements and sizes read, edited in one place.
- **link**: a lasting connection that keeps one thing following another (a sketch on a face, a face snapped to a face).

## What making and changing does

- **add**: puts a tool volume's space into the volumes it meets. Never "join", "union", "merge", "combine".
- **cut**: takes a tool volume's space out of the volumes it meets, whatever made the tool (an extrusion, a plane, a
  pushed face). A slice is a cut with a plane, not a different thing. Never "subtract", "difference", "remove material",
  "split" (for the act itself; the pieces it leaves are derived volumes).
- **intersect**: keeps only the space a tool volume shares with the volumes it meets. Never "common".
- **extrude**, **extrusion**: a profile carried straight along a distance. An extrusion that cuts, adds or intersects is
  still an extrusion, iconed by what it does to other volumes.
- **revolve**: a profile turned about an axis by an angle.
- **sweep**: a profile carried along a path.
- **loft** (to come): a volume through several profiles.
- **extension**: a face carried outwards where no element's own size can move it; shown and edited as an extension.
  Pushed inwards it is a **cut**. Never "press-pull", "pull", "push" as an element's name (report 283).
- **fillet**: a rounded edge; **chamfer**: a bevelled edge; **blend** is the code's word for both and never shown.
- **shell**: a volume hollowed to a wall thickness. **draft**: faces tilted by an angle.
- **pattern**: copies placed along a line, round an axis or along a path. **mirror**: a copy reflected in a plane.
- **move**: changing where something is placed, by the move handle or its placement. Never "transform", "translate".
- **snap**: a drag landing exactly on something; it may make a link.
- **unlink**: ending a link, leaving the thing where it is.
- **dissolve**: putting a composite element's children in its place.
- **convert**: giving an element its other form: **Convert to code** writes the script that declares the same volume,
  **Convert to visual** makes the element a script declares. What reads it keeps reading it. Never "bake", "flatten",
  "export to code".

## The window

- **elements panel**: the list of elements. Never "tree", "browser", "history", "timeline".
- **inspector**: the panel showing what is selected, to edit it.
- **action bar**: the bar of what the edit context allows. Never "toolbar", "ribbon".
- **edit context**: what is open for editing (a part, an element, a sketch), shown in the path at the top; Escape goes
  back out. Never "mode", "workspace", "environment".
- **heads-up**: what an interaction says while it lasts, shown large at the top of the view.
- **size**: a length, angle or count drawn on the model and edited there. In a sketch, a size that holds the sketch is a
  **dimension**.
- **handle**: something on the model that is dragged to change it: an arrow, a ring, the move handle.
- **notice**: a message banner, neutral; a **problem**: what failed and why, in the error colour. Never "error" in a
  label.
- **hold menu**: the menu a long press opens over everything that can be picked there.

## Numbers

- **mm**, **deg**: lengths and angles as the document's units say; values are kept exactly as typed.
- **count**: how many, always a whole number.

## Open

Questions not yet decided by the owner:

- Whether "feature" may appear anywhere a user reads (the inspector's kind words, for example), or only "element".
- Whether "profile" or "region" is the word shown on an extrusion's input row.
