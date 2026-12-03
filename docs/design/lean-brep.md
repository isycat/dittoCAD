# A leaner B-rep: the RC buggy at rest within 250 MB

Status: proposal, for review. No kernel code until the review is answered.

## The budget and where it stands

The budget for the RC buggy (642 parts, 198 distinct solids, 16 140 faces, 35 751 edges, 2 090 spline surfaces,
6 041 spline curves) is 250 MB live at rest and 0.5 GB at peak.

Measured on dev at a294f3a37, `memcheck.ps1` (jcmd `GC.class_histogram` once the collision work has ended), the window
check opening the buggy:

| Point | Live |
|---|---:|
| Start of the memory pass | 495 MB |
| Now, at rest | 436 to 453 MB |
| Peak heap after a young collection, during the collision search | about 1.2 GB |

What holds it, from a heap dump at rest (`hprof.py`, `retained.py`, `anchor.py` in the pass's scratch; each figure is
what one holder keeps alone, or the objects first reached through it, at the JVM's real sizes):

| Holder | MB | Whose |
|---|---:|---|
| Source B-rep of the 198 solids: faces, edges, loops, coedges, vertices, surfaces, curves | about 95 | kernel |
| Reads kept with it for bodies in use: face work, shape reads, curve reads, box trees, kept bounds, midpoints, sums | about 55 | kernel |
| Moved copies of placed parts: 237 bodies whose 45 000 edges and 20 000 faces were made as they were read | about 25 | placement |
| Picking: edges, vertices and their trees, built per placed part (644) rather than per solid (198) | about 45 | placement |
| Display meshes (positions, normals, corners, edge polylines) | about 45 | kernel, viewport |
| Print meshes made ahead (UX-44) | about 30 | exchange |
| The STEP text each imported feature keeps | 15 | model |
| UI, render and the rest | about 60 | various |

The placement thread takes the moved copies and the picking (about 60 MB together). This note is about the kernel's
share, about 150 MB, which is what stands between about 380 MB and the budget.

## Rules this design keeps

- No edit is slower. Edits stay instant, so what an edit reads is never dropped at rest to be worked out again (the
  coordinator's call on letting go of reads of bodies in use: no).
- Work is counted, never timed: every change lands with a test that counts objects or bytes kept, and the work tests
  that exist stay green.
- The model is untouched: no element, row or stored type changes. Everything here is how derived data and the B-rep's
  own objects are laid out in memory.
- Identity stays. `Face`, `Edge`, `Vertex`, `Loop` and `Coedge` stay objects that are compared by identity and used as
  map keys across the kernel, model and UI. This note shrinks them and what hangs off them; it does not replace them
  with views.

## Where the kernel's 150 MB goes

From the histogram at rest (real sizes):

- 1.23 million `Vec3` (39 MB). The largest holders: the corners of `Aabb`s (about 570 000, 18 MB), frames of circles,
  planes and cylinders (four each, about 140 000, 4.5 MB), spline control points, vertices, kept edge midpoints, and
  spline read points.
- 285 000 `Aabb` (4.6 MB, and their 18 MB of corners). Held by edges (`boundsKept`, `boxKept`, 70 000), kernel box
  tree nodes (106 000), faces (`boundsKept`, `boxKept`, 45 000), face work (`extentKept`, `holdingKept`, 18 000) and
  viewport face layers.
- `AtRest`'s weak list: 217 000 `Listed`, `Weak` and `WeakReference` triples (about 12 MB). One for each read listed
  since the last rest, kept listed while its body is in use.
- 80 000 `Edge` (7.1 MB at 88 bytes), 54 000 `Face` (4.3 MB), 161 000 `Coedge` (2.6 MB), 35 000 `FaceWork` (2.8 MB),
  76 000 `KeptAmong` (1.2 MB). An edge carries 15 reference fields, most of them null at rest or holding an empty list.
- Kernel box trees (`math.BoxTree`, about 30 MB): an `Aabb` and two `Vec3` per node, besides each leaf's packed corners.
- Spline curves keep their control points twice, as `List<Vec3>` and as packed `xs`, `ys`, `zs`; `knots` as boxed
  lists where the file gave them (about 3 MB); each basis an `overGaps` table of (degree + 1) times its knots.
- Traced intersection curves: `TraceNumbers` (about 8 MB), already packed.

## Proposals

Each is independent and lands alone with its own counting test. Gains are estimates at real sizes for the buggy at
rest.

### 1. Boxes kept as numbers (about 12 MB)

An `Aabb` is three objects: the box and two `Vec3`, 80 bytes for 48 of numbers. Where a box is kept rather than
passed, it is kept as numbers:

- `Edge.bounds`/`box`, `Face.bounds`/`box`, `FaceWork.extent`/`holding`: a `DoubleArray(6)` each where computed (64
  bytes with its header), or, better, one per body: the body's edges' boxes in one `DoubleArray`, indexed by an edge's
  index in the body (`Body.Known` already orders them). An `Aabb` is made where a caller asks for one, as now.
- Kernel `BoxTree` nodes keep their box as six fields of the node, not an `Aabb`. Searches that pass the node's box to
  a predicate (`where`, `found`) get it as numbers through a new predicate type, as the leaves already do.

Reading a box as numbers is no slower than through two references. The tests: bytes kept per edge, per face and per
tree node, counted with `retainedBytes`.

### 2. An edge's and a face's rarely kept reads gathered off the object (about 6 MB)

Of an edge's fields, `midpointKept`, `endGapKept` (a boxed `Double`), `drawings`, `areas`, `outlines`, `sums`,
`roughSums`, `contacts` and `reads` are null or empty on most edges at rest. They move into one `EdgeReads` object the
edge makes when it first keeps any of them (it already makes one to list with `AtRest`), so a bare edge is its curve,
its ends, its vertices, its box index and that one reference: about 40 bytes rather than 88. The same for `Face`
(`reachKept`, `measureKept`, `aloneKept`, `edgeTreeKept`) and `FaceWork`'s rarely kept fields. `endGapKept` and
`reachKept` become plain doubles, not a number where not yet worked out.

What is read on every edit (curve, vertices, box) stays one hop away. What moves is read rarely and is one hop further.

### 3. `AtRest` lists a body, not each read (about 10 MB)

`AtRest` lists every read it may let go: 217 000 entries at rest, each three objects. Listing instead the body (or the
face or edge) whose read was made, once, with a flag on the face or edge that something of it is kept, makes the list
as long as the faces and edges with reads (tens of thousands), and the flag replaces `Listed` and `Weak` for each read.
`forEachHeld` already walks a body's faces and edges to find what each holds, so a rest's work does not change: it is
still counted by what changed since the last rest (`restedOver`).

### 4. Frames, lines and control points as numbers (about 8 MB)

- `Frame` keeps its origin and three axes as twelve doubles, not four `Vec3` (152 bytes to 112), and a frame whose axes
  are the world's shares `Vec3.X`, `Vec3.Y` and `Vec3.Z` where it hands them out.
- `Line` keeps origin and direction as six doubles.
- `BSplineCurve` and `BSplineSurface` keep their control points once, packed (the `xs`, `ys`, `zs` they evaluate
  through), and hand out `points` as a list read from them, as `PackedPoints` does for meshes. `knots` given as a boxed
  list are kept unboxed.

These are data classes whose `points`, `frame` and `knots` are read across the kernel, so each keeps its public
property and changes only what it stores.

### 5. Kernel box trees as flat arrays (about 10 MB)

`math.BoxTree` is a tree of `Split` and `Leaf` objects, each with an `Aabb`. It becomes what `viewport.BoxTree` already
is: nodes in flat arrays (box numbers, first item, count, second child), the leaves' corners in one array. Searches
walk an index rather than objects. `viewport.BoxTree` shows the layout: about a fifth of the bytes a box of the
object tree takes. Work tests (`tests` counted in `overlapping`, nodes visited) stay the same, since the tree's shape is
the same.

### 6. Display meshes' corners in 16 bits (about 7 MB)

A face's mesh almost never has 65 536 points. Its corners are kept as a `ShortArray` where it has fewer, and handed out
as an `IntArray` view only where a caller needs one. The render upload takes 16-bit indices (WebGPU's `uint16` index
format) per face batch. This touches about 60 call sites in the kernel, viewport, render and model, so it comes last.

### Not proposed

- Letting go at rest of reads of bodies in use (decided against: edits stay instant).
- Dropping the STEP text an imported feature keeps (15 MB). It is the feature's definition: written when the document
  is saved, and the key its solids are read and cached by. It is already packed to about 40% of the file. Spilling it to
  disk until it is next needed would make saving and a cache miss read the disk, and an unsaved document has no file of
  its own to spill to.
- Replacing faces and edges with views over a columnar store. It would reach well below the budget, but identity
  (`===`, map keys) is relied on across the kernel, model and UI, and views made on demand would either break it or
  need a weak table that costs what it saves.

## What it adds up to

| Step | MB at rest |
|---|---:|
| Now | about 440 |
| Placement thread: moved copies and picking per solid | about -60 |
| 1. Boxes as numbers | about -12 |
| 2. Rare reads off the object | about -6 |
| 3. AtRest lists bodies | about -10 |
| 4. Frames, lines, control points as numbers | about -8 |
| 5. Kernel box trees flat | about -10 |
| 6. Display mesh corners in 16 bits | about -7 |
| Total | about 330 |

These six steps don't reach 250 MB. The rest of the gap, about 80 MB, is the source B-rep itself and the reads that
keep edits instant. There are two ways to close it, and both are the owner's call:

- Keep the reads of parts that are not open in a packed form: the same numbers, read where an edit asks, without the
  objects. This is a larger redesign of `FaceWork`, `ShapeRead` and the curve reads, and it is not designed here.
- Or set the budget for a 642-part assembly at what instant edits need, and hold the rest of the app to it.

## Order

3, 1, 2, 5 and 4 are each one kernel change with a counting test, and each runs the kernel gate. 6 crosses modules
and comes last. Every step reports live memory at rest and at peak after it lands.
