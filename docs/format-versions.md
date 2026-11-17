# Document format versions: who has which

Several threads change the document format at once. Each change takes the version reserved for it here, so no two
branches take the same number and nobody renumbers at merge time. `Document.VERSION` and its comment list what each
version added once it has landed; this table lists what is reserved before it lands.

To take a number, add a row here on dev first, then build against it. When yours lands, mark it landed. A version
that lands out of order is fine: a reader accepts every version up to the newest, and each version only adds.

| Version | Reserved for | Thread | State |
|---|---|---|---|
| 23 | Mirrors | Kernel | landed (1e71ad3) |
| 24 | Patterns along a path | Kotlin scripts | landed (taken before this table was read; placements moved to 29) |
| 25 | Construction curves in a sketch, kept out of regions (report 224) | Sketch | landed |
| 26 | Add in place of join, the old name still read; an add that meets nothing makes its volume (reports 217, 227) | Kotlin scripts | landed |
| 27 | Sketches within sketches, placed in their parent; links that follow what they were made from, and what a cut link froze (reports 220, 221, 223) | Kernel | landed (80719f5) |
| 28 | Where each size on a volume was dragged to (report 196) | Dimensions | landed |
| 29 | Placements: an origin on code volumes; a placement on elements and parts that the move handle sets (reports 180, 185, 208) | Handles | landed |
| 30 | Cuts by a plane or a face (report 230), moved from 26 so 217 and 227 land first; the plane a cut names became any plane reference the same day, the first shape still read | Kotlin scripts | landed |
| 31 | Construction points (report 232) | View cube | landed |
| 32 | An element's priority, ordering it among the features and elements beside it as a feature's does (reports 208, 209) | UI/UX | landed |
| 33 | Shells and drafts of bodies (K6) | Kernel | landed |
| 34 | Patterns and mirrors of a whole body as the other features leave it, not only what one feature made (plan §14, items 16 and 17) | Kotlin scripts | landed |
| 35 | Construction planes on a face, linked to it and moved off it by a distance (report 27; the face cut of 230 shows one) | Kernel | landed |
| 36 | Cutting planes: a property of any plane, its Keep (behind, both, in front) and how pieces are grouped; derived pieces forked after their sources with edits of their own, a face pulled alone (reports 245-250, 258) | Cutting plane and derived volumes | landed |
| 37 | Imported solids: a feature holding a STEP file's text as given, its solids made bodies with their face names (report 259) | STEP | landed |
| 38 | Where each measured size of a sketch, one no dimension holds, was dragged to (report 252) | Sketch | landed |
| 39 | Pieces apart: any feature whose volume comes apart into disconnected pieces leaves each as a derived volume of its own (report 255) | Cutting plane and derived volumes | landed |
| 40 | Sweeps: a sketch's regions carried along a path of another sketch's curves, square to it (K5) | Kernel | landed |
| 41 | Script types renamed: the cubic measure `Volume` is `VolumeMeasure`, and `volume(...)` gives a `Volume` (was `DeclaredVolume`); older scripts are read with the old names rewritten (report 277) | Sizes and see-through | landed |
| 42 | Links made by snapping: the handle snapped and the place on the model it keeps reaching (report 289) | Snapping links | landed |
| 43 | Blends of faces and whole volumes: every edge round each face, every edge of each volume, kept as the face and the volume so the edges follow them (report 287) | Sketch | landed |
| 44 | Imports one solid per feature: each solid of a STEP file its own imported feature holding just that solid, placed where the file puts it and movable, in a composite named after the file (report 301) | STEP | landed |
| 45 | Colours: a feature's own colour for the volumes it makes and colours of its faces by name, read from STEP styles and written back (report 304) | STEP | landed |
| 46 | Display precision per document: the places lengths and angles are shown to, at least the micrometre and the thousandth of a degree (report 317) | Sizes and see-through | not used: landed as 50 |
| 47 | One script type for volumes: what `box(...)`, a Boolean and a declared volume give is a `Volume`; scripts that wrote `Solid` are read with it rewritten (report 277) | Sizes and see-through | not used: landed as 49, after 48 |
| 48 | A sweep's portion: how much of its path's length a sweep is carried along, 1 the whole of it (report 275) | Kernel | landed |
| 49 | One script type for volumes: what `box(...)`, a Boolean and a declared volume give is a `Volume`; scripts that wrote `Solid` are read with it rewritten (report 277; reserved as 47, which 48 overtook) | Sizes and see-through | landed |
| 50 | Display places per document: how many places after the point its lengths and angles show, 3 (the micrometre) to 6 (report 317; reserved as 46) | Sizes and see-through | landed |
| 51 | Sketch curves that use a model edge: a curve held where an edge of the model lies, seen square to the sketch, following it as the model changes until unlinked (report 352) | Sketch outlines and offset | landed |
| 52 | Code features read faces: a code feature's `inputs` bind the faces its script declares with `val wall by face()` to links, read where its plane lies as `wall.x`, `wall.y`, `wall.z` | Check features are modular enough | landed |
| 53 | Equation curves in sketches: a curve a formula draws, y of x, x and y of t, or r of t, from its anchor, turned, its ends held where the formula puts them; a frozen outline's `curve` piece, a B-spline | Equation curve | reserved |
| 54 | Faces turned about an edge they share with another face (`turn-face`) | Relations | landed |
| 55 | Faces turned about any line: an edge, a round face's axis, a construction line, or X, Y or Z through a point; 54's turns read as about their shared edge | Relations | landed |
| 56 | Face constraints: a face held to another, parallel, at a distance or in its plane, re-solved each time the part is made (`face-constraint`) | Relations | landed |
| 57 | Face constraints on round faces: a round face held on another's axis (`concentric`), touching a flat or round face (`tangent`), or at a `radius` or `diameter` | Relations | landed |
| 58 | Joints between parts: two parts held by a face of each, mated, a distance apart, concentric, parallel or at an angle (`joints`), and where each part is placed (`places`) | Assemblies | landed |
| 59 | Joint stops: how far a face of one part may lie from a flat face of another (`slide-stops`), or how far two faces may turn apart (`turn-stops`), from `value` to `upTo`, kept as parts are dragged | Assemblies | landed |
| 60 | Joints `perpendicular`, `tangent` (a round face resting on a flat face) and `fixed` (two parts held as one, as they stand) | Assemblies | landed |
| 61 | Drawings: sheets of views of a part (base, projected, section and detail) and dimensions on them that name the model's edges, kept in the document and made from the live model | Drawings | landed |
| 62 | A joint end may be an origin instead of a face: the part's (`origin`) or an element's (`origin:E3`), its plane, Z axis or point as the joint holds it; two origins `fixed` lie as one, their axes running the same way | Assemblies | landed |
| 63 | Stops held at a size between them (`at`): a hinge set to an angle, a slider to a travel; without it they leave the parts free between them | Assemblies | landed |
| 64 | Where a drawing's dimension was dragged to: a distance's value slid along its line (`slide`), a radius or diameter's leader turned round its circle (`turn`) | Drawings | landed |
| 65 | A drawing's title block as the user fills it in (`titleBlock`): its number, revision, date, who drew and approved it, and the part's material, as ISO 7200 asks | Drawings | landed |
| 66 | Meshes: an imported mesh (STL, OBJ, PLY) kept in the document as given, the regions picked on it, and shapes fitted to them (plane, cylinder, sphere, cone) as references with their fit error | Meshes | reserved |
| 67 | Code features read sketches: a code feature's `sketches` bind the sketches its script declares with `val outline by sketch()` to sketch elements, and `extrude(outline, 10.mm)` turns their solved regions | Edit the same model in code and visually | landed |
| 68 | Faces deleted from a solid and the gap healed (`delete-faces`): a fillet gives back its sharp edge, a hole or pocket is filled, a small face closes where the faces round it meet; an edit of that solid in place | Make imported solids fully editable | landed |
| 69 | A blend follows the edges its edges run on into smoothly (`chain`), as a fillet picked on one edge of a rounded outline goes round it; blends saved before read as without | Make imported solids fully editable | landed |
| 70 | Materials: a feature's `material` for the volumes it makes and `faceMaterials` for its faces by name, each a base colour, how metallic and how rough, the colour it glows in and how much it hides what is behind; the `colour` and `faceColours` of 45 are read as materials of that base colour | Materials | landed |
| 71 | A composite element's Combine children (`joined`, on unless turned off): its volumes are added together wherever they meet; every element saved before, and an imported file's, keeps its volumes apart | Linked instances, patterns and composites | landed |
| 72 | Rectangular patterns: a pattern's row repeated in a second direction (`across`: axis, spacing, count) | Linked instances, patterns and composites | landed |
| 73 | Linked instances: an element's volumes placed again (`instance`), following every edit of it, and unlinked into a copy of the element of its own | Linked instances, patterns and composites | landed |
| 74 | Volumes moved whole (`move`): the `bodies` named rotated by `angle` about the line `about` names (an edge, a round face's axis, a construction line, or X, Y or Z through a point), then carried `by` three lengths; their faces keep their names; its handle stands at `pivot` | Move and rotate tools | landed |
| 75 | Construction lines on a round face's axis (`on-axis`: a cylinder, cone or torus, found by its link as a plane on a face is, placed among the features), and a line frozen along any direction where one is unlinked (`fixed-line`) | UX standards | landed |
| 76 | Circular patterns round a line the model gives (`about` on `around`): a round face's axis, a straight edge or a construction line, in place of X, Y or Z through a point | UX standards | landed |
| 77 | A sketch point held halfway along a line (`midpoint`: `point`, `line`), as a point placed on a line's middle is | Move and rotate tools: snapping | landed |
| 78 | Revolves about a line the model gives (`about` axis): a round face's axis, a straight edge or a construction line lying in the sketch's plane | UX standards | landed |
| 79 | Spheres (`sphere`: `radius` about `origin`, made, cut, added or intersected as `operation` says), as a script's `sphere(...)` is | Move and rotate tools: sphere and scale | landed |
| 80 | Selection groups (`groups`): for each part, the selections kept under 1 to 9, each with the name the user gave it, its picks by name (faces, edges and vertices by the faces they lie on, and features, elements, volumes and parts by id) | UX standards | landed |
| 81 | A move that scales (`scale` on `move`): the volumes grown by a factor about its `pivot`, the same every way, before it rotates and carries them; 1 where it is not written | Move and rotate tools: sphere and scale | landed |
| 82 | Placements (`placement` on a feature): where the volumes it makes stand, grown by `scale` about `pivot`, rotated by `angle` about the line `about` names, carried `by` three lengths; the move element (`move`) is gone, and a file before reads each into the placement of the features that made the volumes it moved | Move and rotate tools | landed |
| 83 | Sketch constraints between any two curves: touching for two circles or arcs (`rounds-touching`) and a line touching at its end (`at` on `tangent`), concentric circles or arcs (`concentric`), and a distance between a point, a line, a circle or an arc and another (`gap`) | Fix the touching sketch constraint | landed |
| 84 | Spheres are solids: a sphere is an `imported` solid with a `shape` (`sphere`: `radius`), about `origin`, made, cut, added or intersected as `operation` says; the `sphere` kind is gone, and a file before reads each into such a solid | UX standards: sphere is a solid | landed |
| 85 | An instance is an element linked to its source (`link`: `source`, `angles`), standing for all the source holds, where 73's was a feature of its own (`instance`), which a file of 73 to 81 opens as such an element | Linked instances, patterns and composites | landed |
| 86 | Assemblies (`assemblies`: `id`, `name`, `parent`, `link`) holding parts (`assembly` on a part) and other assemblies; a part linked to its source (`link`: `source`), made as it is made; an assembly linked to its source (`link`: `source`, `origin`, `x`, `y`), holding an instance of all the source holds | Support assemblies properly | landed |
| 87 | A pattern copy unlinked (`unlinked` on `pattern`): the places it no longer makes, each now a copy of its source of its own, placed where the copy stood | Linked instances, patterns and composites | landed |
| 88 | Held for features linked to their sources; they landed as 90, after 89 | Feature scoping | unused |
| 89 | Text in a sketch (`texts` on a sketch: `id`, `anchor`, `text`, `height`, `angle`, `note`): letters written from a point, whose outlines bound regions to sweep, or a note only written on the sketch | Fix sketching (report 509) | landed |
| 90 | A feature linked to its source (`link`: `source` on a feature): made as the source is in every value but the volumes it acts on, which are its own, standing where the source stands; an edit of any of them is made on all (report 451, Clone for each interaction) | Support assemblies, instances and tree | landed |
| 91 | An element locked (`locked` on an element): nothing it holds, however deep, nor where it stands, changes until it is unlocked (report 487) | Support assemblies, instances and tree | landed |
| 92 | A placement reflected in a plane (`mirror` on a placement: a plane, as a mirror names one), applied before its scale, turn and carry: what a mirror unlinked from what it reflected becomes | Support assemblies, instances and tree | landed |
| 93 | A turn about a line fixed where it lay (`fixed` on a turn's line: `origin`, `direction`, in millimetres from the part's origin): what a copy along a path unlinked is turned about to stand where the path put it | Support assemblies, instances and tree | landed |
| 94 | A construction point between places on the model (`between` datum: `ends`, corners or a point along an edge, as a snap names them): midway between them, following them as edits move them (report 532, Point at midpoint) | Support assemblies, instances and tree | landed |
| 95 | A ball joint (`ball` a joint holds): two balls' centres, or origins, at one place, free to turn every way about it. A cylindrical joint is `concentric` and a planar one `mate`, as they were | Support assemblies, instances and tree | landed |
| 96 | A part imported from another document (`from` on a part: `file`, `part`, `name`, and `values` its parameters are given here): made as that document makes it when last refreshed, kept linked to it (report 516) | Support assemblies, instances and tree | landed |
| 97 | A construction line through two places on the model, or a plane through three (`through` datum: `places`, corners or points along an edge, as a snap names them; `runs` for a line): following them as edits move them, where a line along an edge or a plane through corners was fixed by numbers | Build the priority-based feature list (stable references) | landed |
| 98 | Sketches drawn in space (`space` on a sketch: `points` with `x`, `y`, `z`; `lines`; `constraints`: `coincident`, `distance`, `length`, `along`, `parallel`, `perpendicular`, `angle`, `on`, `along-face`, `fixed`), held to the model's faces (flat, a cylinder's, a sphere's), straight edges and axes (`face`, `edge`, `axis`) | Fix sketching (3D sketches) | landed |
| 99 | Hinge and slider joints (`holds`: `hinge`, `slider`): two round faces, or origins' Z axes, on one axis, free only to turn about it or only to slide along it, kept between `value` and `upTo` where the two differ | Support assemblies, instances and tree | landed |
| 100 | Patterns in a sketch (`linearPattern`: `points`, `copies`, `value` the spacing, `along` a line or the sketch's X; `circularPattern`: `points`, `copies`, `centre`, `value` the angle between copies): each copy's points held a set step on from the points it copies, so a change to them, or to the step, moves every copy | Fix sketching | landed |
| 101 | A spline in a sketch (`spline`: `start`, `end`, `degree`, `knots`, `controls` each an x and a y, `weights` where rational): a curve of its own shape, taken from an edge of the model that is neither straight nor a circle square to the sketch (an imported solid's B-spline or ellipse, a circle seen aslant), held on it by `uses-edge`, with `half` the half of an edge that closes on itself | Fix sketching | landed |
| 102 | The piece of a spline's shape it runs along (`piece` on a `spline`: from and to, by the shape's own parameters), where the shape is an edge's or an offset's and the spline was trimmed, or an offset's copy cut where it meets the next at a corner: its ends held on the whole shape there, as what cut it holds them | Fix sketching | landed |
