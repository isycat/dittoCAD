# Complex elements: Hole and Gear

An assessment, not a build. A complex element is a higher-level extension of a composite element: a Hole, a Gear.
It is listed as that type in the elements panel, has that type's inspector, and holds ordinary elements that its sizes
keep in step. It can be turned into a plain composite element, after which its children are edited by hand. Its kind,
Hole or Gear, is a complex element type (the reference terms, 2026-11-25).

Decided by the owner (2026-11-25): a complex element may store its type and its sizes. The plain composite element
stays as simple as it is and gains nothing. The complex element is a layer above it.

What the owner has decided and what is still open is listed under
[What needs the reference approval](#what-needs-the-owners-approval).

## Summary

- A complex element is a plain composite element, unchanged, with its complex element type stored beside it: its type and
  that type's sizes. Its children are ordinary rows of the existing 16 kinds. No feature kind is added.
- The composite element's own stored fields, pinned by `ObjectModelTest`, do not change. Storing a type and sizes on
  a complex element is approved; each complex element type (Hole, Gear, and any later one) still needs the reference approval.
- A full chamfer on a cylinder works in the kernel today, on a solid post and on the floor of a blind hole, to exact
  volume. It gives a 90° point only: a chamfer stores one distance today. Drill points are 118° or 135°, which need a
  chamfer of two distances.
- A gear's toothed body can be a code element using the gear scripts already on dev, so a Gear composite needs no
  stored gear shape. This replaces the earlier recommendation of a gear shape for solids.
- Bevel and worm gears have no kernel support yet. Spur, helical, herringbone, internal and rack do.

## The idea within the model rules

| Rule | How it is kept |
|---|---|
| Model: things | A hole and a gear are things a person points at. Each child is a thing too and has its own row inside the composite. Nothing is hidden. |
| Model: operations | Nothing a person does is stored. Changing a size changes the composite's sizes; the children follow. |
| Model: links | Where a hole stands is its location, linked to edges and faces by the one link mechanism. |
| Model: hierarchy | The composite stands after what it builds on; its children are ordered by what they depend on. |
| Model: non-destructive | Converting to a plain composite loses no geometry and no size. |
| Model: closed kinds | No feature kind is added. The composite's type is a new stored field and waits for approval. |

A composite acts as one volume outside its own edit context. A complex element is the same: features applied to it
go after it, and picks on it light the composite, not a child.

## How it is stored

The composite element is stored exactly as today, its ten fields untouched. Its complex element type and sizes are stored beside it, in
the part, and names the composite it extends:

```
Part(
  ...,
  elements: the composite elements, as today,
  complexElements: List<ComplexElement>   // empty in every file made before
)

ComplexElement.Hole(element, sizes..., made: role -> the child that plays it)
ComplexElement.Gear(element, sizes..., made: role -> the child that plays it)
```

A composite that is no complex element is a plain composite and behaves as it always has. Nothing in the composite's own
code or storage knows about holes or gears: the layer above reads and writes its children through the same paths a
person's edits use.

- **Sizes** are maths text, as every size is, so each can read a parameter and be linked.
- **Children are stored as ordinary rows**, not made up afresh each time the file opens. Reasons: every row is real
  and visible when the composite is opened; converting to a plain composite is only removing its complex element type; a later version
  of the program that builds a hole differently does not change an old file until a size is edited; and the names of
  the children's faces stay the same, so links from outside hold.
- **Roles.** Each child plays a named role (bore, point, mouth chamfer, teeth, keyway). The composite stores which
  child plays which role. When a size changes, the child in each role is rewritten in place and keeps its identity. A
  role that is switched off removes its child; anything outside linked to that child's faces waits, as any link to a
  vanished face does, and holds again if the role is switched back on.
- **Derived values are never stored.** A gear's pitch diameter is shown, read-only, worked out from module and teeth.
- **Format.** One step for the part's list of complex elements. A file without it opens unchanged.

### What can be edited where

- **In the composite's inspector:** every size of its type. One change is one undo step, children included.
- **Children, inside a complex element:** shown when the composite is opened, selectable, measurable, linkable to. Their sizes
  are read-only and say "Set by Hole". Editing one offers the conversion below; it never edits silently and never
  refuses without a way forward.
- **Handles on the model:** the composite's own (a hole's depth and diameter, a gear's width and tip circle), each
  opening a value box, as every handle does.
- **Locked sizes** of the composite block the handle that would change them, as everywhere.

### Converting to a plain composite

A right-click command on a complex element. It removes the type and its sizes; the children stay exactly as they
are and become editable. Where a composite size read a parameter, the children's sizes that came from it keep reading
that parameter. One undo step.

It is instant (owner, 2026-11-25): the children are already stored as ordinary rows, so nothing is rebuilt, no
geometry is made again and no face changes its name. A test counts the work: none. There is no command that goes back the other way other than undo.

The command is **Convert to composite element** (owner, 2026-11-25). Dissolve keeps its one meaning: putting a
composite element's children in its place, the composite gone.

## A composite that cuts

Decided by the owner (2026-11-25): any composite element, plain or complex, applies to the volumes it meets as a
cut, an intersection or an add, as a single volume does. That it cannot today is a defect (backlog COMP-01), not part
of this design.

A Hole is therefore one tool volume that cuts. Its children build the tool: a cylinder, its point, its countersink or
counterbore. The composite as a whole cuts the volumes it meets, with targets inferred and overridable. One hole
through two volumes cuts both.

## Hole

### Full chamfer on a cylinder: what works today

Checked on dev at 755c62a with a kernel test (not committed), volumes against the exact formulas:

| Case | Chamfer | Result |
|---|---|---|
| Solid post, radius 5, top rim | 2 | built, exact |
| Solid post, radius 5, top rim | 4.999 | built, exact |
| Solid post, radius 5, top rim | 5 (the full radius) | built, a cone, the top face gone, exact |
| Blind hole, radius 4, floor rim | 1 | built, exact |
| Blind hole, radius 4, floor rim | 3.999 | built, exact |
| Blind hole, radius 4, floor rim | 4 (the full radius) | built, a cone floor, exact |

So a full chamfer works, cut or solid, in the kernel. Not checked: the same through the Chamfer tool in the window.

The limit: a chamfer stores one distance, set back equally on both faces, so its point is always 90° across. A drill
leaves 118° (general purpose) or 135° (hard materials); a 90° point is a spot drill's.

Decided by the owner (2026-11-25): a chamfer stores two distances. An angle is never stored: it is a way of typing
and reading the same two distances, and the inspector and handles take either, switched freely (backlog COMP-02,
COMP-03). A 118° point on a hole of radius r is a chamfer r across the floor and r / tan 59° up the wall.

### Sizes

| Size | Choices | Default |
|---|---|---|
| Diameter | typed; or picked from a standard: drill sizes, clearance for a screw size (ISO 273: close, normal, loose), tap drill for a thread | typed |
| End | to a depth; through all; up to a face | to a depth |
| Depth | a length | |
| Depth measured | to the end of the full diameter; or to the tip of the point | full diameter |
| Point | flat; 118°; 135°; 90°; a typed angle | 118° |
| Mouth | none; chamfer (two distances, typed as those or as a distance and an angle); countersink (diameter, angle: 90° metric, 82° inch); counterbore (diameter, depth) | none |
| Direction | square to the face it starts on; or along a picked line or edge | square to the face |
| Position | see below | |

Depth measured is a choice, not a second depth. Both figures are shown: the one typed, and the other, read-only,
beside it. Drawings give the depth of the full diameter, which is why it is the default. another app added the same
choice in 2020 (up to shoulder, up to tip). another app has no choice: its depth runs to where the point begins and the
point angle (118°, 135°, flat or typed) adds to it.

Threads are left for when drawings need the callouts.

### Children

| Role | Row | Notes |
|---|---|---|
| Bore | extrusion, a circle | its length is the full-diameter depth, worked out when depth is measured to the tip |
| Point | Chamfer on the bore's end rim, full radius across, its second distance set by the point's angle | absent when flat |
| Mouth | Chamfer on the mouth rim; or a second, wider extrusion (counterbore) | on the tool volume a mouth chamfer is a cone flaring outward, which is what a countersink cuts |

Converted to a plain composite, a hole is a cylinder, a full chamfer on its end and a chamfer at its mouth, which is
what a person would have modelled by hand.

### Position and offsets

The hole's position is its location on the face it starts on. Offsets are links, the same link a snap makes: the
hole's location held at a distance from an edge, a corner, an axis or another hole. A snap link already stores a
distance, so nothing new is stored.

How it should work:

1. With the Hole tool open, moving over a face shows the hole there. The two nearest straight edges of the face each
   show an offset to the hole's axis, live. Near a round edge or a round face's axis, the hole snaps onto that axis
   and shows no offsets. Near a corner or the middle of an edge it snaps there.
2. A click places it. The first offset's value box has the keyboard at once: type, Tab to the second, Enter.
3. Each offset has a far end on what it is measured from. Dragging that end to another edge, corner, axis, plane or
   hole measures from there. A click on the offset and then on a reference does the same.
4. An offset can be deleted (the hole is then free that way, placed by its numbers) or added from any reference.
   Two is not a limit: an angle and a radius about an axis is one more pair.
5. An offset reads a parameter as any size does, and typing a name makes the parameter.
6. After the tool is closed, selecting the hole shows its offsets again, editable in place and in the inspector's
   Position section, one line each: the distance, what it is measured from, and Unlink.
7. Many holes: the positions are a sketch's points, or the hole is patterned or instanced as any element is.

The same everywhere: the offset is one component, used wherever a thing is placed on or from another: a hole on a
face, a sketch on a face, a plane offset from a plane, a volume placed on a face, a pattern's start. Same look, same
keys, same far-end drag, same Unlink. A test places each of them and checks the same component answers.

Compared: another app places holes on sketch points only, so every position needs a sketch and its dimensions. another app
positions holes in a second tab with a sketch. another app has "from edges", two picked edges with a distance each, which
is the nearest to this, without re-picking by drag and without other kinds of reference.

## Gear

### What exists on dev

- Kernel (`Gears`, f6a9916): involute external gears, internal (ring) gears and racks, cut by the standard basic rack
  (ISO 53 profile A), with module, teeth, pressure angle, profile shift and backlash; root rounding and undercut as
  the rack generates them; refusals that give the reason and a fix. Helical and herringbone by a twisted extrusion;
  helical and herringbone racks. The whole gear is built directly, with no cut per tooth.
- Scripts: `gear`, `herringboneGear`, `internalGear`, `herringboneInternalGear`, `rack`, `herringboneRack`.
- Not there: bevel gears, worms and worm wheels, crown gears, a hub, a bore chamfer, any keying, a tool, an inspector.

### Types

| Type | Kernel today | What it needs |
|---|---|---|
| Spur | yes | |
| Helical (left or right hand) | yes | |
| Herringbone (double helical) | yes | an optional gap between the halves |
| Internal (ring), straight or helical | yes | |
| Rack, straight or helical | yes | |
| Straight bevel | no | teeth tapering to the cone's point; ISO 23509 geometry |
| Spiral and zerol bevel | no | curved teeth on the cone; later than straight bevel |
| Worm and worm wheel | no | a screw thread and a throated wheel; DIN 3975 flank forms |
| Crown (face) gear | no | teeth on a flat face meshing a spur pinion |
| Planetary set | from the above | a sun, planets and a ring, linked; a composite of gears, not a new tooth form |

Sprockets (ISO 606) and timing pulleys (GT2, HTD) are not gears but fit the same pattern as later types.

### Sizes

Teeth:

| Size | Notes | Default |
|---|---|---|
| Type | from the table above | spur |
| Module | metric; the preferred series (ISO 54): 0.5, 0.8, 1, 1.25, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10; any value typed | 1 |
| or diametral pitch | inch gears; the same size written the other way (25.4 / module) | |
| Teeth | a whole number; fewer than 17 at 20° undercuts unless shifted, which the inspector says | 20 |
| Pressure angle | 20° standard; 14.5° older inch gears; 25° | 20° |
| Helix angle and hand | helical, herringbone | 0° |
| Width | the thickness of the toothed part | |
| Profile shift | in modules | 0 |
| Backlash | taken off each tooth | 0 |
| Tip chamfer | on the tooth tips | none |
| End chamfer | on the tooth ends, both sides | none |
| Bevel: shaft angle, mate's teeth | set the cone | 90° |
| Worm: starts, lead | | 1 |

Body:

| Size | Notes |
|---|---|
| Hub | none; one side; both sides. Diameter and length each |
| Web | a recess each side: rim thickness, web thickness |
| Bore | diameter; none for a solid gear |
| Bore chamfer | size, both ends |
| Keying | see below |

Shown, never stored: pitch diameter, tip diameter, root diameter, base diameter, and with a mate chosen the centre
distance (module × (teeth 1 + teeth 2) / 2, plus shift).

Meshing with another gear is a link, not a new thing: the two share module and pressure angle, take opposite helix
hands, and stand the centre distance apart. Each is an ordinary linked size or location.

### Keying the bore: what the standards say

| Way | Standard | Sizes | First release |
|---|---|---|---|
| Plain | fit by tolerance (H7 bore) | none | yes |
| Parallel keyway | DIN 6885-1; ISO 773; BS 4235-1; JIS B 1301 (the same metric sizes). Inch: ANSI B17.1 | width and depth looked up from the bore, or typed; one keyway, or two at 180° or 120° | yes |
| Woodruff key | DIN 6888; ISO 3912; ANSI B17.2 | in the bore it is a straight keyway, as above | covered by the above |
| Taper key | DIN 6886 | the keyway's floor slopes 1:100 | later |
| D bore (one flat) | no general standard; follows the motor shaft | bore diameter and the distance across the flat | yes |
| Double D (two flats) | no general standard | bore diameter and the distance across the flats | yes |
| Hex bore, square bore | no shaft standard; sized across flats | across flats | yes |
| Set screw hole | screws: ISO 4026 to 4029 (DIN 913 to 916) | a threaded hole through the hub to the bore; one, or two at 90°; often over the key | yes, needs a hub, uses Hole |
| Cross pin hole | pins: ISO 2338, ISO 8752 | a hole through hub and bore | yes, uses Hole |
| Involute spline | DIN 5480; ISO 4156; ANSI B92.1 | module, teeth, 30° pressure angle | later |
| Straight-sided spline | ISO 14 (DIN ISO 14) | 6, 8 or 10 splines, light or medium series | later |
| Serration | DIN 5481 | | later |
| Polygon | DIN 32711 (three lobes), DIN 32712 (four) | | later |
| Clamping hub, taper bush | maker's sizes | a split hub with a screw; a tapered bore | later |

Parallel keyway sizes (DIN 6885-1), in millimetres. The keyway in the bore is the key's width wide and reaches the
hub depth beyond the bore's surface:

| Bore over | up to | Key width × height | Depth in shaft | Depth in hub |
|---|---|---|---|---|
| 6 | 8 | 2 × 2 | 1.2 | 1.0 |
| 8 | 10 | 3 × 3 | 1.8 | 1.4 |
| 10 | 12 | 4 × 4 | 2.5 | 1.8 |
| 12 | 17 | 5 × 5 | 3.0 | 2.3 |
| 17 | 22 | 6 × 6 | 3.5 | 2.8 |
| 22 | 30 | 8 × 7 | 4.0 | 3.3 |
| 30 | 38 | 10 × 8 | 5.0 | 3.3 |
| 38 | 44 | 12 × 8 | 5.0 | 3.3 |
| 44 | 50 | 14 × 9 | 5.5 | 3.8 |
| 50 | 58 | 16 × 10 | 6.0 | 4.3 |
| 58 | 65 | 18 × 11 | 7.0 | 4.4 |
| 65 | 75 | 20 × 12 | 7.5 | 4.9 |
| 75 | 85 | 22 × 14 | 9.0 | 5.4 |
| 85 | 95 | 25 × 14 | 9.0 | 5.4 |
| 95 | 110 | 28 × 16 | 10.0 | 6.4 |

Keyway width in the hub: JS9 for a normal fit, P9 for a close one. These are tolerances for drawings; the model is
made at the nominal size. The table is taken from a published summary of the standard and is to be checked against
the standard itself before it is built in.

The inspector's Keying field: the way, then its sizes. For a keyway, Size is "From the bore" (the table, shown
read-only) or typed.

### Children

| Role | Row | Notes |
|---|---|---|
| Teeth | code element, a `gear(...)` script | the one existing kind that makes every tooth form, helical included, in one row |
| Hub | extrusion, a circle, added | one each side |
| Web | extrusion, a ring, cut | one each side |
| Bore | extrusion, a circle, cut; or the D, hex or square outline | |
| Keyway | extrusion, a rectangle, cut | one a keyway |
| Bore chamfer, tip chamfer, end chamfer | Chamfer | |
| Set screw hole, cross pin hole | a Hole | a complex element inside a complex element |

Converted to a plain composite, a gear is a code element for its teeth and ordinary rows for everything else.

Why the teeth are a code element and not a stored gear shape: an extrusion has no twist and a sweep has no helix
path, so no visual kind can make a helical gear. The scripts already can. A stored gear shape would be a further
stored type for the same result. If the owner prefers the teeth as a solid with a gear shape, that is a separate
approval; the composite design does not change.

### Speed

Changing a size rebuilds only the children whose role reads it: teeth for module, the keyway for the bore. The teeth
are built directly, with no cut per tooth. A drag of a handle must stay interactive; a test counts the work a size
change does (rows rebuilt, cuts made), never the time.

## Other programs

| | Hole | Gear |
|---|---|---|
| another app | a Hole feature: simple, counterbore, countersink; blind, up to next, up to entity, through all; tip angle 118°, 135°, flat or typed; positions from sketch points; cannot be opened into plain features | none built in; community scripts |
| another app | Hole Wizard: standards and threads; depth to shoulder or to tip; positions in a sketch; can be dissolved only by rebuilding by hand | Toolbox parts, standard sizes, not editable as features |
| another app | a Hole feature: positions from edges or sketch points; drill point angle | an add-in script that writes plain features once and forgets its sizes |

None has a hole or a gear that is edited by its own sizes, can be opened to see the ordinary features it is made of,
and can be released into them without loss.

## What needs the reference approval

Decided, 2026-11-25:

1. A complex element stores its type and that type's sizes; the plain composite element stays as it is.
2. Hole and Gear are the first types. Any later type (sprocket, pulley, thread, slot) is approved one by one.
3. Any composite element applies as a cut, an intersection or an add.
4. A chamfer stores two distances; an angle is only a way of typing them.
5. Dropping a complex element to a plain composite is instant.

6. The command that drops one to a plain composite is Convert to composite element.
7. A Gear and a Hole each show in the hierarchy as one unit of its type, with its own sizes, metadata, inspector and
   tool. Its components stay primitive elements inside the composite it extends.

Nothing is left open.

These replace two earlier recommendations in [decisions.md](../decisions.md): a hole as a tool that makes plain cuts
with nothing kept, and a gear as a shape of a solid.

## Order of building

Backlog COMP-01 to COMP-11: a composite that cuts, chamfers of two distances, the complex element layer, the shared offset
control, then Hole, then Gear for the five types the kernel has, then hubs and holes in hubs, bevel and worm.
