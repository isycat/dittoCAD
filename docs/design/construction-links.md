# Construction and links

An assessment, not a build. It records how construction planes, lines and points are to relate to what they are made
from, what the code does today, and the work between the two.

## The rule

Decided by the maintainer (2026-11-25):

- A link is a link: an optional thing that ties elements together. An element has links or has none. There is no
  linked kind of element and no unlinked kind, and no stored variant of an element that stands for "linked".
- Construction is not special. A construction plane, line or point is an element like any other, and is linked by
  default to what it was made from, as anything else placed from other geometry is.
- That holds whatever was picked: a face, an edge, a vertex, another construction element, or geometry of another
  part. No pick is treated differently.
- A link is made of parts, each a single dependency (a snap or alignment, a sketch profile). Each part can be broken
  on its own. A part that no longer works says so in the link itself, never by implication when something later
  fails. A prompt names exactly which part it breaks. Only what has to break is broken.

## What the code does today

A construction element does not carry links. It is stored as one of several variants (`Datum`, dittocad-model
`Document.kt`), and whether it follows other geometry depends on which variant it is: some hold names of faces and
places and follow them, some hold plain numbers and never move. That is the special treatment the rule above ends:
the dependency is buried in the element's own definition where it should be a link beside it.

What follows from it, way by way. "Follows" means the construction moves when what it was made from moves.

| Tool | Follows today, made from a volume's faces, edges and vertices | Never follows today |
|---|---|---|
| Plane | on face; from 3 points; through line and point; through 2 lines; of circle | offset from plane; normal to line at point; parallel through point; midway between 2 planes; tangent to cylinder at point; at angle about line (only its angle is live) |
| Line | along edge; from 2 points; from cylinder; from circle; where 2 planes meet (only two faces of one volume sharing an edge) | through point; normal to plane at point; normal to line at point; parallel through point; midway between 2 lines |
| Point | at vertex; at midpoint; at centre; at centroid; along edge; where 3 planes meet (only three faces meeting in a real corner) | where line meets plane |

Of 28 ways, 14 follow, 2 follow only in the case named, and 12 never do. Further:

- Every way stops following as soon as one pick is another construction plane, line or point. A place can be named
  only by the faces of a volume it lies on.
- A way that does not follow says nothing. It reports the same as one that does.
- Unlink cuts everything a construction reads at once (`Session.unlink`). There is no breaking one part.
- Sketch points and sketch lines are not read by the construction ways at all.

## Where it has to get to

- **A construction element is a plane, a line or a point with a location and a rotation**, as every thing has
  (Model: attributes). Nothing about what it follows is part of what it is.
- **What it follows is links on those attributes**, made the one way snapping makes them (Model: links). The face
  links that exist already cover most of it: in its plane, at a distance, parallel, concentric, tangent. A plane
  parallel to a face through a corner is two link parts: its rotation parallel to the face, its location on the
  corner. A plane offset from another is one part with a distance.
- **Every way makes links by default.** A way is only a quick route to a plane, line or point with the right links.
- **A link can tie to any element**: a construction plane, line or point, a sketch's geometry, or another part's
  geometry, as well as a volume's faces.
- **Parts break alone.** The inspector lists a thing's link parts, one line each: what it does, what it is tied to,
  and Unlink. This list is the same for every element, not a construction feature. Unlinking the face a plane's angle
  is measured from leaves it passing through its edge.
- **A part that cannot hold is shown as such in the list**, with the reason, and can be tied again. One whose target
  has vanished for now waits and holds again when it returns, as links do today.
- **Nothing is dropped silently.** Where a part cannot be made at all (a preview with no lasting name, a tie that
  would make a loop), the heads-up place says which part and why.
- **Older files.** Each stored variant is read as a plain plane, line or point with the links it implied; those that
  held plain numbers open with no links. The model builds as it did (Model: non-destructive).

## What the one link mechanism lacks (survey, CON-01)

Read on dev `eb10056`. Paths are under `dittocad-model/src/commonMain/kotlin/dittocad/model/` unless they name the ui.

What there is:

- One link is a `SnapLink` (`document/SnapLinks.kt`): a handle of an owner (a feature, an element, a face, a part)
  held to a place (`Anchor`), with an optional offset. The handle's names say which attribute it drives: a location
  axis (`Location x`, `y`, `z`), a size, or `Facing`.
- The model solves location parts for features and elements (`evaluation/LocationSolving.kt`, `locationSolved`,
  `placeMeeting`), sizes (`evaluation/LinkSolving.kt`, `sizeSolved`) and `Facing` for a face's rotation only
  (`evaluation/MadeSolving.kt`, `facingSolved`, owner `HandleOwner.Face`, held to the normal of a flat face).
- Places are named by the faces of volumes only: `Anchor.Corner`, `OnEdge`, `Centre`, `OnFace`, and `OnPlane` (a
  point on a principal plane, which never moves).
- Each `SnapLink` is unlinked on its own (`Document.unlinkingSnap`) and listed with its own Unlink in the inspector
  (ui `Links.kt`, `SnapLinksSection`). A feature's other ties (a sketch, a face, a plane it reads, `document/Link`)
  are cut one at a time too (`evaluation/Unlinking.kt`, `Part.unlinking`).
- Links between two parts are left to the window: the model solves only those whose handle and place are in the same
  part (`evaluation/LinkSolving.kt`, `Solving.of`; `evaluation/SnapAnchors.kt`, `linkReads`).

What a construction element does instead: it holds its ties inside `Datum` (`document/Document.kt`) as faces and
anchors of its own (`OnFace`, `OnAxis`, `Between`, `Centroid`, `Through`) or as plain numbers (`Plane`, `Line`,
`Point`, `ThroughPoints`, `Fixed`, `FixedLine`, `AtAngle`). It is placed by `Datum.origin` and its element's place
only; its own location and rotation are never read (`evaluation/Evaluator.kt`, `datumsOf`).

The answers asked for:

- **"Midway between" is not a link part.** It exists only as `Datum.Between`, a point between anchors.
- **"Square to" is not a link part, nor any face constraint.** `FaceConstraintKind` has parallel, distance, coincident,
  concentric, tangent, radius and diameter. The only rotation part is `Facing`, parallel, and only for a face.
- **No link can tie to a construction element, a sketch's geometry or another part's geometry in the model.** Every
  `Anchor` but `OnPlane` is named by faces of volumes; the window alone follows links between parts.

The missing pieces, each with the file it belongs in:

1. **A construction element placed by its own location and rotation.** A plane is its own XY, a line its own Z, a
   point its own origin, all carried by the feature's location and rotation and then its element's place. Today
   `datumsOf` ignores both. Files: a new `evaluation/ConstructionPlaces.kt` (`Evaluator.kt` is at detekt's size limit),
   ui `MoveHandles.kt` (`movingAxesOf`, `originOf`) so every construction moves and turns as any feature does.
2. **A rotation part for a feature, not only a face.** `Facing` held on `HandleOwner.Feature`: turns the feature so its
   own Z (a plane's normal, a line's way) runs along the place's direction, its offset an angle turned about a line
   where one is given (a plane at an angle). A second part, `Aiming`, turns it about its own Z so its own X points at a
   place (a plane through three points keeps its first-to-second x axis). File: a new `evaluation/FacingSolving.kt`,
   called where `LinkSolving.kt` meets a feature's links; the names in `HandleNames` (`document/SnapLinks.kt`).
3. **A direction for every place.** `Facing` reads a flat face's normal only. Needed: a round face's axis, a straight
   edge's way, a construction plane's normal and a line's way, the normal of three places, the way from one place to
   another, the way square to two others, and the way out from a round face's axis through a place (tangent to a
   cylinder). File: `evaluation/SnapAnchors.kt` (`Anchor.direction`, beside `Anchor.point`).
4. **Places named by construction elements and sketches.** `Anchor.Construction` (a point; a plane's or line's
   origin, normal or way) and `Anchor.Sketched` (a sketch point). Placing them needs the run's construction places,
   which `RunSoFar` already carries (`datums`), and ordering must read the feature they name (`Anchor.reads`,
   `Document.linkReads` in `evaluation/SnapAnchors.kt`). Files: `document/SnapLinks.kt`, `evaluation/SnapAnchors.kt`.
5. **Places made from other places.** `Anchor.Between` (midway or part way, today `Datum.Between`), `Anchor.Centroid`
   (today `Datum.Centroid`), `Anchor.Meeting` (where two lines, a line and a plane, or three planes meet, whatever
   names them; today only three faces of one volume meeting in a real corner, `Anchor.Corner`). The line where two
   planes meet is a location on `Anchor.Meeting` of the two and a `Facing` square to both. Files:
   `document/SnapLinks.kt`, `evaluation/SnapAnchors.kt`, `evaluation/PointBetween.kt` and
   `evaluation/ThroughPlaces.kt` (their sums move to the anchors).
6. **A linked construction placed among the features.** Free ones are placed before the run (`datumsOf`); those whose
   links read faces must wait until the faces are made, as `lyingOn` does today for `OnFace`. Files:
   `evaluation/Evaluator.kt` (`construction`), `evaluation/LinkSolving.kt` (`solvedAmong`).
7. **Links to another part solved by the model.** `Solving.of` and `linkReads` drop them. A construction tied to
   another part's geometry needs that part made first, as part places are (`evaluation/PartPlaceSolving.kt`).
8. **A part that cannot hold says so in the link.** `LinksSolved` lists what held and leaves the rest to the window,
   with no reason. Needed: each part not held, with the problem (target not there now, a loop, directions that fix
   nothing), shown on its row with Link again. Files: `evaluation/LinkSolving.kt` (`LinksSolved`), ui `Links.kt`.
9. **Older files.** On open each variant is read as a plane, line or point with location, rotation and links:
   `OnFace` as Facing and location on the face (its origin as the offset), `OnAxis` as Facing along the axis and
   location on it, `Between`, `Centroid` and `Through` as location (and Facing, Aiming) on the new anchors;
   `ThroughPoints`, `Fixed`, `FixedLine` and `AtAngle` as location and rotation numbers with no links, the face or plane
   they were frozen from kept so they can be tied again. An `AtAngle` angle written as a parameter stays live as the
   offset of its `Facing`. Files: `evaluation/Upgrades.kt`, `document/DocumentFormat.kt`, docs/format-versions.md.
   `Datum` then holds `Plane`, `Line` and `Point` only.
10. **Unlink one part with confirmation.** Already one at a time for snap links; construction's ties join them by
    piece 9. `Session.unlink` (ui) keeps cutting all of a thing's links at once and stays for that one command. The
    prompt names the part (ui `Linking.kt`, `Relinking.kt`).

The work in CON-02 is cut into CON-06 to CON-09 in the backlog.

Built in CON-08, first part: `Anchor.Construction` (a construction point, a plane's or line's origin; facing, its normal
or way), `Anchor.Between` (part way between two places; facing, the way from the first to the second),
`Anchor.Centroid`, `Anchor.Meeting` (two lines crossing, a line through a plane, three planes; two planes along their
line) and `Anchor.Square` (facing, square to two ways). Directions now also read a straight edge's way and a round
edge's normal. Ordering reads the construction a place names (`Anchor.reads`). Sums in `evaluation/Carrier.kt`.
CON-03, first part: the ways placing from points, lines and planes (line from 2 points, line where 2 planes meet,
plane through a line and a point, through 2 lines, normal to a line, parallel through a point, midway, point where a
line meets a plane, where 3 planes meet) make a plain plane, line or point standing by its own location and rotation
(model `evaluation/PlainStanding.kt`) and tie it to the picks, construction included, with Location and Facing parts
(ui `ConstructionTies.kt`, `Way.ties`). Picks of volumes a linked variant already follows are left as they are. CON-03, second part: line through a point, parallel through
a point, normal to a plane at a point and midway between two lines; plane from 3 points (located at the first, facing
square to the ways to the other two, its x axis aimed at the second); points midway between two and at
the centroid of three or more (each point in turn pulls the centroid a k-th of the way, `Anchor.Between` with its
share) (ui `MoreConstructionTies.kt`). A
plane tied by Facing alone keeps its x axis by the least turn, so no Aiming part yet. CON-08, second part: `Anchor.Sketched` (a sketch's point as it is solved where the sketch lies; model `SketchPoints`, read through `RunSoFar.sketched`); a part tied to a point no longer drawn says so. Third part: a selected sketch's points are picked on the model (ui `SketchPointAt.kt`, `Selection.SketchedPoints`) and
every construction way reads them as points, tied by `Anchor.Sketched`. A Facing part may be turned about a line:
`Anchor.Turned(from, about)` is the way of `from` taken square to the line, turned by the link's offset, an angle that
stays live as a parameter (model `FacingSolving.kt`); a plane at an angle is Facing on it and Location on the line. Still
to do at that point: older variants read as links (piece 9), links between parts (piece 7).

CON-02 (format 155): `Datum` stores only a plane, a line or a point, each standing by its own location and rotation. A
value typed for one is its own attribute: a plane's `angle` and `distance`, a line's `angle`, a point's `share`. The link
it is measured along names only the place it is measured from, so the element follows that place and keeps its value
(model `document/Measures.kt`). `ConstructionPick` describes tool input, not file
data. Before insertion the tool resolves the picks into a location and rotation, with ordinary snap links for the parts
that follow geometry or a parameter. Unlinking leaves the solved placement in place. A file
from before that holds any other construction is refused with the reason and left as it is on disk. Repository files are rewritten
rather than converting old variants on open. Links between parts are separate work (piece 7).

## Other programs

another app all tie a construction plane to its picks for good: it is rebuilt from them, and the
only way out is to delete it or replace a pick (another app: or to give up the timeline altogether). None lets one part
be cut while the rest holds, and none keeps what a cut part read so it can be tied again. another app's mid plane also
takes two planes that cross, as dittoCAD's does: `Anchor.Halfway` is the one place its location and facing are tied to, so
it stays halfway as either moves, through where they come to lie side by side (CON-05).

## Work

Backlog CON-01 to CON-05.
