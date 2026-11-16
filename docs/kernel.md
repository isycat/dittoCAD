# The dittoCAD kernel

What the geometry kernel (`dittocad-kernel`) is, how it works, where it differs from the kernels CAD is built on
today, and where it is the same as them. Written 2026-11-16 from the code as it stands on `dev`. The plan
([implementation-plan.md](implementation-plan.md), §1 and §3) says what is proven by tests and what is still a gap; this
document says how the parts fit, and does not repeat that table.

What is said here of other kernels (another kernel) comes from their public documentation and
published descriptions. Nothing about them was measured for this document, and no speed is compared.

## 1. What it is

A boundary-representation (B-rep) solid modeller written in Kotlin, in common code: the same source builds for the JVM
(the desktop app) and for Wasm (the browser). It has no native part and no other kernel underneath
([manifesto](dittoCAD-MANIFESTO.md) §3.4). About 26,100 lines in 110 files, with 626 tests in common code. Its one
dependency is `dittocad-numbers`, the exact numbers and the messages failures are written in.

| Package | What it holds |
|---|---|
| `math` | Vectors, frames, transforms, a box tree for finding what is near a point or a segment |
| `exact` | Exact numbers (Shewchuk expansions, rationals, `a + b√d`), sign-exact predicates, exact planes, cylinders, spheres and conics |
| `geometry` | Curves and surfaces, how two surfaces meet, tracing of the curves they share, where a curve meets a surface |
| `topology` | Vertex, edge, coedge, loop, face, body; face names; where a point lies on a face or in a solid |
| `construct` | Solids from profiles (extrude, revolve, sweep), offsets, shells, drafts, moving and deleting faces, finding fillets and chamfers on any body |
| `boolean` | Union, subtraction, intersection |
| `blend` | Fillets and chamfers |
| `check` | The structural check of a body; volume, area and centroid |
| `mesh` | Display meshes |
| `diagnostics` | `Outcome` and `Failure`: how every operation says what it could not do |

The kernel knows nothing of features, documents or the interface. `dittocad-model` evaluates features by calling it;
`dittocad-exchange` reads and writes STEP by mapping to its topology one for one.

## 2. The model

### Topology

A `Body` is a set of closed, oriented faces in one or more connected shells. A `Face` is a bounded region of one
`Surface`, with a flag saying whether its outward normal is the surface's natural normal or the opposite, and its
boundary as `Loop`s of `Coedge`s. A coedge is one face's use of an `Edge`, forward or reversed. An edge is a piece of
one `Curve` between two parameters, with a `Vertex` at each end; a closed edge has one vertex. Every edge of a valid
body is used exactly twice, once each way.

Three things about it are decisions rather than conventions:

- **It is immutable.** No operation changes a body. Each returns a new one that shares every face, edge and vertex it
  did not change. Undo, a cache of each feature's result and meshing the faces of one body on several threads need no
  locks and no copies. What is derived from topology (a face's box, an edge's division for the mesh) is computed on
  first use and kept with it.
- **Identity is by object.** Two vertices at one position are two vertices until an operation unifies them. Whether two
  faces share an edge is a question of references, never of comparing coordinates.
- **Only solids.** Every body is a closed two-manifold. Where a result's solids touch along an edge or at a point, they
  are separated into shells of their own (`boolean/Manifold.kt`). There are no sheet, wire or mixed-dimension bodies.

### Names

Every face has a `FaceName` that says what made it: `F1.top`, `F3.side0`, a fillet between two faces
`F5[F1.top|F3.side0]`. A piece of a split face adds what bounds it; faces merged into one keep every name they
answered to (`Face.origins`). The same model evaluated again gives the same names, and an unrelated edit neither
renames a face nor gives its name to another. Features refer to faces and edges by these names. Naming is part of each
kernel operation, not a layer added above the kernel.

### Geometry

Surfaces: plane, cylinder, cone, sphere, torus; B-spline surfaces, rational or not (NURBS), evaluated from their
definition; and surfaces defined by what makes them, evaluated on demand:

- `Pipe`: what a ball sweeps as its centre runs along a spine, the surface of a fillet along a curved edge.
- `Ruled`: straight segments between two curves at the same parameter, a chamfer along a curved edge.
- `SetbackPatch`: an n-sided corner patch defined by its boundary curves and the tangent planes across them.

Curves: line, circle, ellipse, parabola, B-spline; and curves defined by the surfaces they lie on:

- `IntersectionCurve`: one branch of the curve where two surfaces meet. The two surfaces are its definition. A cached
  trace says which branch it is and bounds how far its polyline lies from the curve. Every point asked of it is found
  by projection onto both surfaces.
- `TouchingBranch`: a branch that leaves a point where two surfaces touch rather than cross.
- `ContactCurve`, `NormalFoot`, `SectionAcross`, `MitreSeam`: where a rolling ball touches a face, where a chamfer cuts
  one, where a face cuts a blend across its sections, where two fillets of one radius meet.

Nothing is fitted. A fillet on a curved edge is not approximated by a B-spline surface, and the curve where two faces
meet is not approximated by a B-spline curve. B-splines appear only where data arrives as B-splines (a STEP file's
free-form faces) and are then evaluated as written, never refitted.

An edge holds its curve in space and nothing else: there are no stored curves in a surface's parameter plane. Where a
face's boundary is needed in parameters (to mesh it, to measure it, to ask whether a point is inside it) it is found
from the edges at that moment (`ParameterRim`).

## 3. Numbers and decisions

One resolution holds for the whole model: two points nearer than 10⁻⁷ mm are one point, and two directions nearer than
10⁻¹⁰ rad are one direction (`Tolerance`). Entities carry no tolerances of their own. A solid the kernel made keeps
every edge on both its faces to that resolution.

A solid read from a file may not: its writer fitted each edge to its own tolerance. Two things happen on reading.
An edge written as a fitted B-spline between two surfaces of closed form is laid again on the curve where those surfaces
meet (`withEdgesOnTheirFaces`), so it lies on both exactly. What still strays is measured, and operations on that solid
run at the coarser resolution its own edges keep (`Tolerance.over`), up to one micron (`LOOSEST_FIT`). Beyond a micron
a solid is treated as wrong, not as loose, and the check of the result says where.

Decisions are made exactly where they are built so far:

- `Predicates` gives the sign of an orientation or in-circle test correctly for any doubles: a floating-point filter
  first, exact expansion arithmetic only when the filter cannot decide.
- Whether two planes, cylinders or spheres are one surface is decided on exact rational definitions
  (`exact/Coincidence.kt`).
- Whether two conics touch is the discriminant of their pencil's cubic being exactly zero (`exact/Conic.kt`); the
  points where a cylinder's lines touch another quadric are found the same way (`exact/RulingContact.kt`).

Elsewhere decisions still use the resolution. The plan (§2 *Numbers*, §3 *Principles*) lists what has moved to exact
decisions and what has not.

## 4. How the operations work

### Where two surfaces meet

`intersect(a, b)` gives the curves two surfaces share, the points where those curves cross, and which curves the
surfaces touch along without crossing. It answers in closed form where one exists: a plane with a plane, a cylinder
or a sphere, and with a torus or a cone it cuts square to the axis or through it; parallel cylinders; spheres; a torus
or a cone with a surface about its own axis. For crossed cylinders of any radii and a cylinder against a sphere it
solves a quadratic along each line of the cylinder, with branches starting at the lines that touch the other surface.

Every other pair is traced (`geometry/Tracing.kt`). The region is divided into cells. A cell farther from either
surface than its own half-diagonal holds no point of the curve and is dropped. A cell small enough that both surfaces
are nearly flat in it, and whose normals cannot become parallel, holds the curve only as arcs that cross it, and gives
a seed. Each seed is marched both ways in steps whose bend is bounded, until the branch closes or leaves the region.
Cells where the normals cannot be told apart are where the surfaces may touch; the touching point is found by Newton's
method and the branches leaving it are started along the directions the two curvatures leave open.

### Booleans

1. **Imprint** (`Arrangement`): pairs of faces whose boxes overlap are found by a sweep. Intersections are found in
   order of dimension (vertex on vertex, vertex on edge, edge through face, face through face) and every point found
   is unified with those found before, so one crossing reached from several faces is one vertex.
2. **Split** (`RegionTracer`): each face is cut into the regions its old boundary and its new curves bound.
3. **Classify**: each region lies inside, outside or on the other solid, decided by a ray from a point of its own, and
   spread to the regions it joins across edges the other solid did not cut.
4. **Select** by the kind of Boolean, **simplify** (`Simplifier`: faces on one surface with nothing left between them
   merge, edges on one curve join) and **separate** solids that only touch.

The target keeps its face names and the tool's faces keep theirs.

### Fillets and chamfers

A fillet is the surface a ball of the radius touches as it rolls along the edge in contact with both faces. A chamfer
cuts each face at its distance from the edge. Both are built directly from exact pieces, not by cutting a tool away
with a Boolean:

- Along each edge, one swept face: a cylinder or a plane along a straight edge between planes, a torus or a cone round
  a circular rim, a `Pipe` or a `Ruled` surface along any other edge. The centre path of a rolling ball is the curve
  where the two faces' offsets meet.
- Every face the blend touches is rebuilt with the blend's contact curve in place of the edge.
- At each vertex a `Joint` says where each edge and contact now ends and what closes the corner: a mitre where two
  blends meet, a sphere's patch where three fillets of one radius meet (`BallCorner`), a set-back patch where sizes
  differ (`SetbackCorner`), a shared section where a blend runs on smoothly into the next (`SmoothRun`), a cut by the
  third face where a blend ends.

Where that construction does not apply (a blend as large as a face beside its edge, or larger) the blend's section
is swept along the edge and cut from the body, or added to it in an inside corner (`SectionCut`). The blend keeps its
surface and ends on whichever face it grows past. The result is checked like any other
body.

### Moving and deleting faces

Faces are edited on any body, one read from a file as well as one made here. `Rounds` and `ChamferMoves` find the
fillets and chamfers a body has, whatever made them, so that they can be taken off, resized, or carried with a face
that moves. A face moved along its normal goes onto its surface's offset, and every vertex and edge round it is found
again where the moved surfaces meet (`Resurfacing`). Where the move changes how the faces meet (a face closes up, an
edge flips, a corner splits) it is taken through each change in turn (`FaceWalk`). Deleting faces (`Heals`) closes the
gap with the faces round it: a fillet gives back its sharp edge, a hole or pocket is filled. What comes of a delete is
checked: it is a whole solid or a refusal. A face that cannot go alone is offered with what it is part of
(`Heals.wholeOf`): the faces round it are taken a ring at a time, never crossing the rim of an opening into the face it
opens in, each ring with whatever it cuts off from the rest (`Neighbours`), until the gap heals and no other face goes
with them. One wall of a pocket goes with the pocket, a boss's cap with the boss and what stands on it.

### Measuring and checking

Volume, area and centroid are integrals over the exact faces, taken round each face's boundary by Green's theorem with
Gauss rules: exact where the integrand is a polynomial, and elsewhere refined until two rules agree
(`check/MassProperties.kt`). They are not read from a mesh.

`BodyCheck` is the structural check: every loop closed, every edge used twice in opposite directions, the
Euler–Poincaré count, faces oriented outward, no two edges of a face crossing, no face without area. Booleans, blends
and face edits run it on what they made before they return it.

### Meshing

Display meshes keep within a chord tolerance of the exact faces. An edge's division depends on the edge alone, so the
meshes of the two faces beside it meet without cracks. Each face is triangulated in a chart of its parameters by a
constrained Delaunay triangulation using the exact predicates, then refined until every triangle is within tolerance.
Faces are independent pieces of work and run side by side. A body an edit left some faces of keeps those faces' meshes.

## 5. Failures

Every operation returns an `Outcome`: the value, or a `Failure` with a kind, a message, the points and faces it is
about, and a fix where one is known. The kinds are causes the kernel established: geometry it has no intersection for
yet, a boundary that does not close, a region it could not classify, a result that failed the check, an input with no
geometric answer, a limit exceeded. An operation that cannot finish never returns a guess.

No loop runs without end: each has a limit its input gives, and past it the operation fails with `LIMIT_EXCEEDED`.
Work that is no longer wanted (an evaluation an edit superseded) is dropped where it stands. A fault of the kernel's
own, an exception it did not raise as a failure, is turned into a failure at the operation's boundary with where it
stopped, so one face that cannot be meshed or moved is that face's problem and not the document's.

Performance tests count work (surface pairs intersected, traces marched, bodies built, faces meshed) and never time
it, so they give the same answer on every machine.

## 6. What is different from other kernels

| | dittoCAD | another kernel |
|---|---|---|
| Tolerances | One model resolution. No tolerance stored on any entity. A loose file is repaired on reading and worked at one coarser resolution for that solid, a micron at most | Tolerant modelling: edges and vertices carry their own tolerances, which operations read and may enlarge |
| Curves where surfaces meet | Defined by the two surfaces; a trace picks the branch and is a cache. No fitting | another kernel keeps such curves by their two surfaces with a chart, much as here. another kernel keeps a definition with a fitted B-spline beside it. another kernel stores an approximating B-spline curve, with curves in each face's parameter plane |
| Blend surfaces | Canonical surfaces where the blend is one, else exact procedural surfaces evaluated on demand | another kernel keep rolling-ball blends procedurally too, another kernel with a B-spline approximation; another kernel builds B-spline approximations |
| Decisions | Exact predicates and exact rational definitions where built; the resolution elsewhere | Floating point compared against tolerances throughout |
| Face and edge identity | Names made by the kernel in every operation, stable across evaluations | Not in the kernel: applications build persistent naming above it from tags, attributes and tracking data (another kernel offers one in its application framework) |
| Change | Immutable bodies that share what did not change | Bodies changed in place, with roll-back or history kept by the kernel |
| Failures | A typed value naming the cause, the faces, the points and a fix; results checked before they are returned | Error codes and status reports; checking a body is a call the application chooses to make |
| Kinds of body | Closed manifold solids only | Also sheets, wires and, in another kernel, non-manifold and mixed-dimension bodies |
| Platform | Kotlin common code: one source for the JVM and for Wasm in a browser | Native C or C++ libraries |
| Breadth | The MVP's operations, many surface pairs and corner cases still gaps (plan §1) | Decades of coverage: lofts, general sweeps, variable blends, surfacing, healing, at industrial scale |

The last row is the honest size of the gap. The others are the bets: that a model with no stored approximation and no
per-entity tolerance does not accumulate the drift that tolerant models have to be healed of, and that names and
failures built into each operation make references and errors better than layers above a kernel can.

## 7. What is the same

Most of what a kernel is has been settled for decades, and dittoCAD keeps it.

- **The B-rep itself.** Body, shell, face, loop, coedge (another kernel's fin), edge, vertex; a face as a bounded region of
  an unbounded surface with a sense flag; an edge as a bounded piece of a curve. This is the topology of another kernel, of
  another kernel and of STEP AP203/214/242, which is why STEP solids map onto it one for one. Validity is the same too: closed
  loops, each edge used twice in opposite senses, Euler–Poincaré.
- **The surface and curve types.** Plane, cylinder, cone, sphere, torus, NURBS; line, circle, ellipse, B-spline. Their
  parameterisations follow the usual conventions (an angle about the axis and a height or a second angle).
- **A model resolution.** A linear and an angular resolution fixed for the model is how another kernel (10⁻⁸ of its unit,
  10⁻¹¹ rad), another kernel (`resabs` 10⁻⁶, `resnor` 10⁻¹⁰) and another kernel (`Precision::Confusion` 10⁻⁷) work as well. The
  difference is in what is layered on it, not in having one.
- **Surface intersection.** Closed forms for the simple pairs and marching from seeds for the rest, with separate
  treatment of points where surfaces touch, is the standard family of methods. What dittoCAD adds is that the cover
  the seeds come from and the bend of each step are proven, not sampled.
- **The Boolean.** Imprint, split, classify by ray, select, merge: every B-rep kernel's Boolean has these stages.
- **What a fillet and a chamfer are.** A constant-radius fillet is a rolling-ball blend, its centre path where the
  offset faces meet, its rails the contact curves; corners are spheres, mitres and set-back patches. These are the
  definitions another kernel use, so a fillet made here and one made there on the same edge are the same surface.
- **Direct editing.** Offsetting, moving, tapering and deleting faces with the neighbours extended to close the gap
  are the local operations the commercial kernels offer; so is recognising blends on a body that carries no history.
- **Mass properties** from integrals over the exact boundary, and **display meshes** from triangulating each face in
  its parameter plane with shared edge divisions, are done as everywhere.
- **Spatial search** with box trees and sweeps over boxes.

A file from another system therefore means here what it meant there, and a user's expectation of what a fillet, a
shell or a Boolean gives carries over unchanged. Where dittoCAD refuses something another system accepts, that is a
gap in this kernel's coverage and is listed in the plan, not a difference in what the operation means.
