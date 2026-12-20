# A placed file solid stands where its file has it (PERF-44 step 5)

Status: approved with changes by design review (2026-12-03). Build to the required changes in
`placed-solids-stand-review-design review.md`; the outcome is in `docs/decisions.md`.

## Where things are now (dev, 2026-12-03)

- A part that places a STEP file's solid evaluates it through `StepFiles.named(solid, scope, by)`: the solid renamed
  into the part's scope (new face wrappers sharing the solid's loops), then `Body.transformed(by)`. `transformed` lays
  out a vertex, edge and face of its own for every one of the solid's, and each surface and curve is moved lazily
  (`Moving`) when read. The body records its source (`Body.motion`, `Body.standing`).
- Since stages A to C, almost nothing reads through those laid-out copies:
  - Drawing meshes the source once and draws it moved (`BodyMesh.motion`).
  - Boxes, the collision search's order and its pair frames read `motion.source` plus the transform
    (`PlacedBounds.kt`).
  - Picking finds a solid's edges and vertices once, shared by every body that places it. The RC buggy has 644 placed
    parts over 198 solids, and finds 198.
  - Keys answer where they are drawn, by numbers for analytic geometry and through the source for B-splines.
  - A context switch builds no wrappers.
  - `MovedCopies` counts bodies laid out, surfaces and curves moved and nets copied. Tests assert that open, draw, a
    context switch and picking add nothing to the last two.
- What is left is the laying out itself. The front suspension's open lays out 91 bodies, one per placed file solid.
  Each holds a copy of its solid's topology (about 45k edges and 20k faces on the buggy at rest, about 25 MB), and
  nothing reads most of it.

## Proposal

1. **Evaluation keeps the solid and its motion.** For a file solid moved by its feature's placing and origin, the
   evaluation's volume is the renamed solid standing where its file has it, plus that motion. It is not
   `transformed`. The motion is the one `Evaluator.moved(definition)` works out today. `Body.motion` already says that a
   body is another moved, so no new kind of thing is made. The volume's body is the standing one, and its motion is
   held beside it in the evaluation's own record of the volume. No element kind or stored type changes; this is
   runtime state only.
2. **The scene shows the solid plus its motion.** `SceneBody.body` is the standing solid. Its placement is the view's
   placement after the volume's motion. Keys made for it hold the two apart: `drawn` (solid to view) and `own` (solid
   to part frame). Step (a) is on dev: `standingAt` works with the solid's own faces and edges, and `inPart` writes
   values into the part's features. Both are the same while `own` is null.
3. **Readers in the model that need the part's frame go through the motion.** These are evaluation lookups that turn
   a picked point into an anchor: `facePointAt`, `edgePointOn`, `centreAt`, `cornerAt`, `Anchor.point(bodies)`. They
   take and return part-frame points and apply the volume's motion themselves: back to the solid to search it, out to
   the part with the answer. That is a few numbers per call. A gate like `InPart` marks the evaluation's raw body, so a
   reader that forgets the motion fails to compile instead of answering in the wrong frame.
4. **A feature that edits a placed solid runs where the solid stands.** A fillet, chamfer, face move or delete, shell,
   cut or extension acting on it is evaluated on the standing solid. Its own inputs (a sketch's plane and profile, a
   cutter's volume, a direction or a point) are carried into the solid's frame by the motion's inverse. Those inputs
   are small: a plane or line moves by a few numbers, and a cutter extruded from a sketch is built in the solid's frame
   from its moved profile. The result keeps the same motion. A rigid motion commutes with every one of these
   operations, so the result is the same body the laid-out path makes, moved. Face names do not depend on the frame,
   so anchors and references are unchanged.
5. **Where two large placed volumes meet, one is laid out, counted and said.** An add or cut between two placed file
   solids of different motions in one part needs both in one frame. The smaller one, by face count, is laid out into
   the larger one's frame with `Body.transformed`. `MovedCopies.bodies` counts it, and a test pins that it is the only
   way a placed solid is ever laid out.

## How this differs from the lay-out-on-demand step design review rejected

That step kept `transformed` and made it lazy. A placed body still was a laid-out body, built the first time anything
asked for its faces or edges. The first pick laid out the whole part, and so did every drag step that read the moved
body. The cost moved to interaction instead of going away.

Here nothing is laid out to be read: not at open, not on a pick, not on a drag step. A pick reads the standing solid
through the key's two transforms. A drag changes only the view placement, and the solid and its motion are untouched.
The one place a placed solid's topology is copied is step 5, an operation whose two big operands stand in different
frames. That is counted, and it is exactly the case where the kernel needs one frame anyway.

## Does the first edit on a placed part stay instant?

Yes, as far as laying out goes. Today the first edit of a placed file solid finds the laid-out body ready, because
open made it. Under this proposal the edit runs on the standing solid (step 4), so there is nothing to lay out. The
edit costs what the feature costs, plus moving its few inputs. The one exception is step 5's Boolean between two big
placed volumes. That lays out the smaller one, the same O(faces) the open used to pay for it, paid only by that edit
and only once, since the result is kept.

The renamed wrappers (`renamed` into the part's scope) stay as they are. They are made once per solid and scope,
shared by every linked instance, and they share the solid's loops.

## Tests

- **Open, draw, orbit, pick, hover, select, highlight, measure, snap, a drag with a selection and a context switch:**
  `MovedCopies` (bodies, moved, nets) unchanged. The front suspension's open lays out 0 bodies.
- **The first edit of each kind on a placed, turned file solid** (fillet, chamfer, face move, delete, cut by a sketch
  extrusion, shell): 0 bodies laid out. The result is the same as the laid-out path's moved result, within tolerance:
  the same face names, the same volume, and the same mesh carried by the motion.
- **Anchors:** a corner, an edge point, a face point and a centre picked on a placed, turned part are stored and found
  again exactly as on the same part at the origin, carried by the placement.
- **Step 5:** a cut between two placed file solids lays out exactly the smaller one, once.

## Slice 1: the volume type (2026-12-03)

An evaluation's bodies are now volumes (`Volume`: the solid where it stands and `own`, the motion into the part, null
where it stands there). Nothing is placed yet: every volume still stands in its part, so laying it out costs nothing and
nothing reads differently. The type is the gate: a reader that needs faces in the part's frame must ask for
`laidOut()`, which is counted (`LaidOut.count`), and a reader that only needs a box, a name, a volume or the solid shared
by every placement reads the volume itself (`bounds`, `placedBounds`, `solidRead`, `movedBy`, `solid` for names).
Collision candidates, part boxes, the dependency watch's boxes and the colouring and naming of faces read the volume.
`VolumeTest` pins it: a moved volume is boxed and read with no body laid out, and laid out once however often asked.

Callers still laying out, to be converted before or as file solids are flipped to stand with their motion:

- **Feature evaluation:** `Evaluator` (sketch references, includes, solving, joins, links, turning, linked instances),
  `Watching` (watched bodies read by feature inputs), `BlendHalf`, `FaceMoves`, `TangentEdges`, `TurnedSlide`,
  `ConstraintsLinked`, `LinksAcross`, `LinksOf`, `LocationsResolved`, `RemadeFromFile`, `Upgrades`, `SnapScope`, and the
  mirror image in `Results`.
- **UI anchors and links:** `LinkedConstruction`, `LinkedWays`, `ConstructionTies`, `PrimitivePicks`, `SpaceSketchView`,
  `PlaneAtAngle`, `FaceLinkWay`, `CurveWays`, `SurfaceWays`, `Links`, `ParallelLinks`, `SnapLinking`, `BrokenReferences`,
  `OutlineToUse`.
- **Scene and meshes:** `PartsMaking`, `Session`, `Reshown`, `PeekUnder`, `RepeatEdits`, `SketchEdits`, `OpenTool`.
- **Drags, assemblies, joints and collisions:** `PartDrag`, `FaceMover`, `Movers`, `MoveToolTurn`, `Joints`,
  `Collisions` (UI and model, after the box test).
- **Export, print and drawings:** `StepDocuments`, `MeshDocuments`, `PrintAhead`, `DrawingEvaluator`, `Measuring`.

The tests that assert `laidOut()` is never called on open, draw, pick, drag and context switch come with the flip,
when a placed volume first exists to count.

## Slice 2: file solids stand with their motion (2026-12-03)

A file solid placed in its part is now the file's one solid, read and named once per scope, standing where the file has
it, with the placing as `own` (`StepFiles.named`, keyed by scope and placing). Nothing is moved on open.

- **Scene:** a scene body carries `own` beside its placement. Painting draws the standing solid's mesh under its motion;
  keys carry `own`, and `partOf`, `partAlong`, `inPart` and `inPartAlong` answer in the part's frame, `drawnAt` and
  `standingAt` between the drawn and the standing frames.
- **Readers converted:** meshing and carried volumes in `PartsMaking`, scene reuse in `Session`, `Reshown`,
  `PeekUnder`, `LastGood`; collisions (model and UI) compare the two solids where they stand through both motions;
  joints, joining, dragging, snapping, snap scope and axis inference read volumes and carry their faces by `own`;
  blends read standing solids (`Watching.havingStanding`) and keep the motion on what they make; handles, sizes,
  construction planes, round axes and plane-at-angle datums draw and write through the key's frames.
- **Pinned:** `PlacedSolidsReadOnceTest` (model) and `PlacedVolumesStandTest` (UI) count `LaidOut.count` and
  `MovedCopies.bodies` across open, draw, pick, entering each part and back, and a part drag: no change.

Still laying out a placed volume, for slice 3: feature evaluation other than blends (sketch references, includes,
solving, links, turning, linked instances, face moves, mirrors in `Results`), `PartPlaceSolving` and anchor lookups,
UI links and construction ties, export, print and drawings, and interference. A feature that lays out a placed volume
loses its motion on what it makes; slice 3 carries the tool by the inverse motion instead. `Between` across two volumes
of one part with different motions lays both out.

## Slice 3: features work where the solid stands (2026-12-03)

- **Faces changed in place** (face move, face delete, face hold, shell, draft, and the turns and locations folded into
  any feature) run on the solid where it stands (`Watched.standing`) and keep its motion (`Watched.carrying`). A size,
  a distance along a normal, a name and how faces meet are the same in either frame. What a move reads in the part is
  carried in by the inverse motion at one place each: a location's vector (`Turning.located`), a line not read off the
  body (principal, fixed and construction axes, `Turning.turned`), a draft's neutral plane. A face hold whose held face
  lies on a volume of another motion reads that volume where the moved one stands (`Watched.inFrameOf`), counted.
- **Cuts, adds and intersections** carry their finished tool, built exactly as before in the part's frame, to where each
  target stands (`carriedTo`, once per motion), and the target keeps its motion. An add meeting targets of different
  motions merges where the target of most faces stands and lays the others out there, counted (`Volume.inFrameOf`).
- **Lookups that answer in the part** read the solid and carry only the answer: a sketch's plane on a face
  (`SketchPlacing.planeOn`, `planeAmong`), a plane link (`planeRead`), axes found for folded locations, face planes in
  upgrades. Readers needing only names or how faces meet read the solid: tangent edges, blend halves, blend chains, and
  the body a face drag reaches over (`bodyBeforeFaceMove`, which the drag's own moves now share).
- **Out of the evaluation:** a mesh export and the print's meshes read each solid where it stands and place it by its
  motion, one mesh per solid. A STEP export lays each solid out for the file alone and lets it go (`laidOutOnce`).
- Going through the bodies a feature is given reads each only as it is reached, and the bodies around a scope are
  joined to the scope's lazily (`Besides`), so a reader that stops at the face it looks for lays nothing else out.
- **Pinned:** `PlacedEditsStandTest`: a face move out and in, a shell, a face carried by a location, a draft and a cut
  through, each on a solid placed turned and moved, lay out 0 volumes, keep the placing, and make the same solid (face
  names, faces, edges, vertices, volume) as the same edit on the solid where the file has it, its inputs carried there.
  A changed placing is followed by the edit.

Still laying out a placed volume, for the next slice: sketches' used edges and held points (`usedOf`, `holdsOf`),
linked elements and includes (`linkedResult`, `includedAmong`), solving and part placing (`PartPlaceSolving`), links
across parts (`LinksAcross`, `ConstraintsLinked`), the sliding of turned faces (`TurnedSlide`), files remade
(`RemadeFromFile`), UI anchors, links and construction ties, drawings, measuring and interference (parked with the
collision work). Mirrors and mirror images lay out by nature (a reflection is not rigid). The faces a sketch on a placed
face projects, and a feature placed by its own location and rotation acting on a placed volume, are laid out too.

## Slice 4: places, instances and patterns read through the motion (2026-12-03)

- **Places on a volume** (`Anchor.Corner`, `OnEdge`, `Centre`, `OnFace`) naming the faces of one volume carried into
  its part are found where its solid stands (`Anchor.standing`): the point they were found near carried in, the point
  or carrier found carried out. Every reader of `Anchor.point` and `carrier` (links made by snapping, sketches' held
  points, construction through places, links across parts, joints) reads through the motion where the bodies it is
  given know their volumes (`VolumesBehind`). Making a place from a pick (`cornerAt`, `edgePointAt`, `centreAt`,
  `facePointAt`) looks on the standing solid with the picked point carried in, and stores the point it was handed.
- **Sketches' used edges** are found on the standing solid and seen from the sketch's plane carried there; pieces are
  still counted in the order their middles lie in the part.
- **Instances and pattern copies** of a volume are its solid renamed for the copy plus its motion then the copy's place
  (`carriedVolume`); a reflection is laid out. A pattern that adds or cuts lays its copies out for the one tool, once.
- **Interface:** a sketch's plane on a face, a primitive standing on a face, and the face spots of angled planes and
  sketches in space read the standing solid.
- **Pinned:** `PlacedEditsStandTest.anchorsOnAPlacedSolidAreFoundWhereItIsDrawn`.

Still laying out: `TurnedSlide`, `RemadeFromFile`, `ConstraintsLinked` (a one-off upgrade), the composite acting as a
tool, centroids, `FaceMover.faceOf` and the move tool's turns, `RepeatEdits`, drawings and measuring, interference
(parked), and mirrors (by nature).

## Slice 5: faces read by name where the solid stands (2026-12-03)

- **Found by name, read standing** (`StandingFaces.kt`): a reader that finds a face, edge, axis or plane by the names
  faces carry goes through the solid behind each body where it stands (`standingSolids`, `standingSolid`,
  `foundStanding`, `FaceLink.firstStanding`) and carries only its answer by the volume's motion. Edges and axes
  (`lineOfEdge`, `axisOfFace`, `ownAxisOf`), face planes (`planeOf`, a mirror plane on a face), axes and ties of
  construction on faces, centroids (anchors and construction points), the flat face a location or a parallel link moves
  (`flatFaceOf`), and a turned face's slide (`TurnedSlide`), whose slide is found on the standing solid and carried out
  as its normal is.
- **Interface:** the move tool's face, its origin and its turn axes; a parallel link's two faces; what a pattern or a
  mirror repeats (`volumesOf`, now volumes); the middle a volume's handle starts at, from volume boxes.
- **A placing that is the identity to the file's accuracy is none** (`StepFiles.named`): one that moves no corner of
  the solid's box further than the accuracy the solid was read to stands where its file has it, with no motion. Placings
  worked out from a file's numbers are often the identity to the last bits (623 of the RC buggy's 644 volumes).
- **Pattern copies drawn where they are:** a pattern's sizes and handles, and its first step, read each copy's mesh
  points through its scene body's placement (`RepeatSizes`, `MadeHandles`), as a shell's and a revolve's handles now do.
- `RemadeFromFile.ownBodyOf` evaluates a feature alone at the origin, so nothing placed is laid out there.
- **Pinned:** `PlacedEditsStandTest.linesAxesAndCentroidsOfAPlacedSolidAreReadWhereItStands`,
  `PlacedEditsStandTest.aPlacingThatIsTheIdentityToTheFilesAccuracyIsNone`,
  `PlacedVolumesStandTest.theMoveToolAndRepeatsReadAPlacedSolidWhereItStands`.

**Mirrors.** A reflection can be a placing: design review approved it with required changes
(`mirror-placing-review-design review.md`): a gate on raw reflecting motions, frames carried with `transformedKeepingZ` or the
kernel's surface move, rotation senses per axis kind, a front-culling twin for each culled shader with batches split by
handedness, mesh export winding, and a mirror that adds or cuts laying its image out once. That is the next slice, in the
review's order. Drawings and measuring wait with it: the projection hides each body by every other in one frame.

Still laying out: drawings and measuring, `ConstraintsLinked` (a one-off upgrade), the composite acting as a tool,
interference (parked), and mirrors.

## Slice 6a: mirror images read through a reflecting motion, model side (2026-12-03)

Following the reviewed design (mirror-placing-review-design review.md). A volume's raw motion (`Volume.own`) is behind the
`RawPlacing` opt-in: a reader that forgets the motion may reflect no longer compiles. Readers use the safe reads in
`VolumeReads.kt` (point, direction, whole surface, whole curve, plane, plane carried back), and only helpers that
compose the motion whole opt in. Fixed on the way: a flat face's plane read off a placed solid kept its normal
(`Volume.plane`, `StandingSolid.plane` carry it as a direction, turning y round under a mirror), so a sketch on a
mirrored face keeps its side; the draft's neutral plane is carried back the same way, so its pull is not reversed; a
mesh placed in a mirror (export, print) turns its triangles round. A face turned where a mirror image's solid stands
turns the other way round unless the line read there turns round with the image (a round face's axis, a flat face's own
y axis, an edge of the face turned). Tests: MirroredVolumeReadsTest, MirroredFaceTurnsTest (six line kinds against the
laid-out image), MeshExportTest. Next: mirrored part link, pattern copies and the mirror feature keep the source's solid
under the reflecting motion (the renderer draws it since cc420d96f).

## Slice 6b: mirror images keep their source's solid (2026-12-03)

- **Model:** a part linked as a mirror image (`Evaluation.movedBy`), pattern copies and instances (`carriedVolume`), a
  mirror making a new body, and a feature placed by its own reflection, location and rotation (`carriedBy`) keep the
  source's one solid under the motion, which may reflect (`Volume.carriedBy`). Nothing is laid out. A mirror that adds or
  cuts lays its image out once, as the tool; a mirror or pattern of several volumes lays them out as one; a feature that
  grows what it makes is laid out (no motion of a solid grows it). A mirror or cut plane on a face is read where the
  face's solid stands (`Turning.frameOf`, shared by the mirror, the plane cut and a feature's own reflection).
- **Drawings and measuring:** each volume is drawn as the solid it is read from carried by its motion (`SeenSolid`): one
  mesh per solid however often it is placed; edges, outlines and cut regions carried out; whether a face hides a point
  asked where the face's solid stands; a section cut where each solid stands; picks and dimensions read off the standing
  solid, their pieces counted where they lie in the part.
- **Found on the way:** a mirror image laid out (`Body.transformed` under a reflection) drew without one of its hole's
  hidden outlines in a front view, where the image read through its motion and the same shape made in place both draw
  it. Drawings no longer lay out; STEP export, collisions (parked) and a face extruded from a placed volume still do.
- **Pinned:** `MirrorImagesStandTest` (0 laid out, 0 copies; one for a joining mirror), `MirroredEditsTest` (face move,
  face location, cut through, fillet, fillet chain, face extruded, sketch on a mirrored face, edge read, each the
  source's edit reflected), `MirrorImagesDrawnTest` (open, draw, pick: 0 laid out), `MirroredDrawingTest` (0 laid out;
  seen from all seven ways as the same shape made in place).

## Slice 6c: the last layouts (2026-12-03)

- **Face extruded from a placed volume:** the face's outline is read where its solid stands, the prism made there and
  carried by the solid's motion; the frozen outline kept is carried into the part, mirrored across its x axis under a
  reflection (`Frozen.carried`). A new body lays out nothing; one that joins lays its tool out once.
- **Constraints opened as links** (`ConstraintsLinked`, files before format 126): faces read where they stand and
  carried through their volume's motion; nothing laid out.
- **A composite acting as a tool, patterns and mirrors of several volumes** (`addedUp`): volumes carried alike are
  added where their solids stand and carried as one; the tool is laid out once and kept by no volume.
- **STEP export:** each solid is made when it is written and its edges let go before the next, so no two laid-out
  copies are held at once. A reflection is no STEP placement, so the file still holds each solid where it is.
- **Pinned:** `MirroredEditsTest` (face extruded), `FaceConstraintTest` (constraint on a mirror image: 0 laid out,
  anchored where its source's would be), `CompositeActsTest` (instance of a cutting composite: its tool laid out once,
  joined or not), `StepRoundTripTest` (each solid made once, in turn).

Still laying out: interference (parked), and a tool acting on other volumes once per acting (Booleans run in the
part's frame).

## What it does not change

No element kind, persisted feature type, stored value or file format. Features are stored as they are now, in the
part's frame. The hierarchy and the dependency graph are unchanged.
