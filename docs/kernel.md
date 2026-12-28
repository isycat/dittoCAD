# The dittoCAD kernel

What the geometry kernel (`dittocad-kernel`) is, how it works, where it differs from the kernels CAD is built on
today, and where it is the same as them. Written 2026-11-16 from the code as it stands on `dev`. The plan
([implementation-plan.md](implementation-plan.md), §1 and §3) says what is proven by tests and what is still a gap; this
document says how the parts fit, and does not repeat that table.

What is said here of other kernels (another kernel) comes from their public documentation and
published descriptions, except §8, which reports a measured comparison with another kernel on the same
solids. That comparison is of results; speeds are in its own report and are not compared here.

## 1. What it is

A boundary-representation (B-rep) solid modeller written in Kotlin, in common code: the same source builds for the JVM
(the desktop app) and for Wasm (the browser). It has no native part and no other kernel underneath
([manifesto](dittoCAD-MANIFESTO.md) §3.4). About 27,800 lines in 116 files, with 674 tests in common code (2026-11-16). Its one
dependency is `dittocad-numbers`, the exact numbers and the messages failures are written in.

| Package | What it holds |
|---|---|
| `math` | Vectors, frames, transforms, a box tree for finding what is near a point or a segment |
| `exact` | Exact numbers (Shewchuk expansions, rationals, `a + b√d`), sign-exact predicates, exact planes, cylinders, spheres and conics |
| `geometry` | Curves and surfaces, how two surfaces meet, tracing of the curves they share, where a curve meets a surface |
| `topology` | Vertex, edge, coedge, loop, face, body; face names; where a point lies on a face or in a solid |
| `construct` | Solids from profiles (extrude, revolve, sweep, loft), offsets, shells, drafts, moving and deleting faces, finding fillets and chamfers on any body |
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

A face with no loops is the whole of a surface that closes every way round: a ball's sphere, a ring's torus, a B-spline
surface closed both ways (`WholeFaces.kt`). A seam is the surface's parameters' alone, never an edge: a ball is one face
with no edges, as is a ring. A face of a sphere may hold one of its poles, as a dome does, and keeps its edges off them
(`poledClear`). What is worked out of a boundary is worked out of a whole face's tiles, pieces of it each within one span
of its surface's parameters: its mesh and its measures. A Boolean cuts every face that holds a pole or a whole surface in
such pieces (`cutTilesOf`), and joins again what of them it does not part: pieces that bound each other on every side
are one whole face again, and a sphere's pieces join on the sphere framed with a pole in a loop of what bounds them.
A face of a torus that goes round its tube, as a bent pipe's wall or a ring cut or notched, lies in no one span of the
torus's parameters and is one face all the same (`RoundTheTube.kt`): its tiles are what lies above and below a plane
square to the axis that its edges stand clear of. A ring turned part of a turn, and a ring a Boolean cuts, keep one face
of their torus for each region left of it.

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
- `Ruled`: straight segments between two curves at the same parameter, a chamfer along a curved edge. Its curvature is
  measured at a grid about a point, half as much again, as a B-spline's is, so other surfaces' curves across it are traced.

Curves: line, circle, ellipse, parabola, B-spline; and curves defined by the surfaces they lie on:

- `IntersectionCurve`: one branch of the curve where two surfaces meet. The two surfaces are its definition. A cached
  trace says which branch it is and bounds how far its polyline lies from the curve. Every point asked of it is found
  by projection onto both surfaces.
- `TouchingBranch`: a branch that leaves a point where two surfaces touch rather than cross.
- `ContactCurve`, `NormalFoot`, `SectionAcross`, `MitreSeam`: where a rolling ball touches a face, where a chamfer cuts
  one, where a face cuts a blend across its sections, where two fillets of one radius meet.
- `ChordSide`: the far curve of a side of a blend's cutter, each point a fixed lift out from a contact square to the
  chord between the blend's two contacts.

Nothing is fitted. A fillet on a curved edge is not approximated by a B-spline surface, and the curve where two faces
meet is not approximated by a B-spline curve. B-splines appear only where data arrives as B-splines (a STEP file's
free-form faces) and are then evaluated as written, never refitted.

An edge holds its curve in space and nothing else: there are no stored curves in a surface's parameter plane. Where a
face's boundary is needed in parameters (to mesh it, to measure it, to ask whether a point is inside it) it is found
from the edges at that moment (`ParameterRim`).

### B-splines and NURBS

A `BSplineSurface` or `BSplineCurve` is held as the file wrote it: degree, knots, control points and, if rational,
weights (`geometry/BSpline.kt`). Points and derivatives come from the definition by de Boor's algorithm. Three things
are needed of a B-spline besides evaluating it, and each is built for the shapes real files contain:

- **The nearest point.** A search starts from points spread through every knot span, at least four to a span and never
  fewer than the degree (`Basis.perPiece`), so a high-degree patch that bends several times within one span is not
  missed. A Newton search runs from the best start. When it stalls, the next-best starts are tried (`otherStarts`), and on a
  high-degree patch the step is shortened. A point counts as on the surface within 10⁻⁹ mm. A piece, a row or a column
  of the spread whose box lies further than the nearest found yet, or than any part beside its points reaches, is passed
  over whole (`SpreadRows`, `PieceFans`): what is passed over could not have changed the result.
- **How finely to draw it.** A curve or a face is divided according to how much its chords bend. Where a curve comes to rest at an
  end (its first derivative is zero there, as in a cubic written with a doubled control point) the bend is read from the
  circle through three points rather than from the derivatives, which give nothing there.
- **Splitting and closing.** `BSplineClamping` cuts a surface at a parameter into two exact pieces by knot insertion.
  `BSplineClosing` recognises a surface whose edge closes to a point (a dome's pole) or onto its opposite edge (a band
  round a period), so the face needs no boundary edge there. A face whose loops run round such a surface on the whole holds the side
  they leave on their left: a dome's rim alone bounds the dome up to its pole, on a sphere or on a B-spline patch whose
  last row is the pole (`DomeTest`).
- **Lying on a quadric.** A file writes a cylinder's wall, a flat or a ball as a B-spline that lies on it to the file's
  accuracy. Whether a B-spline lies within the tolerance of a plane, a cylinder or a sphere, or keeps to one side of it
  crossing it nowhere, is proven, not sampled (`SplineOnQuadric.kt`): the quadric's implicit value along each Bézier
  piece of the surface is a polynomial bounded by its Bernstein coefficients, and a piece they do not settle is halved
  until they do or one of its points does not keep the bound. Past its border, as far as faces on it reach, a
  B-spline runs on along its slope, so a point out there is a border point moved across the plane it touches. Either
  the surface keeps within the tolerance less that reach, whatever the tilt, or it keeps within half the tolerance and
  each border keeps within the rest: the plane it touches tilts from the quadric's by less than the rest allows over the
  reach (a polynomial along the border, bounded the same way), or the border lies far enough off on the kept side. A surface that lies on the quadric meets it as one
  surface (`Coincident`); one that keeps to one side touches it at most and is met in no curve, with no search along
  where it rests on it (`SplineOnAQuadricTest`).

Surfaces of linear extrusion and of revolution, and offsets of B-spline surfaces (`OffsetSurface`), are evaluated from
their curve or base surface. They are not converted to B-splines.

### Exact and approximate

| Kind of geometry | How it is held | Where an approximation enters |
|---|---|---|
| Planes, quadrics, tori, lines, conics | Closed form | Nowhere. Coincidence and tangency of planes, cylinders, spheres and conics are decided in exact arithmetic |
| B-spline and NURBS curves and surfaces | As written | Not in the definition. The nearest-point search is iterative, to 10⁻⁹ mm |
| Where two surfaces meet | `IntersectionCurve`, by its two surfaces | The trace is a cache that picks the branch. Every point asked for is projected onto both surfaces |
| Fillets, chamfers, corner patches | A canonical surface where the blend is one, else `Pipe` or `Ruled` | Not in the definition. Points are found by solving the rolling-ball conditions |
| Display meshes | Triangles within a chord tolerance | Always: a mesh is an approximation |
| Volume, area, centroid | Integrals over the exact faces | Gauss rules: exact for polynomials (planar faces, and B-spline patches of degree 4 or less along a direction: `exactAlongU`, `exactAlongV`); elsewhere refined until two rules agree |
| STEP export of procedural surfaces | A cubic B-spline fitted within a tolerance (`exchange/step/SurfaceFit.kt`) | On writing only. The model keeps the exact surface |

## 3. Numbers and decisions

One resolution holds for the whole model: two points nearer than 10⁻⁷ mm are one point, and two directions nearer than
10⁻¹⁰ rad are one direction (`Tolerance`). Entities carry no tolerances of their own. A solid the kernel made keeps
every edge on both its faces to that resolution.

A solid read from a file may not: its writer fitted each edge to its own tolerance. Two things happen on reading.
An edge written as a fitted B-spline between two surfaces of closed form is laid again on the curve where those surfaces
meet (`withEdgesOnTheirFaces`), so it lies on both exactly. What still strays is measured, and operations on that solid
run at the coarser resolution its own edges keep (`Tolerance.over`), up to one micron (`LOOSEST_FIT`). An edge further
off is held as loosely as it lies, and the rest of the solid is worked at the accuracy it keeps (below).

The edges a file wrote less than a micron off their faces are left as written on reading, and laid only where an edit
needs them (`editedOn`). An edit is made of the solid as written; where that is refused, or its new edges lie as loose as
the file's there, it is made again of the solid laid near it, which is taken where its edges lie nearer and it leaves
fewer creases, or as many with no more faces. It is made once where laying changes neither the solid nor its accuracy, and
where a blend is refused for its size or for the way the solid runs on past its ends (`isOfLooseEdges`). A solid fitted loosely all round agrees with itself: worked more finely than
the rest of it was written, faces that touch look like faces that cross. Laid (`laidBeside`) are those of the faces the edit changes and of the faces beside them, where they lie between two
surfaces of closed form, each on the curve the two meet in, and a vertex of such edges where the surfaces round it meet.
A fitted B-spline is laid on whatever curve that is, a line or a conic only on another line or conic. No edge moves
further than twice its stray, and an edge is left as written where no curve of its faces follows it, beside a B-spline
face, or where its ends would then lie further from its vertices. The two faces of an edge take it together, so an
edited face and a neighbour left as the file wrote it still share their edges. Opening costs nothing more, the solid as
read never changes, what is laid is kept for a drag's next step, and nothing of it is stored.

### Loose solids

A loose solid is worked at the resolution its own edges keep, and its looseness is not spread to the rest of the
model. Three rules apply this in a Boolean or a face edit:

- **The working resolution.** `Tolerance.over(bodies)` takes the largest distance by which any operand's edges stray
  from their faces. If that is within `LOOSEST_FIT` (10⁻³ mm), a face edit runs at twice that distance. Otherwise it
  runs at the model resolution, the edges further off held each as loosely as it lies (below). An edit made of
  edges laid is held to the accuracy kept near the faces it changes where that is finer (`Tolerance.beside`): one loose edge at the far end of a
  part does not make the edges of a new fillet loose. A file's edge between a wall and the round it runs into may lie
  on both to within that accuracy and yet microns to the side of the line they touch along, where they stand at a small
  angle: a fillet ending there takes them for touching where neither passes the other by more than the accuracy
  (`smoothInto`, `FilletEndsAtALooseCornerTest`). Where solids meet in a
  Boolean, `Tolerance.meeting(bodies)` takes instead the largest stray within `LOOSEST_FIT` (`Body.heldFit`), its
  angular resolution coarsened in proportion: faces of different solids share no edge to be held loosely, and a file
  seats its parts one in another (a screw in its hole, its surfaces a tenth of a micron off the hole's) no closer than
  it made each part, so at the model's resolution they would cross in slivers or be traced cell by cell
  (`LooseFilePartsSeatedTest`). A face edit is not worked that coarsely: a fillet's ball would be taken to reach the
  edges it passes within that accuracy (`topology/BodyQueries.kt`).
- **Tolerant vertices only where needed.** `Body.looseness` records how far each edge of a solid strays, with no cap.
  In the imprint (`Arrangement`), a new curve may stop at a vertex of such an edge if it passes within the larger of
  `LOOSEST_FIT` and four times that stray (`TANGENT_REACH`). The factor is needed where a wall meets its round at a
  tangent: there a small stray across the edge becomes a much larger one along it. Where a loose edge crosses a face of the
  other solid, the crossing may be met as far off as the stray over the sine of the angle it crosses at (two gears'
  teeth in line contact cross at a third of a degree). Two vertices a curve would stop at that lie at one place on it,
  nearer each other along it than either lies off it, are one stop: the nearer vertex. Every vertex accepted this way is
  recorded with its distance (`loosened`). Only the ends of loose edges get this extra reach. All other vertices are
  held to the working resolution, but for one that lies within it of both surfaces a curve is where they meet: that
  one is reached as far off as the resolution over the sine of their crossing angle, up to twice the resolution. A
  file's edge a fraction of a micron off its face, crossing the other solid's face beside its end, is split at that
  end, which the curve passes that far off where the faces cross shallowly.
- **Inherited defects are not new failures.** After an operation, the check runs on the result. A finding the result
  shares with an operand (the same kind, at the same place, no larger), or one that lies along a loose operand edge or
  at a vertex recorded in `loosened`, came from the file, and the operation is not refused for it
  (`BodyCheck.newFindings`). The operands are checked only where the result has findings, so a clean result costs
  nothing more. A new finding is the operation's fault, and the operation fails with it.

A face edit (`Resurfacing`) follows the same rules. An edge of the solid the edit began on that stays at rest is kept
as the file wrote it, whether or not its vertices lie on its curve's ends. An edge carried on to a new corner ends at
a file's loose vertex within the reach a cut's curve has there (the larger of `LOOSEST_FIT` and four times the stray).
That reach is read from the solid the edit began on, not from the solids its changes pass through. An edge carried
whole with its faces stays as loose as it was: off its faces, and off the corners placed anew on the moved surfaces,
by no more than it lay off its faces before (`looseAsBefore`).

`InheritedDefectTest`, `LooseSeamCutTest`, `LooseSolidBooleanTest`, `LooseFilePartsSeatedTest` and `TooLooseSolidEditTest` test these rules. §8 and §9 give their effect on
real files.

Few decisions are made exactly yet:

- `Predicates` gives the sign of an orientation or in-circle test correctly for any doubles: a floating-point filter
  first, exact expansion arithmetic only when the filter cannot decide. The display mesher, the regions of a sketch
  and the checker's flat-face edge crossings use it.
- Exact rational planes, cylinders and spheres, whether two are one surface (`exact/Coincidence.kt`), whether two
  conics touch (`exact/Conic.kt`) and where a cylinder's lines touch another quadric (`exact/RulingContact.kt`) are
  written and tested, and not yet called: no surface carries an exact definition.

Everywhere else decisions use the resolution: same point, same surface, side and order along an edge are doubles
compared against it. [numbers.md](numbers.md) lists what has moved to exact
decisions and what has not.

## 4. How the operations work

### Where two surfaces meet

`intersect(a, b)` gives the curves two surfaces share, the points where those curves cross, and which curves the
surfaces touch along without crossing. It answers in closed form where one exists: a plane with a plane, a cylinder
or a sphere, and with a torus or a cone it cuts square to the axis or through it; parallel cylinders; spheres; a torus
or a cone with a surface about its own axis. For crossed cylinders of any radii and a cylinder against a sphere it
solves a quadratic along each line of the cylinder, with branches starting at the lines that touch the other surface. A
cone touching a cone or a cylinder along a line, as meshed bevel gears' back cones do, meets it there and in a conic:
along each line of the cone from its apex the other's value is `2tβ(θ) + t²a(θ)`, both with a double zero at the line
they touch on, taken as the nearest harmonics that have it so that a file's near-tangent pair answers alike, and the
rest of the curve is where a plane meets the cone (`alongATouchingLine`, `MeshedBevelGearsTest`).

Every other pair is traced (`geometry/Tracing.kt`). The region is divided into cells. A cell farther from either
surface than its own half-diagonal holds no point of the curve and is dropped. A cell small enough that both surfaces
are nearly flat in it, and whose normals cannot become parallel, holds the curve only as arcs that cross it, and gives
a seed. Each seed is marched both ways in steps whose bend is bounded, until the branch closes or leaves the region.
A surface that answers by a formula meets a spline, and two splines meet, over the spline's (the first one's) own
parameters instead: a cell is a patch of them, the other's distance asked at its middle. A patch between two splines that
is not nearly flat still holds only arcs across it where each normal's turn across the patch, summed shell by shell out
from its middle as each surface bends within that shell, leaves the normals apart, and its seed is found: a thread's
flank met just past the side of its nut's rounded crest then takes patches as wide as the rounding's sliver of each
allows, not a few microns along every turn (`FlankBesideARoundTest`).
Cells where the normals cannot be told apart are where the surfaces may touch; the touching point is found by Newton's
method and the branches leaving it are started along the directions the two curvatures leave open.

Two surfaces can also touch all along a curve, as a cone round a chamfer's corner and the band that eases on from it do
along one of its lines once both are moved in. Cells cannot tell such a curve from a crossing, so it is found once and
followed (`geometry/LevelCurves.kt`). In the first cell the surfaces lie level in, the second surface's distance over the
first bends one way only; Newton's steps along that way bring the cell's centre onto the curve, which is then walked
both ways in steps a share of the sharper surface's radius, each brought back onto it, until the surfaces part, it
leaves the region, it reaches a point a surface closes to (a cone's apex) or it closes. Every later cell it passes
through is taken as holding it and no crossing. A cell where the distance does not bend at all, or bends across the
curve by less than the smallest cell can tell, holds no crossing either: there the surfaces lie on each other, as a flat
chamfer and the band easing on from it do along its flat stretch. Curves the surfaces touch along are not imprinted.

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

Solids that share no volume and meet only along walls they share whole, as the regions of one sketch extruded alike
do, are put together with no Boolean (`Booleans.abutted`): each shared wall is taken out of both solids, their edges
round it become one, and the faces merge and are named as the unions of one solid after another would merge and name
them, followed face by face with nothing cut or traced until the end. Where that is not all there is to it (a wall
shared in part, solids that meet along an edge only where faces on one surface lie round it, a merged face a later
solid leaves in pieces) it answers nothing and the unions run. A wall along a spline that the two solids run opposite
ways, which a union refuses, is taken out the same way (AbuttingTest: grids, rings, wedges, sectors, spline leaves
and 300 random sets of cells in random order against the unions, extruded, turned about an axis and carried along a path).

### Fillets and chamfers

A fillet is the surface a ball of the radius touches as it rolls along the edge in contact with both faces. A chamfer
cuts each face at its distance from the edge. Both are built directly from exact pieces, not by cutting a tool away
with a Boolean:

- Along each edge, one swept face: a cylinder or a plane along a straight edge between planes, a torus or a cone round
  a circular rim, a `Pipe` or a `Ruled` surface along any other edge. The centre path of a rolling ball is the curve
  where the two faces' offsets meet.
- Every face the blend touches is rebuilt with the blend's contact curve in place of the edge.
- A corner or an end is one exact face before it is anything else. The ways are tried in this order, and the first that
  fits is taken: a neighbour's own face carried on (a mitre, a smooth run, a blend carried past its edge); a ball, where
  the radii are one; a ring or a cone, round an upright's arc that leaves room for it; a ball rolled on along the line
  where two larger fillets meet (`UprightsUnder` where the smaller fillet was made first, `UnequalInTurn` where they
  are made together). Only where none of them fits does a blend ease its size along an edge (`EasedCorner`,
  `FadedEnd`, `EasedRun`). A blend that eases where one of the single faces would fit is a fault.
- A fillet keeps its size along the whole of its edge. Over uprights rounded by less, a rim's fillets run on to the sharp
  corner at full size and the upright's ball rolls up between them: one tall face, as wide as the round at its foot,
  closing to a point at the top and smooth to all three faces round it.
- At each vertex a `Joint` says where each edge and contact now ends and what closes the corner: a mitre where two
  blends meet, a sphere's patch where three fillets of one radius meet (`BallCorner`; of two radii they
  are made in turn, the largest first, each smaller ball rolling on round the larger fillet, `UnequalInTurn`; of
  three radii the two larger run straight on to where they meet, and the smallest ball rolls round the first it comes to
  and on along that line to a point; varying radii that differ at a corner are refused; where one of the three edges turns the other way
  than its two others, that one is made first whatever its size, and the pair's balls roll round it, the larger first), the point three chamfers' surfaces
  share where they meet on curved faces or edges, each two meeting in a ridge from where their contacts cross up to it (`ChamferApex`), a shared section where a blend runs on
  smoothly into the next (`SmoothRun`; `SmoothPass` where both its faces run on into others there, with a piece of its own
  between the two sections where the ball comes to one of those edges before the other, `StaggeredPass`), a cut by the
  third face where a blend ends. Where that third face runs on smoothly from one of the blend's two, as a corner's round
  from a wall, the blend runs on past its edge's end until the round has cut it off (`Ending.cutEnd`); in an inside
  corner, a blend round a round's foot is cut off by the flat face the round comes to touch, where it stands out past it.
  Where the edge between two fillets' other faces ends a little way off, both running smoothly into a flat face between
  them there, the ball rolls across that face and never comes to the edge: the fillets end on its arcs and a cylinder of
  its own lies between them, the edge and the face's tip under it (`RunAcross`; a joint may say what it does at the
  vertex past its own, `Past`). Where the third face turns into a fourth across a crease a little way along the edge
  between it and one of the blend's faces, as a rib's round ending on a shoulder whose flat turns into a cone just
  inside the rib's wall, and that contact crosses the third face's surface only past the crease, the blend runs on over
  the crease: its end is cut by the third face up to the crease and by the fourth from there, the short edge is covered
  whole, and the crease edge runs on to the cut (`overCrease`).
  A fillet of one edge that would still end in a face of its cutter is made again with the ball carried on past both ends
  of the edge, as far as its path goes over the body (`CarriedCut.goneOn`): its one face runs on until the body's own faces
  cut it, as along the rest of a side that a rib takes up part of. Only the picked edge is rounded, and only between faces
  whose surfaces go on past their borders, so not beside a B-spline, a ruled face or a fillet (`hasBorder`). A rational
  B-spline writes arcs and is the exception: it is run on past its borders as the same round, by the ball's radius
  (`roundsRunOn`). What the ball cuts off past the faces it rolls on, and comes loose, goes (`withoutCutOff`). A blend of one
  piece of an edge drawn in several ends flat at the split: whatever carries it on over the next piece is turned down
  (`keepsOtherPieces`).
  Blends run on into each other as nearly as the file's edges within `LOOSEST_FIT` hold to its faces (`Tolerance.heldOn`),
  so one edge laid further off elsewhere stops none.

A ball touching a convex round of its own radius from the round's centre side has its centre on the round's spine, so
along an edge beside such a round it cannot roll. Where a fillet runs along F1|F2 into a corner of three faces whose
edges F1|F3 and F2|F3 are rounded at the fillet's radius already, and on along the edges those rounds leave by F1 and
F2 there, its ball is held where it touches all three faces, as three fillets of one radius meeting at a corner hold it
(`HeldCorner`, as `BallCorner`): the fillet along F1|F2 ends on that ball, each round is cut off on the ball's great
circle where the ball touches it, the edges the ball covers go, and the sphere's patch between the three circles closes
the corner, every join tangent. A file's round is of the radius only as nearly as the file fits, and the ball meets it
as nearly as that (`FilletOntoRoundsOfItsSizeTest`). A ball larger than a round beside it, which overruns the round onto
its far face, is not built yet.

A convex fillet whose contact passes off one of its flat faces along part of the edge only, as where a wall falls less
far than the fillet reaches down it before a ledge stands out from it, keeps its surface there and ends on the ledge,
as other modellers' keep-surface does, and runs on whole beside it (`SectionCut.passing`): the stretches are found
exactly, where the contact's line crosses the face's edges, and the one-piece cut takes nothing behind each flat face
across those edges within the stretch each spans; a face the contact runs on into smoothly, as a round, is no step
(`FilletOverPartStepTest`). Curved faces beyond, as a groove's round at the edge's end, are not done this way: a
curved surface's body side is not local, and such ends need the fillet swept.

Open: where the third face at a blend's end runs on smoothly from the blend's wall, the contact on its other face
crosses the third face twice, as far from the vertex each way (the vertex lies on the line through the contact's centre
square to the third face). The nearer is taken, so for a blend in an inside corner the last digits of the body decide
whether it runs on in front of the third face or is cut back before it: a 0.5 mm fillet over the end of a 2 mm round,
laid on two bodies that differ by a few ulps, comes out 0.068 mm3 apart. The existing tests expect it run on at some
such ends and cut back at others; the rule that tells them apart is not found yet.

Two fillets of one radius that meet in a mitre down to a crease beside a round, as a 0.5 mm fillet round a rib's foot
whose wall stands 0.4 mm from where the shoulder turns into a cone, touch at the top of the mitre and part at a steady,
shallow angle. The seam's cap (`TouchingBranch`) runs out until they cross at its handover angle, as far as a share of
the radius of the more sharply bent of the two (`Touch.reach`): a share of the short seam's own search box alone took
them for surfaces that osculate (`RoundChainOverACreaseTest`, the wall moved in by 0.2 mm and built so).

A closed edge whose face on one side is a ring narrower than the fillet, its far rim a valley onto another face, as a
cone ring round a boss's foot on a plate: where the ball touching the boss and the plate passes over the whole ring,
that ball rolls, the fillet lies between two faces that share no edge, and the ring and its far rim lie under it and go
(`OverStrip`, `FilletOverANarrowRingTest`).

A concave fillet whose contact on a wall would lie past the wall's top edge, as along a pocket's wall lower than the
fillet's contact on it (report 162), rolls over that edge: its ball touches the floor and passes through the top edge,
its centre a radius from each, and the wall under it goes (`OverRim`). Its surface runs from its contact on the floor
to the top edge itself and meets the face beyond there at an angle, as others makes it. A wall that closes
on itself, as a stepped shaft's or a shallow counterbore's, is rolled over the same way, in one face all the way round
where the floor and the top edge are turned about one axis (`ClosedRim`). Along a rounded
corner whose wall meets the floor at a changing angle, the contact comes to the top edge partway along: the edge, and
the top edge, are split there, and the ball rolls on both faces before and over the top edge past it, both pieces
ending on the ball's arc through the split. The tube round the top edge that the ball's centre is a radius from is
framed by the wall, which holds the edge: a tube's frame must be square to its spine. Where two walls under the ball
meet, the edge between them goes and both pieces end on the ball through the top of it; in an inside corner, as of a
shallow pocket with sharp uprights, they end in a mitre up to the top of it. A ball rolling over a top
edge whose contact on the floor comes to a smooth edge with a round beside it hands over onto the round there, the
edge cut where the ball's centre lies over it, and the stretch beyond rolls on the round and over the top edge. Where
the top face beyond the top edge comes under the ball before the stretch ends, it cuts the ball's end: the top edge
is cut where the ball's centre stands a radius above the top face, the rest of it goes, and the blend ends on the
curve its rings cut in the top face, each ring's point found in closed form and the curve fitted through them to the
tolerance (the tray at 8 mm, as another app makes it). Such a ball's path closes round the top edge, a centre on either
side of the wall, so the tube along it runs on the stretch of the path its balls roll alone (`IntersectionCurve.between`).
At the cap the balls pivot on the top edge's end: the tube's u there runs as the root of the distance along its edges,
a point's nearest place on a traced curve is closed in on by the offset along the curve, which still falls there where
the distance barely changes, and a curve on a tube is summed by a variable that leaves each end as its square.

Where the top edge runs into the edge itself and touches it there, as the end of a slot that comes to touch a wall, the
face between them narrows to nothing, and so does the fillet: both its contacts end on that point, where the ball stands
square off the floor (`tipOf`, `OverRoll.lastBall`). A run of edges that ends at such a tip is filleted as any other as far as
that face is as wide as the contact, up to a flat end, and the ball over the top edge takes that end's place (`TipEnd`).
This is asked only where the fillet made the ordinary way keeps a side of its cutter: where the next face, run on, ends it, it
stays as it was. At its other end the run is carried on past the last edge as the fillet of one edge is, and over a round the face
beside it runs on into within the ball's radius (`RunEnds`). So is any fillet that, run straight on past its end, would
meet a face at a slight angle there, where rolling on over the round leaves fewer of these (`rolledOver`).

An upright filleted after the rim or floor it runs into comes, past its own edge, to the seam where two of the earlier
fillets meet. Where the fillet would be left with a flat of its own there, the ball rolls on along that seam, one face
narrowing to a point where the earlier fillets' far sides meet, and several uprights are made one by one
(`UnderSeams`).

Two fillets along opposite sides of the same outline on a rib's top, between parallel walls, are refused with the
largest radius that fits when together they are wider than the top (`ThinRib`). As wide as it, they are a full round.
Fillets on separate outlines, as on the inner and outer rims of a hollow wall, may meet in a ridge. So may a file's
fillet made larger beside the one along the other side: only a new pair is refused.

A blend picked on part of a tangent chain, its edge running on smoothly at a vertex into an edge not blended along a
flat face, runs out along that edge, its size easing to nothing (`FadedEnd`): a fillet or a chamfer, on a straight
edge, an arc or any curved edge. Run out at both its ends, it takes as long a stretch at each, the longer edge no more
than the shorter has room for (`runOutRoom`), and leaves a tenth of an edge it would else need whole. Where a sloping flat face makes a curved chamfer's cut come to the edge between the
round and the side before its edge comes to the vertex, as along a shelled box's rounded inner corner under a sloping
top, the chamfer is handed over as to a chamfer of its size along the edge beyond (`SmoothRun`) and the run-out starts
from there (report 86). A blend of a whole body blends its sharp edges and leaves the lines where its rounds meet their
sides (`Blends.sharp`). Not built yet: the run-out along an edge whose shared face is curved (the buggy's servo mount,
BR-02).

Open: the same along an open edge, as a rib's wall standing on a strip of cone narrower than its foot fillet. The ball
along each of the rib's sides runs on past the side's end into the mitre with the wall's fillet and crosses the valley
on the way: its centre's path kinks there from the cone's offset to the plate's, and the fillet needs the kinked ball's
patch and a small flat cap where the valley comes out from under it. Not built: such a rib's foot is refused.

Where that construction does not apply (a blend as large as a face beside its edge, or larger) the blend's section
is swept along the edge and cut from the body, or added to it in an inside corner (`SectionCut`). The blend keeps its
surface and ends on whichever face it grows past. Blends that grow into each other, as along both edges of a side
narrower than the two together, each keep their surface and meet in a crease; a cut whose own edge an earlier cut has
already taken reads its place off the body as it was. A cut that runs on past its edge's end across a groove, into a
face in line with one beside the edge, is made again held to the faces at the edge's ends. A blend is refused for its size only where nothing would be left:
of the volume, or of the face inside a rim narrower than the blend. The result is checked like any other body.

The cut also runs along edges whose section changes along them, as where a slanted top meets an upright round in an
ellipse (`VaryingSection`, report 638). The edges of a smooth chain are cut with one solid (`ChainCut`): each edge's
section is carried along its own stretch, the stretches sharing the section where one runs on into the next, and the
section's sides stand on its contacts square to the chord between them (`ChordSide`), away from a fillet's ball centre
and towards a chamfer's edge, all lifted by one length that holds every section's corner the blend takes off. Sides
along each face's normal would fold over a hollow rounded less than they are long, as a cavity's rounded inside
corner, where those normals all meet; sides square to the chord turn with the blend's section instead.
A fillet's ball rolls on from one edge into the next where its contact on the face that changes crosses the seam to
the next face; over a slanted top that is not the section through the vertex. A chamfer's sections are square to its
edges and are one at the vertex: the chamfer whose cut reaches the seam first is carried on past it in the next face
up to the vertex, the band `SmoothRun` builds in a sweep. Both rims of a wall are cut past it, and the inner rim
exactly as wide as the wall, where a blend's contact lies along the other rim: a curve found within the tolerance of a
surface all along a span, by its ends and its slope's rate, lies along it there. Both rims at the width where their
blends touch along the middle of the top (a fillet or chamfer of 1 mm on the cat door handle): where the top widens over
the floor's rounds, the two blends touch at one point, a cylinder and a pipe whose end ball is the cylinder's, and are
not searched for where their surfaces meet, as faces either side of a plane. A pipe face of one radius is boxed no
larger than it is (its crests lie where its spine's height turns, the radius along the axis), and where a surface would
be searched the plane may also be square to an axis of either face. Not built yet: both rims filleted just past that
width (1.01 to 1.05 mm), where the fillets cross at so shallow an angle that the search is refused at its work limit.

### Moving and deleting faces

Faces are edited on any body, one read from a file as well as one made here. `Rounds` and `ChamferMoves` find the
fillets and chamfers a body has, whatever made them, so that they can be taken off, resized, or carried with a face
that moves. A face moved along its normal goes onto its surface's offset, and every vertex and edge round it is found
again where the moved surfaces meet (`Resurfacing`). A file's B-spline face beside it is run on past where the file
ends its surface: by the motion its net repeats by where it does, round a thread's helix, straight round a revolved
wall or along a swept one (`screwedOnPast`), and else straight on from its border; a corner past the end of an edge
between two faces that stay is followed along where they meet (`ThreadEndPullTest`). A round beside it that the move parts from a face it runs into is
rolled anew between the two (`RoundAnew`): along a line as a cylinder, round a circle as a torus, and along an ellipse,
as between a flat face and a bore slanted to it, and along a middle line with no closed form, traced where the two
offsets meet, as the pipe a ball sweeps (`SlantedRimRoundTest`, `TracedRoundMoveTest`). Two rounds made anew that
touched at a corner of the edge between them are met from that point, as the fillet met them. Where the move changes how the faces meet (a face closes up, an
edge flips, a corner splits) it is taken through each change in turn (`FaceWalk`), the first of them too where the
faces meet anew as soon as the face moves at all, as at a corner of four whose surfaces meet only there. Where two of
a split corner's three faces stay, its new corner lies on their own edge, found where the moved surface crosses it
along the edge's span: a round's foot running out tangent to a wall runs level with a flat face pulled past that corner,
and steps towards it stall (`ShoulderPulledPastARoundsFootTest`). A flat face moved past a step,
the floor of a counterbore in it or the top of a boss on it, leaves the step standing: only the face moves, and the
step's walls, which now run to it the other way, are turned over under their own names (`StepsPassed`,
`StepPassedMoveTest`). A flat face that goes no other way goes by the volume it
sweeps, its sides laid on the walls beside it, added where it goes out and cut where it goes in (`SweptVolumes`,
`SlabMoveTest`, `SweptVolumesTest`); where a wall's slant closes the outline up on the way (a skeleton event), the
volume is swept to there, the closed edge taken out, and swept on from there: a wall pushed into a hole opens it to a notch and stands in two pieces that both answer to
its name, and one pushed past a blind hole's floor opens the hole, as does the hole's own floor pushed through the
back. A wall the face moves away from is made longer by the slab; only one it is taken along is asked how far it goes.
A flat face beside round holes that lie across the move, their axes square to its normal, goes with the holes filled
(`Heals.deleteFaces`), moved on the body without them, and each hole bored again where it was, its faces under their
names (`Bores`, `BoreMoveTest`): pulled back out of a hole it was pushed into, it leaves the hole whole. That way is
refused where boring the filled holes again does not give the body back face for face, where filling brings another
face to lie beside the moved one in its plane, or where the body made holds a face the body never had. A chamfer that
turns round rounded corners, flat along each straight edge and a cone round each corner at the one distance, is one
chamfer whichever stretch of it is moved: it is taken off, its sharp edge back, and cut again that much smaller or
larger, each stretch under its name, and it goes out until it closes to its sharp edge (`ChamferChains`,
`ChamferChainMoveTest`). Cut wider than the wall it stands on it is still refused. A cone that ends on a fillet at its widest closes with the fillet, as a
chamfer's turn round a rounded upright; where that leaves no body and the fillet runs into the cone along a rail, as
a drafted bore under its rim's round, the cone is a face the fillet rounds and stays (`Rounds.removed`,
`SurfaceMove.keepsRounded`, `PlacedCounterborePullTest`). Deleting faces (`Heals`) closes the
gap with the faces round it, by the first of five ways that gives a whole solid. A fillet gives back its sharp edge
(`Rounds.remove`), with the whole chain it runs on into, whichever face of it is asked for, the ball where three meet
too. For a delete a fillet is also a face a file holds along a curved edge (`Swept`): a B-spline face whose ends are
arcs of one radius square to it, running smoothly into a face along either side as nearly as the file fitted it (within
a hundredth of a radian). Where no end is cut square, its radius is that of the ball that touches the faces along both
sides and passes through its middle, and that ball must pass through all of it as nearly as the file laid the face
against its neighbours; how sharply the spline bends is not asked, as a fit leaves that a few hundredths off
(`BallBetween`, `FittedRoundReadTest`). It runs on across its ends into the cylinders and tori of its radius. `Rounds.of`, which
moves read, counts of these the ones read by how the ball rolls, so a moved wall keeps such a fillet beside it at its
radius (`FittedFootDragTest`). A cylinder with rails at three places of its section is two fillets in one,
as a file writes the fillets round both rims of a wall no thicker than the two, the side between them of no width
there: both chains come off together, each fillet closing to its outer rail, and the side's faces go on round the
closed face's own loop to the two sharp edges, one face where they were two either side of the thin stretch
(`Collapse`, `SidesBetween`). A file's fillet that stays beside one that comes off is widened first: its B-spline
surface ends at its rails and past them runs on straight, a two-hundredth of its radius off the ball's arc a tenth of
its radius out, so the faces the fillet beside it rounded would not meet it at one point; the same surface over its
own span, with cubic pieces of the arc joined on past the rail at a full knot, goes in its place (`widened`,
`Rounds.widenedBeside`). A seam two such fillets meet smoothly on keeps the file's own curve where it is drawn out to
a new corner, and an edge made anew between two corners that all but meet runs straight between them
(`Resurfacing.lyingStill`). A fillet laid over another after it rounds an edge of it, and has it for a side, while the
earlier one does not have the later one for a side of its own: by that the two are told apart (`Rounds.withLater`). The
earlier one cannot come off and leave the later one as it is, so it goes with the later one's chain
(`Heals.wholeOf`), and asked for together the later comes off first, chain after chain where they will not come off at
once (`Rounds.remove`). Asked for alone the earlier one still goes: both come off, and the later one's fillets are
laid back on the edges that are left, under the names they had (`Rounds.removeFromUnder`). A face moved where the fillets
beside it come off and go back round it (`Rounds.sharpAround`) takes off with them every fillet laid over them, first,
and lays it back after them (`RoundOverARoundMoveTest`). A fillet whose end stands on three faces
at once, as an upright one over a floor, the fillet at the floor's edge and the round below it, closes to a corner of
five faces that meet at no one point: one face of it is taken to a corner of its own, a new edge between the two either
side of it, and what is left splits again; the ways of taking one off are tried in turn, two more than the first at
most, at corners of five faces of the body the move began on (`CornerSplits.peeling`, `RoundOverACreaseTest`, which
counts the bodies begun on). Where a fillet ran out on a face the two it rounded never met, the corners it
leaves change how the faces meet (a corner splits, an edge flips) and are met anew after that change as before it.
Where the gap needs no new corner it is filled as it stands (`Fills`): a loop of its rim that is a
hole in a face that stays goes, and where the rim cuts across an edge between two faces that stay, as a pocket open to
the side does, the two pieces of that edge become one edge on the curve they share. Any other faces close to a point
where the faces round them meet, or, a strip between two sides such as a chamfer, along the edge those sides meet on
(`Strips`, `Resurfacing`). A closing face may have its rail on one side in pieces, a face beside it having cut into it
across that rail alone, as a pocket in a wall that breaks into the fillet above it: the wall goes on past the rail, and
what the pocket cut of the fillet joins the pocket's rim in the wall (`Collapse`). A fillet is never taken off
in pieces with faces made to close its ends or stand in for a wall: a fillet comes off whole, with its chain, the faces
round it going on as their own surfaces; where they close no solid that way, the delete is refused
(`DeleteInventsNoFaceTest`). A fillet or chamfer a later face cut along its side, so that some of its pieces have a
side on one face alone, comes off by a cut: the face it still has a side on carries on flat across where those pieces
stood, the faces beside them run down to it, and what stood only on them goes; the rest closes as before (`CutRuns`,
`CutAlongItsSideFilletTest`). A chamfer's piece whose other side would have to be cut back, not carried on, to meet the
first is such a piece. What comes of a delete is checked
against the solid it was made from: it is a whole solid or a refusal, and what a file left loose in that solid is not
held against it. A face that cannot go alone is offered with what it is part of (`Heals.wholeOf`): a face of a strip
with the strip it runs on into, as a piece of a chamfer with its turns round rounded corners; otherwise the faces
round it are taken a ring at a time, never crossing the rim of an opening into the face it opens in, each ring with
whatever it cuts off from the rest (`Neighbours`), until the gap heals and no other face goes with them. One wall of a
pocket goes with the pocket, a boss's cap with the boss and what stands on it.

A small round that ran on across a section into its neighbour, as a rim's round over a large upright round, parts
from it where a move rolls the large round anew. The ball then leaves one side a way before or after it leaves the
other, and between the two places a stretch of its own is rolled, a pipe named `X[sooner.late|later.early]`
(`BlendBridges`, `SmallRoundBridgeTest`). Moved again, a stretch's section slides along it, and a stretch whose
sections meet rolls shut. A stretch rolled past shut, which would open the other way, is refused.

A file's corner blend over a round a move carries is carried with it and rolled anew as the kernel's own round is,
along the rails it runs into its sides on (`FiledCornerRoundTest`, the door stop's face 31 over round 25). Two things
about a file's B-spline blend make that possible. It touches its sides as nearly as the file fits it: within
`LOOSEST_FIT`, not the tolerance (`smoothAlong`). Its rails are told from its arcs by how sharply each edge bends
across the patch, read off the edges, since along a rail a file's patch may bend any way (`railOf` in `ShiftMove`). A
blend whose arcs lie further off it than `LOOSEST_FIT` is still refused. A chamfer with one side carried, and every
other face it meets carried or running on along the move, goes with them and keeps its width, as the chamfer round
the foot of a wall and its round along the floor (`CarriedChamferTest`, the door stop's 41 and 32), or a countersink
under a top's lip, which keeps its size as the top moves (`RoundAnewTest`). The owner chose this on 2026-11-18: met
anew, a chamfer would grow, shrink or close up by the move.

A face that stays and met a moved face smoothly is carried along the edges the two share (`SmoothNeighbours`,
`CarriedFace`): its side there goes with the moved face and keeps its slope, and the bend fades out short of its far
edges, which stay. The edges along one line of the face's parameters go as one side, fitted together, so a corner
between two of them goes once; sides along other lines are carried in turn, each from where the ones before left the
face. Where a side runs along a line inside the face's surface, the surface is cut there to the part the face lies on,
judged by the face's other edges that lie off that line: edges along the line say nothing of the side. An edge along the
seam of a surface closed on itself is read on the side of the seam the face lies on (`CarriedFaceTest`).

A face that stays, touches a moved face only at a corner and meets the faces carried beside it smoothly, as a small
round between two rounds that leave a flat face along two of its edges, is carried in a second ring: along each edge it
shares with a carried face, its side goes as that face's points there went (`Going.Carried`), and its far edges stay.
The edges between it and the faces carrying it go as those faces' points do, and the corner where the moved face and
three faces carried or more meet, all smooth there, goes along the moved face's normal
(`PointTouchingRoundMoveTest`). Two faces of the first ring that meet each other along an edge running away from the
moved face are each bent on their own, each fading out over its own strip, and part along that edge by as much as
their bends differ there: such a pair is not carried yet (the 3D printer toolhead's face 439).

Corners on the curves two faces touch along are placed on those curves (`TouchingCorners`), and a split's short edge
closes again where a move brings its corners together (`EdgeCollapses`). A new corner of a split whose moved face is
the middle of its three, the other two staying, lies on the curve those two meet along, where the moved face crosses
it; where that curve runs level with the moved face at the corner it is crossed either side, and the crossing on the
moved face's side is taken (`onStayingMeeting`). Where only one of a split's two new corners is placed and the three
faces of the other meet nowhere, that one stands where the corner stood and the edge between two of its faces is given
up for the third, which comes through between them (`CornerSplits.halfWay`, `EdgeMerges`): a countersink that ends on
a plate at the hole's radius, the plate made thicker (`CountersinkLipMoveTest`). A corner that a move sinks into a
wall along the wall's whole height, as a bar's corner poking out of a collar it is joined to, flush with the bar's end,
takes its column with it: the nub it made on the end face closes, the strips of the bar's sides beside it leave the
collar's height, the wall's two pieces either side become one face and the top's two one face, each under the lower
name and answering to both, as a Boolean merges faces, and the corner edge begins on the top (`CornerSinks`,
`CollarCornerTest`). The reverse, a corner a move takes out through such a wall, puts the column back (`CornerParts`):
the corner edge runs down to the foot's face and ends in a nub there, each side gains a strip up the wall, and the wall
and the top are each parted in two at the corner, or, where they went all the way round, their two loops become one. A
piece is named as a Boolean names the pieces of a face it splits, after the faces that part it from the rest; a piece
whose name a merged face answers to takes it back, so a corner sunk and taken out again leaves the faces it found.
Where a corner changes more than these can say (one corner becoming three, a corner sinking part of a wall's height, a
cross recess's flanks), the local re-solve still to be built is laid out in [kernel-corner-resolve.md](kernel-corner-resolve.md).

### Measuring and checking

Volume, area and centroid are integrals over the exact faces, taken round each face's boundary by Green's theorem with
Gauss rules: exact where the integrand is a polynomial, and elsewhere refined until two rules agree
(`check/MassProperties.kt`). They are not read from a mesh.

`BodyCheck` is the structural check. It checks that every loop is closed, every edge is used twice in opposite
directions, the Euler–Poincaré count holds, every edge lies on both its faces and every vertex on its edges to the
working resolution, no two edges of a face cross (`EdgeCrossings`), no face is without area, and each shell faces the
right way. A shell's facing is judged by its own faces alone. Whether it should face outward or inward depends on how
many of the solid's other shells enclose it: a void is enclosed by an odd number. Booleans, blends and face edits run
the check on their result before returning it. STEP import runs it on every solid it reads and returns the findings
with the solid. Each finding names its kind, the faces or edges and a point, so the interface can show it in the
viewport.

For a B-spline patch of degree 4 or less along a direction, the 8-point Gauss rule is exact along that direction, so
the integral needs no refinement there (`exactAlongU`, `exactAlongV`).

Open: a ring's tube cut by a cylinder it crosses at a few thousandths of a degree, beside its inner equator, measures
its two halves, mirror images, apart by up to 1.3e-6 mm² of area (6 parts in a million of the volume, at 1e-10 mm
from touching); the pieces of one half cut by the cylinder add up to that half to within 1e-8 mm², the other's not.
The cause is not yet known (`RingGrazingSleeveTest` bounds it).

### Meshing

Display meshes keep within a chord tolerance of the exact faces. An edge's division depends on the edge alone, so the
meshes of the two faces beside it meet without cracks. Each face is triangulated in a chart of its parameters by a
constrained Delaunay triangulation using the exact predicates, then refined until every triangle is within tolerance.
Faces are independent pieces of work and run side by side. A body an edit left some faces of keeps those faces' meshes.

## 5. Reading and writing STEP

`dittocad-exchange` reads and writes STEP (`exchange/step`). Reading takes every `MANIFOLD_SOLID_BREP` and
`BREP_WITH_VOIDS` of an AP203, AP214 or AP242 file, with the places its assemblies put it, in millimetres whatever unit
the file used. Planes, cylinders, cones, spheres, tori (degenerate ones too), B-spline and rational B-spline surfaces,
and surfaces of linear extrusion and of revolution are read as what they are. Edges on lines, circles, ellipses,
hyperbolas, parabolas and B-splines are read as written, with one exception: a B-spline edge between two faces of
closed form, if it strays from them by more than `LOOSEST_FIT`, is laid again on the curve where those surfaces meet.
Each solid comes back with its accuracy (the file's own, or as far as its edges stray), the check's findings and its
colours.

A solid is read whole or not at all. Geometry the reader cannot hold fails with the name of the entity it is in, instead of
dropping a face and leaving a hole. A malformed swept surface (one whose attributes do not say what it sweeps) fails
the same way. Files that hold only surface models or tessellated shapes are reported as such and not read.

Writing produces AP242 solids with their assembly structure. Faces on surfaces STEP has a type for are written as that
type. Procedural surfaces (`Pipe`, `Ruled`, `OffsetSurface`) are written as cubic B-splines fitted
within a tolerance (`SurfaceFit`), and edges on curves STEP has no type for as fitted cubic B-spline curves
(`CubicFit`). This is the only place the kernel approximates its geometry, and the model itself keeps the exact
surfaces. dittoCAD's own project format stores features and parameters, not STEP. `StepRoundTripTest` and
`BlendExportTest` test the round trip.

## 6. Where the kernel sits in evaluation

The kernel has no feature list, no history and no document. `dittocad-model`'s `Evaluator` orders a part's features by
their dependencies, not by when they were made, and calls the kernel for each one. The kernel's design is what makes
this evaluation cheap and safe:

- **Immutable bodies** let the evaluator keep each feature's result and reuse it while nothing it depends on has
  changed. An edit re-runs only the features downstream of it. The evaluator counts features computed, files read and
  orders worked out, and its tests check those counts for an edit, not the time it took.
- **Change isolation.** The work an edit or a check does is limited to what the dependency graph says changed: an
  element, composite, combination or pair of parts whose inputs are unchanged keeps its result, and nothing walks
  the rest of the document to find that out. Editing one element linked to four in a document of 100,000 costs what
  it would if the rest did not exist.
- **Names** let a feature refer to a face made by another feature and still find it after an edit upstream.
- **Outcomes** let a failed feature report what went wrong without stopping the evaluation of features that do not
  depend on it.
- **Cancellation.** Between features the evaluator asks whether its evaluation is still wanted (`superseded`) and drops it
  if not, so typing a new value does not wait for the old value's evaluation to finish.
- **Threads.** Kernel operations take a `Tasks`, which runs independent work (faces to mesh, faces to check) in
  parallel, or one at a time if the caller asks for that.

## 7. Failures

Every operation returns an `Outcome`: the value, or a `Failure` with a kind, a message, the points and faces it is
about, and a fix where one is known. The kinds are causes the kernel established: geometry it has no intersection for
yet, a boundary that does not close, a region it could not classify, a result that failed the check, an input with no
geometric answer, a limit exceeded. An operation that cannot finish never returns a guess.

No loop runs without end: each has a limit its input gives, and past it the operation fails with `LIMIT_EXCEEDED`.
Work that is no longer wanted (an evaluation an edit superseded) is dropped where it stands. A fault of the kernel's
own, an exception it did not raise as a failure, is turned into a failure at the operation's boundary with where it
stopped, so one face that cannot be meshed or moved is that face's problem and not the document's.

Geometry a STEP file defines is never invalid input: an edit of it that fails is the kernel's to build. An operation is
refused only where it can be shown that no valid solid exists for what was asked (a size that leaves nothing of a face,
say), and its message says why none can exist. A refusal of something a valid solid exists for is a kernel bug with a
fix plan in the backlog, never a limitation: it is never recorded as acceptable or counted as done.

Performance tests count work (surface pairs intersected, traces marched, bodies built, faces meshed) and never time
it, so they give the same answer on every machine.

## 8. Testing

Every test is headless common code. It runs on the JVM and again on Wasm (`:dittocad-kernel:jvmTest`,
`:dittocad-kernel:wasmJsTest`), and builds what it needs in code or from a small STEP text in the test.

- **Regression tests.** Every geometry report from the owner, and every failure found on a real file, becomes a test
  that builds the smallest shape showing it: `DrilledBlindHoleTest` (a drill point's cone at the bottom of a blind
  hole), `HalvedDrillPointCutTest`, `CrossedTouchingCylindersTest`, `OverlappingLumpsTest` and others. Each test's
  documentation names the report or file it came from.
- **Work, not time.** Performance tests count work done: surface pairs intersected, traces marched, faces meshed,
  curve evaluations. `ZigzagRimTest` checks that measuring a rim of 600 teeth takes fewer than 400,000 curve
  evaluations (it took 1,469,990 before the fix). The counts are the same on every machine, so a test cannot pass on a
  fast machine and fail on a slow one.
- **Corpora.** `BlendCorpusTest` fillets and chamfers every edge of a set of shapes and checks each result.
  `CoverageTest` holds cases the Boolean and corpus tests reach only in passing. Results are checked by the structural
  check and by comparing the volume with a value computed independently.
- **Real files.** `dittocad-exchange`'s tests read the NIST PMI test files (`NistFileTest`, `NistCornerBlendTest`) and
  others with STEP features the reader must handle. Audits run by hand read the whole NIST set, another app's test files
  and the reference STEP files; what they find becomes regression tests.
- **Comparison with other kernels.** `tools/bench-install/run.ps1` runs the same operations on the same solids in
  dittoCAD, another kernel (another app's kernel). It reports whether each operation succeeded and
  whether the results' volumes agree. It is run only by hand.

### The comparison run of 2026-11-16

The latest full run (dittoCAD d7462720) did 163 operations on 7 solids from six STEP files (NIST CTC-01, CTC-02 and
CTC-04, a plate with 100 holes, a grooved shaft, and two solids from the reference Wabeco assembly), on the whole Wabeco
file and on a box. The
operations were loading, meshing, fillets, chamfers, Booleans with a box, a cylinder and a moved copy of the solid
itself, and face moves.

| | Succeeded | Failed | Unsupported | Timed out |
|---|---:|---:|---:|---:|
| dittoCAD | 146 | 17 | 0 | 0 |
| another kernel | 131 | 23 | 8 | 1 |
| another kernel | 86 | 51 | 20 | 6 |

dittoCAD and another kernel both succeeded on 126 of the 163. Only dittoCAD succeeded on 20, all of them face moves
(push, pull, resizing a hole, a range of moves). Only another kernel succeeded on 5: fillets and chamfers on the Wabeco,
CTC-02 and CTC-04 solids, which dittoCAD refused where a blend meets a corner it does not build. Since the run,
CTC-02's fillet and chamfer have been fixed on `dev` (b573a27c). The others are still gaps. Of another kernel's 51 failures,
32 were refusals because an operand already failed another kernel's own check: the loose files of §3.

Where both kernels succeeded, the volumes agree to 10⁻³ on all but five operations:

- **The Wabeco solid with B-spline faces: cut, union and intersection with a moved copy of itself.** dittoCAD's three
  results are consistent with each other. Cut plus intersection is 874,755 mm³, which is the solid's volume (874,751 mm³
  from another operation's result), and the union equals twice the volume minus the intersection, to within 3 mm³ of
  1.6 million. another kernel's cut and intersection also add up to the volume, but give a different overlap (1,326 mm³
  against dittoCAD's 135,034), and its union is empty, which cannot be right. Which overlap is correct was not checked
  independently.
- **The same solid cut by a cylinder**: 868,967 mm³ against 867,444 mm³ (0.18 %). Not yet explained.
- **A small face of the 100-hole plate pulled 0.5 mm**: 72,088 mm³ against 73,562 mm³. Not yet explained.

These differences are open. This document does not claim either kernel is right on them.

## 9. What is different from other kernels

| | dittoCAD | another kernel |
|---|---|---|
| Tolerances | One model resolution. No tolerance stored on any entity. A loose file is repaired on reading and worked at one coarser resolution for that solid, a micron at most | Tolerant modelling: edges and vertices carry their own tolerances, which operations read and may enlarge |
| Curves where surfaces meet | Defined by the two surfaces; a trace picks the branch and is a cache. No fitting | another kernel keeps such curves by their two surfaces with a chart, much as here. another kernel keeps a definition with a fitted B-spline beside it. another kernel stores an approximating B-spline curve, with curves in each face's parameter plane |
| Blend surfaces | Canonical surfaces where the blend is one, else exact procedural surfaces evaluated on demand | another kernel keep rolling-ball blends procedurally too, another kernel with a B-spline approximation; another kernel builds B-spline approximations |
| Decisions | Exact orientation predicates in meshing and sketch regions, proven bounds in the intersection search; the resolution elsewhere ([numbers.md](numbers.md)) | Floating point compared against tolerances throughout |
| Face and edge identity | Names made by the kernel in every operation, stable across evaluations | Not in the kernel: applications build persistent naming above it from tags, attributes and tracking data (another kernel offers one in its application framework) |
| Change | Immutable bodies that share what did not change | Bodies changed in place, with roll-back or history kept by the kernel |
| Failures | A typed value naming the cause, the faces, the points and a fix; results checked before they are returned | Error codes and status reports; checking a body is a call the application chooses to make |
| Kinds of body | Closed manifold solids only | Also sheets, wires and, in another kernel, non-manifold and mixed-dimension bodies |
| Platform | Kotlin common code: one source for the JVM and for Wasm in a browser | Native C or C++ libraries |
| Breadth | The MVP's operations, many surface pairs and corner cases still gaps (plan §1) | Decades of coverage: guided lofts, general sweeps, variable blends, surfacing, healing, at industrial scale |

What each row rests on:

- **Tolerances.** `Tolerance.over`, `Body.looseness`, `Arrangement.loose` and `BodyCheck.newFindings` (§3). On the
  comparison's NIST files, dittoCAD completed all nine Booleans of the three solids with moved copies of themselves,
  and its volumes agree with another kernel's on all nine. another kernel refused 32 operations in that run because an operand already
  failed its check (§8).
- **Curves where surfaces meet.** `IntersectionCurve` holds only its two surfaces and a trace (§2). No B-spline is
  fitted to it.
- **Blend surfaces.** `blend/` builds cylinders, cones, tori and spheres where the blend is one, and `Pipe` and
  `Ruled` elsewhere. None is fitted (§2, *Exact and approximate*).
- **Decisions.** `exact/Predicates` (§3); the exact definitions beside it are not called yet ([numbers.md](numbers.md)).
- **Identity.** `FaceName` and `Face.origins` are set by each operation (§2, *Names*).
- **Change.** No operation changes a `Body`. Results share unchanged entities by reference (§2, *Topology*).
- **Failures.** Every operation returns an `Outcome`, and a returned body has passed `BodyCheck` (§4, §7). Each of
  dittoCAD's 17 failures in the comparison says what was not built or what did not meet, and most name the face or edge.
- **Face moves on imported solids.** dittoCAD moved faces in all 20 cases where another kernel's move failed or was not
  offered (§8). `Resurfacing` and `FaceWalk` remake each neighbouring face on its own surface instead of offsetting the
  whole solid. The cases still refused are listed in §11.

The last row is the honest size of the gap. The others are the bets: that a model with no stored approximation and no
per-entity tolerance does not accumulate the drift that tolerant models have to be healed of, and that names and
failures built into each operation make references and errors better than layers above a kernel can.

## 10. What is the same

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
  offset faces meet, its rails the contact curves; corners are spheres, mitres and smaller balls rolled round larger fillets. These are the
  definitions another kernel use, so a fillet made here and one made there on the same edge are the same surface.
- **Direct editing.** Offsetting, moving, tapering and deleting faces with the neighbours extended to close the gap
  are the local operations the commercial kernels offer; so is recognising blends on a body that carries no history.
- **Mass properties** from integrals over the exact boundary, and **display meshes** from triangulating each face in
  its parameter plane with shared edge divisions, are done as everywhere.
- **Tolerant modelling where a file needs it.** A loose solid's vertices accept the curves that reach them within the
  file's own stray (§3, *Loose solids*), which is the job tolerant vertices and edges do in another kernel and Open
  CASCADE. The difference is that here the reach belongs to the operation, not to the stored entity, so
  it does not persist or grow from one operation to the next.
- **Spatial search** with box trees and sweeps over boxes.

A file from another system therefore means here what it meant there, and a user's expectation of what a fillet, a
shell or a Boolean gives carries over unchanged. Where dittoCAD refuses something another system accepts, that is a
gap in this kernel's coverage and is listed in the plan, not a difference in what the operation means.

## 11. Gaps and refusals

What the kernel does not do yet. Each case is refused with a failure that says so. None is answered with a guess. Each
is a bug with a fix plan in the backlog, never an accepted limitation (§7).

- **Sheet, wire and non-manifold bodies** are not modelled (§2). STEP files holding only surface models or tessellated
  shapes are not read.
- **Blends at corners with curved faces or edges** beyond the corners built (ball corners, unequal fillets made in turn, smooth
  runs, mitres, chamfer apexes, blends of both kinds made in turn) are refused. Blends of both kinds that neither the
  sweep nor the cut makes are made in turn, the concave ones first and the convex ones carried on round them, else the
  other way round (`InTurn`). The fill of an inside corner whose wall runs on into a round tighter than the ball goes on
  straight until the body closes the hollow under it (`SectionCut`). A ball wider than a tooth on a round shaft takes
  that tooth's corner down to the shaft, and leaves the shaft and the teeth beside it as they were (`heldToTooth`). A
  fillet whose edge runs on smoothly into an edge not blended rolls on past its end over the same two surfaces, and the
  faces beyond trim its one face down to nothing (`RunOut`). Only where the ball does not come out on those faces does it
  stop square to its edge in a flat end face (`StoppedEnd`, `RunOnStop`), as does a blend whose third face at its end
  turns away from it. Fillets roll on B-spline faces over their offsets ([OffsetSurface]), and along traced edges, whose
  centre paths are open traces. Past a B-spline's side the distance is to the patch carried on straight, and its bend
  there is measured from the gradient, not the side's.
- **Variable-radius blends** are not built.
- **Face moves on imported solids where rounds must be remade together** are refused, with the round named: a chain of
  rounds where one is remade and the next is carried whole, a corner where rounds made anew meet and no longer meet at
  one point (the cup's handle flats, the door stop's file rounds), a smooth edge along a B-spline curve.
- **A cut passing 0.00001 to 0.0001 mm beside the point a B-spline closes to** (the tip of an imported dome) is refused
  (`Tracing.throughClosing`): the surface bends without bound there and the search for the curve would not end. A cut
  through the point itself, and one 0.001 mm or more beside it, is made. A box corner a billionth of a millimetre off
  the point is refused as a region that cannot be told.
- **Surface pairs with no closed form and no successful trace** are refused as geometry with no intersection yet.
- **Lofts along guide curves, sweeps along arbitrary paths with twist, surfacing tools, and healing of solids loose by more than a micron**
  are not built.
- **Meshes** as model geometry (scans, STL editing) are not in the kernel. They are planned after the MVP.
