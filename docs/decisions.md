# Decisions

Decisions taken on open questions while the maintainer was away, each a plain rule with its reason. The maintainer can overturn
any of them; each is built so that it can be undone. A decision here is not approval of a new element kind or stored
feature type: those are listed last as recommendations and wait for the maintainer.

## 2026-12-31

### Decided by the maintainer, 2026-12-31

- **An image is an element of its own kind.** It is a thing with a size, a location and a rotation, and lies on a plane or
  face through the ordinary link. Model rules it complies with: things, attributes, links, and closed kinds, to which it
  is added. Scaling an image is an operation: it sets the image's size and leaves nothing else behind.

### Default; open to reversal

- **A sketch started on an image is drawn on what the image lies on**, and linked to that, so deleting the image leaves the
  sketch as it is. Only an image that lies on nothing carries the sketch itself.

## 2026-12-24

### Decided by the maintainer, 2026-12-24

- **A round face that is no fillet keeps its middle when its radius changes.** The face moves parallel to itself: a bead
  made from 1.0 to 1.5 mm grows evenly all round, wider and higher, about the same axis. Dragging the face and typing
  its radius give the same solid. The fillets at its foot go out with it and keep their own size. A real fillet is still
  made anew between its two sides. The change adds no element kind and no stored type.
- **A rounded edge a file stores as a free-form face is a Fillet where it is one.** Some systems write a fillet as a
  free-form face that lies a few microns off the true one. Opening or importing such a file, a face no further off a
  true fillet than the document counts (its own number of decimals, four unless changed) becomes a Fillet without a
  question. One further off, up to 0.02 mm, stays a face, and the app asks once per file whether to make all of those
  Fillets. Anything further off stays a face and is not asked about: from there on, faces that are no fillets come in
  between. So do a letter's or a gear's outline and a face between two free-form faces.
- **What becomes a Fillet is made exact.** The true fillet, at the radius it was drawn with, takes the place of the
  file's face, and the corners it shares are made to meet it. So the exported file differs from the one opened, for the
  better: opened again, it has the same Fillets and asks nothing. Where the solid would not stay sound, or would get a
  new crease, the face stays as the file has it and is not asked about.
- Model rule both comply with: closed kinds. They use the Fillet element as it is and store nothing new. A saved
  document opens exactly as it was saved.

### Default; open to reversal

- **The ball a bead ends in goes out with it.** Where a round of one radius ends in a ball of the same radius about its
  axis, and a fillet runs round the foot of both, a move takes the ball along: left behind, the fillets could not
  follow. A round with no such fillet still leaves its ball and steps down to it. Undone by reverting the commit that
  brings it.
- **A round grown past the edge of what it stands on ends at that edge.** What would hang over is cut away straight up
  from the edge. Undone by reverting the commit that brings it.

## 2026-12-23

### Default; open to reversal

- **A flat face pushed or pulled past a step inside it leaves the step standing.** A plate's top pushed below the floor
  of a counterbore leaves that floor at its height, round its hole, above the top; a top pulled above a boss leaves the
  boss's top sunk in it. Before, the face took the step in: its walls and floor went. Reason: only the face picked
  moves. The move is made at every distance, never refused for the step. A
  countersink the face is pushed past is as before. Model rule it complies with: a face move adds no element. Undone by
  reverting the one commit that brings it.
- **Where a chamfer's distance has no answer near its edge's ends, it is held at the edge's middle.** On the rim of a
  groove tighter than the chamfer, no section square to the edge reaches the distance all along. There the bevel is made
  by moving both faces into the body by one amount, that amount set by the distance at the
  edge's middle. Every chamfer the constant distance can make still keeps it along the whole edge.
  Reason: these were refused, though a valid solid exists. Undone by reverting the one commit that brings it.

### Decided in design review; open to reversal

- **A fillet that stops at a pocket's corner runs out onto the faces past its edge.** It rolls on past the edge's end
  and is cut off by the part's own faces, instead of easing out to nothing before the corner or ending in a flat face of
  its own. Where running out cannot be built, the fillet still eases out as before. The order is set in one place
  (`smoothFallback` in `blend/Ending.kt`), so putting the easing first reverses it. Nothing stored changes, and no
  element kind or stored type is added.

## 2026-12-21

### Decided by design review; open to reversal

- **A chamfer is scored on the edges chamfered.** A reference may carry a chamfer along the edges its edge runs on into
  smoothly; dittoCAD chamfers the edges named, and a person who wants the chain picks it with "Select tangent edges".
  The comparison bench keeps its score of the one edge picked and adds, beside it, a score with the chain "Select
  tangent edges" picks. The chain's score counts for a case only where the reference changes as many of the solid's
  faces as the chain does and the one edge does not; where it spreads part of the way or not at all, the one edge's
  score counts and the case is listed for study. The better of the two scores is never taken. Both scores, the one that
  counted and why are reported per case. Nothing in the kernel or the app changes, and no element kind or stored type is
  added. A chain result that is still worse than the reference stays a failure. Model rules it complies with: a chamfer
  element names its edges; nothing is hidden.

## 2026-12-15

### Open with the maintainer

- **How much does dragging a fillet face change its radius?** The working rule is the radius whose surface
  passes through the point dragged to. The distance-only move uses the middle of the arc as in decision 20.
  At a right angle, dragging a convex round inward by a distance increases its radius by that distance
  divided by `sqrt(2) - 1`. The round still needs a wall on each side.
- **Fillet followed by a face drag.** The evaluation order when the drag removes the edge the fillet names
  remains open. Compare both results before changing the order.

## 2026-11-25

### Decided

| # | Question | Rule | Reason | Undone by |
|---|---|---|---|---|
| 1 | Hinge and slider limits (draft PR 3) | Limits and the held size of a hinge or slider count from where its parts stood when it was made one. The zero they count from is a size of the joint, shown in its inspector and editable as any size is, never a hidden number. PR 3 lands once the zero is shown so, rebased on dev with the next free format number. A joint without a zero counts as it did. | A round face's axis origin cannot be seen, so "0 to 10 mm" measured from it let a pin slide 5 mm. A shown, editable zero keeps the joint defined by its own sizes (Model: attributes) and hides nothing. | Clearing the zero: the joint counts from its ends' axes again. |
| 2 | A sweep's path along the part's edges (format 131) | Kept. | A path is a reference of the sweep, not a kind: sweep stays one of the 16. Formats 133 and 134 are built on it and files are written with it. | Nothing to undo. |
| 3 | MCP on or off when nothing has been chosen | Off (AI-related features are not forced on users). One switch in Settings turns it on, kept under `mcp.server=on` in `~/.dittocad/preferences.properties`; a saved `off` is kept. On, it serves this computer alone. Tests, deploy checks and probes that need MCP turn it on themselves. | A program that lets other programs drive it should be asked for, not found running. Report 526 asked for off by default; report 676 can be read either way. | The default is one value. |
| 4 | Tiny gaps in the face-move audit | A gap at a new corner or edge passes where it is no larger than the gap the file itself has on the same curve it left untouched, and never above the loosest fit (1 µm). The audit counts these apart, as "within the file's accuracy". A gap on geometry the move made anew on both sides never passes this way. | A file's geometry is taken as given. A move cannot be asked to be tighter than the curve it has to end on. Counting them apart keeps the audit honest. | The audit rule is one check. |
| 5 | STEP: sub-assemblies | A file's sub-assemblies are kept as sub-assemblies, each placed where the file places it, in and out. Nothing is flattened. | It is what the file says. | Not stored anew. |
| 6 | STEP: materials | A material the file names (name, density) is read and shown as the part's material until one is chosen over it, and written back out. | A material is an attribute of a thing (Model: attributes). Dropping it loses what the file said. | Choosing a material over it. |
| 7 | STEP: layers | A file's layer names are kept with the things they are given to, shown read-only in the inspector and written back out unchanged. Layers are no rows, no elements and no way of showing or hiding. | Nothing a file says is lost, and no new thing is invented for it (Model: things). | Dropping the attribute loses only the names. |
| 8 | STEP: a part of several separate pieces | It is written as one product holding one solid a piece, under the part's name. It is never refused and never split into several products. | The part is one thing to its owner, and STEP allows several solids in one product. | Export only; nothing stored. |
| 9 | Opening: keeping the import check | The result of checking an imported solid, and the accuracy it was found to fit, are kept in the document beside that solid, with a hash of its geometry and the checker's version. They are read only where both match; otherwise the solid is checked again. A document without them opens to the same model. | Opening must not repeat seconds of work whose answer cannot have changed. It is a kept answer, never a definition (Model: non-destructive). | The kept answer can be dropped from any file with no loss. |
| 10 | Opening: edges 1 to 10 µm off their faces | A point found beside the last one is trusted where it lies within the solid's own accuracy as the file gives it; the whole-surface search runs only past that. A test over the bench files shows both give the same point, and counts the searches saved. | The fixed 1 µm limit sent a file's ordinary looseness to the slowest search, which then found the same point every time. The file's own accuracy is a measurement, not a guess. | The limit is one rule. |
| 11 | Cuts and bosses made by Convert | Decided, replacing the earlier one: a solid Convert makes again as several features is one composite element, named as the solid was, Combine children on, holding the base, every step, boss and cut and their sketches. Moving or turning it moves and turns all of it, and it is picked as one solid. A solid made again as one feature gets no composite. No link and no new kind. With it (format 137): planes and lines frozen in numbers are kept in the coordinates of the element they stand in, as every other place is, so they go where it goes; and Combine takes in a sketch when everything that uses it is combined, leaving one used elsewhere where it is, linked. | A composite acts as one volume in every respect, so the pieces of one solid go together as they did before Convert (Model: things, composite elements; Model: closed kinds). | Ungroup (Ctrl+Shift+G) leaves the features standing where they are. |
| 12 | Bottle neck bead (faces 28, 29, 30, 35, 37, 38: knife edges) | These count as faces that do not move yet, not as sound refusals. A face that meets its neighbour in a knife edge is to move as any other: the neighbour runs on along its own surface and the edge is found again where they meet. Until built, the refusal says a knife edge is the cause and lights it. It is worked after the faces that fail for commoner causes. | A file's geometry is never invalid, and a refusal is never counted as a pass. Six faces of one file do not go before whole classes. | A matter of order only. |
| 13 | Collision search: answers that differ in the last digits | Allowed, all three: a nested rule for volumes and areas, one seed distance that does not depend on search order, and starting a nearest search from the parent patch's foot. Each lands alone, with every collision and refusal the same as before, volumes equal to 11 digits or more, and a test that repeated runs and any number of threads give identical answers. | A collision search of most of a minute is a failure. No decision changes, only digits far below any tolerance. The order-free seed removes a dependence on search order, which is a gain in itself. | Each is its own commit. |
| 14 | Ctrl+Z in a feature open for editing | It takes back one change at a time, each redoable. With no change left since the feature was opened, the next one closes it, as Escape does. | A person who drew ten lines in an open sketch wants the last one back, not all ten. With nothing left it agrees with every other tool, where Ctrl+Z cancels. | Key handling only. |
| 15 | Enter with several separate rows selected | It opens their settings together: the inspector shows what all of them have, each once, differing values as Mixed, with the first value box taking the keys. A change sets it on all of them in one undo step. Where they share nothing to type, focus goes to the inspector and nothing else happens. It never opens one of them alone and never answers with a message. | Enter edits what is picked, and every action works on several things by the one path the inspector already has. Opening one of several would be a guess. | Key handling only. |
| 16 | In-app Git: project file | A project directory has a root dittoCAD file, `project.dittocad` (default) or `<project name>.dittocad`, both supported, with a header that makes the app treat it as a project and not as a normal file. The in-app Git plugin is compact, good-looking and intuitive, ships internally, and is on only when a Git project directory is open instead of a file. | Owner's own instruction 2026-11-25 (with report 515's folder layout). The header is one stored field: a format change, approved by her. No element kind or feature type is added. | Not stored before it lands; after, a format row in format-versions.md. |
| 17 | Imported ball corners against the file's fitted patches | Where fillets of one radius meet, the ball made here counts as the file's corner: a file face lying within 5 µm of a ball made here is that ball, and a file edge of 0.05 mm or less with both ends within 0.05 mm of one corner made here is that corner. Nothing else is loosened. | Where the radii are equal the ball is pinned and touches each face at one point. Files fit a patch to it a few micrometres off (the cut bench's cup: 24 corners, 3.6 to 4.3 µm) and may draw its one touching point as a short edge (the cup: 0.036 mm). The shape made here is the exact one. | Two constants in the import check. |
| 18 | A shell that passes through itself | The body check finds an edge of a shell passing through a face of the same shell, however shallow, with no allowance for depth. Five face moves on the cut bench's cup (solid 15 faces 57, 60, 61, 64, 65, each 0.05 mm in) made a corner ball that the file's edge between faces 43 and 68 passes through by 42 µm; they now count as refused, and fixing that put-back corner is its own task (KB-18). | Real defects are never hidden: a body that passes through itself is no result, and a refusal is never counted as a pass. | The check is one rule; the kept counts are restored when KB-18 lands. |
| 19 | A file's blend face taken as the round it continues | Where a fillet is laid back across the tip of a round, a file's B-spline face beside the round's cylinder may be taken as that cylinder continued only where it lies on the cylinder to the model's resolution (1e-7 mm) within the fillet's footprint, and that is reported as a heal; otherwise the delete is refused. No general allowance for creases. On the door stop (faces 25 and 43), face 26 lies 1.2 µm off cylinder 22 within 0.5 mm of their seam and 5 µm within 1 mm, turning 0.011 rad away: it is a surface of its own, so those deletes stay refused and no heal is built. | The file's geometry is the file's; a crease is a defect, never absorbed by loosening a joint. | Faces 25 and 43 need another way to put the r1 fillet back, or stay refused. Reopened 2026-11-26 as a bug: a refusal of something a valid solid exists for is never kept (AGENTS.md); KB-03. |
| 20 | A fillet move that opens a wall | A fillet moved takes the radius whose middle lies where the move puts it, and its chain with it; on a shallow corner that grows many times the move. Where the grown fillets open a hole through the solid, or pass through the wall's other side, the move is refused everywhere alike, saying the radius they went from and to and that it is too large for the solid there. The cut bench cup's five handle round moves (KB-18) are such moves, rightly refused. | A move adds and cuts no face: a wall holed is a wrong result, not a made move. | Moves the kernel made by opening a wall become refusals; the kept counts mark them refused. Reopened 2026-11-26 as a bug: a fillet's chain can grow through such a corner without opening the wall, so the refusal is never kept (AGENTS.md); KB-18. |
| 21 | Bottle neck bead: the surface crosses itself (following 18) | The bead faces are no knife edges: at each bead the file's outer surface crosses itself in a loop about 0.04 mm across and 0.28 mm tall (cones 37 and 28 with face 38 between; cones 30 and 35 with face 29 between, 38 and 29 being 1.5 mm offsets of 1 mm bends, turned inside out past the bends' centres). The body check finds two faces of one shell crossing along a ring inside both, and a move of a face of such a loop is refused for now saying the surface crosses itself there, the loop's faces and the ring lit. That refusal is a bug, never kept (AGENTS.md): the fix is to read such a solid as the region it encloses, the loop cut away where the faces cross, so the bead's faces move (KM-06). | A shell that passes through itself is no sound solid (decision 18), and a refusal of something a valid solid exists for is a bug. | KM-06 carries the fix. |
| 22 | A file's fillets and chamfers on opening | Each fillet and chamfer a file's solid has is a Fillet or Chamfer row as the file is read, before the document is handed over, read from the file's own faces in one pass over them. The solid is stored as the file gives it and each row holds the blend the file has, so the part is the file's solid and nothing is made anew. Editing a row's size makes that blend anew at the new size; deleting a row takes the blend off the stored solid, on the faces it names and those beside them alone, sharp where it was. Any failure of that shows on that row. Nothing changes the document after it opens but its user. | A recognized fillet is a Fillet. A file's fillets can be read in time linear in the file, and a document that adds or removes rows on its own is wrong. | No new stored field: whether a row holds the file's blend is read from the solid (the two faces its edges name meet in no edge, a blend of its size between them). Settles PERF-26. |
| 23 | Precision of results | Values are decimals, not floating point, judged at the project's precision limit, by default 4 decimal places, so 1 mil converts to mm and back exactly and both mil and micron are supported. A result is the same where it agrees at that precision; tests compare at it, never bit for bit. | Each project has a set precision limit, and its values are decimals. | How values are stored is not changed by this row; a change of representation needs the maintainer. |

Notes on what is not decided by the above:

- Decision 3 reverses what is built now (on unless turned off). It is the one decision here that goes against a report
  as last written, so it is first in line for the maintainer to confirm.
- Decisions 1, 7 and 9 each add a stored field (a joint's zero, a layer name, a kept check). None is an element kind or
  a feature type. Each still moves the format on by one and is listed in docs/format-versions.md when it lands.
- Decisions 5 to 8 are taken from the items' names; where a thread held a fuller wording of an item that differs, that
  wording goes back to the maintainer.

### Recommended, waiting for the maintainer

These add to or reuse the stored kinds, so only the reference own approval settles them (Model: closed kinds). Nothing is
built on them until then.

| Question | Recommendation | Reason |
|---|---|---|
| Gears | Decided by the maintainer, below: a Gear is a complex element. | |
| Loft | Decided by the maintainer, 2026-11-30, below: a new element kind. | |
| Hole | Decided by the maintainer, below: a Hole is a complex element. | |
| Dissolve | Decided by the maintainer, 2026-11-30, below: an operation. | |
| Construction | Decided by the maintainer, below: links are links, and construction is linked by default as everything is. | |

### Decided by the maintainer, 2026-11-25

- **Complex elements.** A Hole, a Gear and the like are complex elements: higher-level extensions of a composite
  element. A complex element may store its type and its sizes. The plain composite element stays simple and gains
  nothing for it. One drops to a plain composite instantly.
- **Hole and Gear** are the first complex elements. This replaces the recommendations above of a hole as a tool
  and a gear as a shape of a solid.
- **A composite element applies as a cut, an intersection or an add**, always, as a single volume does. That it could
  not is a defect.
- **A chamfer stores two distances.** An angle is not stored: it is a way of typing and reading the two distances, and
  the interface takes either interchangeably.

- **Convert to composite element** is the command that drops a complex element to a plain composite. Dissolve
  keeps its one meaning.
- **A Gear and a Hole each show as one unit of its type** in the hierarchy, with its own sizes, metadata, inspector
  and tool; its components stay primitive elements inside the composite it extends.
- **Links are links.** A link is an optional thing that ties elements together. An element has links or has none:
  there is no linked or unlinked kind of element and no stored variant that stands for one. This overturns the
  recommendation above of construction methods as forms of the construction kind.
- **Construction is not special.** It is linked by default to what it was made from, as everything else is, whatever
  was picked, another part's geometry included.

Designs: [design/complex-elements.md](design/complex-elements.md) (tasks COMP-01 to COMP-11 in
dittoSPACE) and [design/construction-links.md](design/construction-links.md) (tasks CON-01 to CON-05).

- **Fillets of one radius that meet are made together.** Fillet rows of one element and one radius whose edges meet at a
  corner are made as one fillet, so the corner is a ball, the same whatever order the rows were made in or stand in.
  Rows stay apart, each made in turn with a crease where they meet, only where the model already separates them: rows
  in different elements, or one row built on another's faces. No new row kind, stored field or control. Where the
  kernel cannot make them together, each is made in turn.
- **Fillets of different radii that meet in a corner of three follow the hierarchy's order** (corrected 2026-12-24; they
  were made together, with a set-back patch that swelled out of the solid). Each is made on what the rows before it
  left, the same however its edges were picked, by face, loop or edge: a rim after the uprights runs evenly round them,
  and uprights after the rim cut through it. A fillet on an outside edge only ever takes material away.

## 2026-11-26

### Decided under the reference rule: no performance shortcuts, done properly the first time

- **A traced step is proven, not measured.** Where a B-spline bore holds a pin nearly flush (PERF-66), each step's
  bound takes the two surfaces' bends along the curve with their signs, and how far that difference can change within
  the step is bounded from each B-spline's derivatives over each knot span, proven from its control points
  (PERF-59), pinched and degenerate spans handled rather than given up at. The B-spline bend bound (`SurfaceBends`),
  sampled today with a margin, is made proven by the same work. Sampling the difference at a step's ends and middle
  with a margin was faster to build and was not taken.

### Pending review decisions

- **An overlap within the file's own accuracy is where two parts touch.** A lump of what two parts share that is no
  thicker anywhere than the resolution their file holds them to (the meeting tolerance, from how far the file's own
  edges stray) is a seated contact, not a collision: a set screw in a ball's hole, the ball's face dipping into the hole by
  up to 0.001 mm where the file is accurate to 0.002 mm, made four 7e-6 mm³ "collisions" in the RC buggy. No new number
  and no stored field: the accuracy is the file's own. An overlap thicker than that anywhere is a collision as before.
- **Our own copy of skiko, keeping Skia's compiled shaders on disk.** The window's first frame spends 119 to 217 ms
  compiling Skia's Direct3D shaders on the window's thread (a desktop PC, 2026-11-26), and skiko gives no way to hand Skia a
  persistent shader cache. The app keeps its own copy of skiko, as it does of kool: as small a change as does it, in
  the same style as the kool copy, its licence checked, so every launch after the first skips the compile.
  **Held, on reading Skia (2026-11-26):** Skia's Direct3D back end keeps only each shader's HLSL in such a cache and
  compiles it with `D3DCompile` again at every launch (`GrD3DPipelineStateBuilder::loadHLSLFromCache`), and the
  pipeline states are made anew too, so the copy would save the translation alone, not the compile. Keeping the
  compiled shaders needs a change to Skia itself, which skiko ships prebuilt: not started without the reference word.

## 2026-11-27

### Pending review decisions

- **A part's colour follows its id, not its place in the list.** Each part's colour was the palette's at its place
  among the parts, so taking an early part away recoloured every part after it, and showing them again cost as much
  as there were parts after it (PERF-60). Now each part's colour is the palette's at the number in its id (P1 the
  first colour, as before). A file none of whose parts was ever taken away or reordered looks just as it did. Once one
  is taken away, the others keep their colours instead of all moving along. No stored field: the id is already saved.

## 2026-11-30

### Decided by the maintainer, 2026-11-30

- **A prism is its own profile.** A regular polygon swept is stored as an extrusion of a `polygon` profile (radius,
  sides, angle), beside the rectangle and the circle, so Add prism makes one row with its four sizes, as Add cylinder
  does. Chosen over a sketch and an extrusion of it. Format 142.
- **A sketch polygon's angle is optional.** Held only where one is typed, so a polygon drawn without one takes a
  constraint on a side at once.
- **Loft is a new element kind.** The maintainer approved it, which replaces the recommendation above to make it a sweep with
  several profiles. The closed-set test of element kinds and stored feature types changes when it lands, naming this
  decision.
- **Dissolve is an operation.** It is something that happens to elements, not something kept: dissolving a face,
  an edge or a corner changes the elements it acts on (a face deleted, a cut or an extension), and adds no Dissolve
  element.
- **One sketch, one list (3D sketch, decision 3).** Taken as the design review thread recommended, on the reference word to take
  its recommendation (write-up in the project's decisions directory, sketch-line-storage). A sketch keeps one list each
  of points, curves and constraints. A point is flat, on the sketch's plane (two numbers), or free, off it (three, in
  the sketch's axes); curves carry no mark. A sketch is 2D exactly when it has no free points. A point changes between
  flat and free only by something the person does on purpose. One solver solves both. The old 3D constraint kinds fold
  into the existing constraints and ordinary links. Files are written once in the new form, with no conversion code.
  Format 144.
- **A sketch's points and lines are held to the model by ordinary links (decisions 4 and 5).** A point's link holds it
  at its place's point: a corner, a spot along an edge (an edge's middle is the spot half way), a round edge's centre,
  a spot on a face, a plane's point. A line's link holds it along its place's way: an axis, a plane's normal, a straight
  edge. No new kind of link place.

### Decided by the 3D sketch thread, reversible; the reference to reverse

- **Constraints that mean "in the plane" hold flat points only.** Horizontal, vertical, tangent, symmetric, midpoint,
  on a circle and the other plane-only kinds keep their plane meaning. One that reads a free point says which
  constraint and which point, and how to fix it: delete the constraint, or draw the point on the plane. Coincident,
  distance, equal length, parallel, perpendicular, angle, on a line, square and fixed mean the same in space and hold
  free points too.
- **Arcs, circles and splines stay on the plane until arcs and splines in space are built** (decision 8, next). A loop
  through a free point bounds no region.
- **A flat point linked to a place off its plane is held where that place is seen square onto the plane**, so it never
  leaves the plane; a flat line linked to a way off the plane runs along that way seen square onto the plane.
- **A point drawn on a plane made on the fly takes its depth from the plane, with no link to it.** The plane is held by
  links to three of the sketch's points, so a link from the sketch to the plane would read the sketch itself. A point
  drawn on a face's plane is linked to that spot of the face's plane, past the face's edges too.
- **Construction held only by one sketch's points is listed under that sketch,** found from its links, with nothing
  stored (decision 6).

## 2026-12-02

### Decided by the maintainer, 2026-12-02

- **A full round's radius sets its wall's thickness.** A full round has no radius apart from its walls. Setting its
  radius moves the faces it runs into smoothly, each along its own normal by as much as the radius changes, the round
  about the same axis: a rib's round top makes the rib twice the radius thick, a slot's round end makes the slot twice
  the radius wide. A rib's leaning walls keep their lean. It is a move of those faces driven by the radius, so it builds
  wherever moving them builds.

### Decided by design review; open to reversal

- **A full round comes off as a flat end at its far point.** A full round is one round from wall to wall whose walls
  would meet further past it than they lie apart across it, or never meet: a slot's round end, a rib's round top.
  Deleting it leaves a flat end through the round's far point, square to the line halfway between its walls, and each
  wall carried on along its own surface to that end. A rib whose walls lean keeps their lean; the walls are not run
  on to wherever they would meet.
- **A collision is listed as soon as it is proven, and measured only once wanted.** The search proves two parts
  overlap from a point proven inside both, and lists them at once, its volume shown as still being measured. Its volume
  and overlap are worked out when the collision is shown or picked, before anything else, and otherwise one at a time
  while nothing else runs, the least work first. The warnings list the measured largest first and the rest after them in
  the order found, each moving into place as it is measured. Measuring every collision was about 40% of the RC buggy's
  search.

## 2026-12-03

### Decided by design review; open to reversal

- **A placed file solid stands where its file has it (PERF-44 step 5).** Approved with changes
  (`design/placed-solids-stand.md`, review `design/placed-solids-stand-review-design review.md`). An evaluated volume is a
  runtime pair, the standing solid plus its motion, answering in its part's frame. The evaluation's bodies map holds
  these pairs, so every reader fails to compile until it is converted. There is no opt-in gate, and no body claims a
  motion it does not have. A feature that edits a placed solid builds its tool in the part's frame as it does now, then
  carries the finished tool to the standing solid by the motion's inverse. In-place face edits carry their points,
  directions, axes and planes through one entry. A volume is laid out only through one counted call. Open, draw, pick,
  drag and a context switch never make it, and linked instances and pattern copies are counted until they are
  converted. The motion is recorded as a dependency. Tests compare face names and counts, references found again in a
  saved document, and sizes shown exactly as on the same part unplaced. This adds no element kind and no stored type.

## 2026-12-08

### Pending review decisions

- **dittoCAD's model view inside the editor module host's window.** The host draws each window's interface on one
  surface of its own, and shows a 3D view by taking finished frames from another graphics API on the same device
  (SharedPictures: Vulkan images shared by the platform's handles). dittoCAD's model view presents straight to its own
  window under a see-through interface, which cannot happen inside the host's window. Reading frames back to the
  interface works today but measured about 98 frames a second against 240, so it is not taken. The interim choice is to
  try first giving the model view's wgpu frames to the host as shared pictures (wgpu-native patched to draw into images
  it can share, as dittoCAD already patches it), measured by frames presented and work counted. If that fails, the host
  gains an additive way for a program to draw its window's own surface under a see-through interface. The probes stay
  local until the maintainer approves a host release.
  Measured the same day on the RTX 4080, kool's frames of 1920 x 1080 into an OpenGL context: 0.74 ms a frame shared
  against 3.05 ms read back and uploaded, no bytes through the CPU, the same pixels. The shared pictures are taken; the
  fallback is not needed. Still to check: that wgpu and the interface pick the same GPU where a machine has two.

## 2026-12-10

### Decided by design review; open to reversal

- **A crossing of two surfaces stays exactly proven.** The intersection search counts a cell as holding a crossing
  only where its bounds prove the two surfaces cross through it in one arc. A cell is never taken as a crossing because
  the surfaces lie flatter than the tolerance across it: at the angle two near-flush surfaces cross, a cell flat to
  the model's resolution is hardly larger than one the exact bound allows. Near-flush surfaces are answered by tighter
  exact bounds, or by proving the two one surface, never by a tolerance guess.

## 2026-12-11

### Decided by design review; open to reversal

- **A result body carries its operand's derived maps (PERF-81).** A body made from another by removing and adding a
  few faces takes the other's lookup maps patched by the change, instead of rebuilding them from the whole face list.
  The maps are an in-repo persistent map with get, put and remove and no iteration (faces, edges and vertices hash by
  identity, so walking a trie's order would change results from run to run); no new library. Carried values hold
  immutable structures only, never the operand body or its forgettable cells, so a chain of results keeps no old body
  alive. The work lands in vertical slices that each move a counter: first the lookup maps and the result check's
  kept-face bookkeeping read from the change (widening `Body.Descent`), then shells, the spatial index and the rest of
  the check, then the blend build. Face order needs a stable key before lists and box trees can be carried. Done is a
  counted test on disjoint boxes and on one connected shell at 100 and 10,000 faces, every carried value equal to the
  one rebuilt, and a bytes test that carried results at rest hold no more than rebuilt ones. Review: project files
  `design/perf81-carried-body-maps-review-design review.md`.

- **A fillet's centre path is followed from a true centre of its ball (KB-41).** Where a centre of the ball touching
  both faces beside the edge is found, with both feet inside the faces' surfaces, the centre path is the branch of the
  two offsets' meeting through it, walked from it alone; the region about the edge is not covered in cells to find
  every branch first. That branch is the one the search kept: the ball touching both faces beside the edge is the
  fillet's. A centre not found, or a walk that stops at a crease short of the offsets' borders, falls back to the
  search, so no result the search gave is lost. The walk's own steps still grow as one over the crossing's sine; the
  next step is a bound on how the two offsets bend relative to each other, which proves steps growing as one over its
  square root. Review: project files `design/kb41-near-smooth-centre-path-review-design review.md`.

## 2026-12-12

### Decided by design review; open to reversal

- **A STEP file's own small faces are read as the file writes them (KX-16).** A face is taken off at import only where
  it is narrower than 1e-4 mm (the document's fixed precision floor, never the decimals setting, never widened by the
  file's stated accuracy) and its removal, done, is proven to move the solid's boundary by no more than that, with no
  other face renamed or resurfaced. The heal would run on every read of the file's text, so it depends on the text
  alone. On Support Wabeco no face meets the rule: part 17's planar triangles close only by moving corners 5.5e-3 mm,
  and part 4's small face is 5e-3 mm wide, a real face. So nothing is built until a file needs it; an unexpected face
  count is not a defect by itself. Joining faces that lie on one surface is a separate question. Review: project files
  `design/kx16-import-sliver-heal-review-design review.md`.

- **Deleting a picked fillet face takes off the whole fillet (KX-19).** Delete on one face of a fillet takes off the
  fillet it belongs to, the whole tangent chain the face runs on into, and brings back the sharp edges it rounded: the
  result is the same whichever face of the chain was picked. A face that is no fillet comes off alone, closed by the
  faces round it; a fillet whose chain cannot come off as one is deleted as such a face. A reference kernel deletes a
  set round the picked face instead (on Wabeco's Support pour chignole r0.7 slot chain 2 to 11 of its 19 faces, a
  different volume per pick, and refuses three of the picks): that cuts a smooth fillet mid-run with an end the part
  never had, depends on the pick, and refuses where the whole chain always heals, since its sharp edges stood before
  the fillet. It agrees with deleting a Fillet element, which takes its chain off whole (decision 22). A deliberate
  partial removal would be a gesture of its own, not plain Delete.

## 2026-12-15

### Decided by the maintainer, 2026-12-15

- **An edge reference may say which of several edges between its two faces it means.** Until now an edge was named
  only by the two faces it lies between, so where two faces meet along more than one edge (a slot across a face meets
  its floor along two), a fillet or chamfer of one of them took all of them. An edge reference may now also store
  `near`, a point in the solid's own coordinates: the middle of the edge where it was picked. It names the edge
  between the two faces nearest that point; without it, every edge between them, as before. It is written only where
  the two faces share more than one edge. Where two of them lie equally near the point the blend is refused, saying
  so. The maintainer decided to store where the edge is; the form (a point, nearest edge wins, no distance limit) was
  chosen on her instruction to pick the most robust way. It adds no element kind and no stored type: an attribute of
  the same reference, with a format bump (150); older files read as before. Model rules it complies with: elements
  have attributes and no operation is stored; one link mechanism for dependencies. Work: KB-45.

## 2026-12-14

### Decided by the maintainer, 2026-12-14

- **A shell's walls go inward, outward or both.** Until now a Shell element's walls went only inward from the solid's
  faces. A shell may now also grow its walls outward, the solid their hollow. Which way the walls go is chosen as a
  multi-select (inward, outward, either or both) and is stored: two attributes of the same Shell element, with a format
  bump; older files read as inward. It adds no element kind and no stored type, and a negative thickness is never the
  stored form. Open with The thickness of each side where both are chosen; until that is decided a shell taking both is
  refused, saying so. Model rules it complies with: elements have attributes and no operation is stored. Work: KB-43.

## 2026-12-13

### Decided by the maintainer, 2026-12-13

- **A Draft's neutral plane may be any plane or flat face.** Until now a Draft element could name only XY, XZ or YZ
  through a point as its neutral plane. It may now name any plane element or any flat face of the solid, with the pull
  along that plane's normal. This changes what a Draft element stores (an attribute of the same element, with a format
  bump and an upgrade for older files); it adds no element kind. A face or plane named this way is read through the same
  reference and link mechanism every other dependency uses, so the Draft follows it when it moves. Model rules it
  complies with: elements have attributes and no operation is stored; one link mechanism for dependencies. Work: OWN-10.
  As built (format 152): the Draft holds the same plane reference a mirror and a cut by a plane hold, so a plane
  element, a flat face of any solid and a principal plane are one attribute, picked in one field, unlinked and linked
  again as theirs are.
