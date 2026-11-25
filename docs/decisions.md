# Decisions

Decisions taken on open questions while the owner was away, each a plain rule with its reason. The owner can overturn
any of them; each is built so that it can be undone. A decision here is not approval of a new element kind or stored
feature type: those are listed last as recommendations and wait for the owner.

## 2026-11-25

### Decided

| # | Question | Rule | Reason | Undone by |
|---|---|---|---|---|
| 1 | Hinge and slider limits (draft PR 3) | Limits and the held size of a hinge or slider count from where its parts stood when it was made one. The zero they count from is a size of the joint, shown in its inspector and editable as any size is, never a hidden number. PR 3 lands once the zero is shown so, rebased on dev with the next free format number. A joint without a zero counts as it did. | A round face's axis origin cannot be seen, so "0 to 10 mm" measured from it let a pin slide 5 mm. A shown, editable zero keeps the joint defined by its own sizes (Model: attributes) and hides nothing. | Clearing the zero: the joint counts from its ends' axes again. |
| 2 | A sweep's path along the part's edges (format 131) | Kept. | A path is a reference of the sweep, not a kind: sweep stays one of the 16. Formats 133 and 134 are built on it and files are written with it. | Nothing to undo. |
| 3 | MCP on or off when nothing has been chosen | Off (owner-confirmed 2026-11-25: AI-related features are not forced on users). One switch in Settings turns it on, kept under `mcp.server=on` in `~/.dittocad/preferences.properties`; a saved `off` is kept. On, it serves this computer alone. Tests, deploy checks and probes that need MCP turn it on themselves. | A program that lets other programs drive it should be asked for, not found running. Report 526 asked for off by default; report 676 can be read either way. | The default is one value. |
| 4 | Tiny gaps in the face-move audit | A gap at a new corner or edge passes where it is no larger than the gap the file itself has on the same curve it left untouched, and never above the loosest fit (1 µm). The audit counts these apart, as "within the file's accuracy". A gap on geometry the move made anew on both sides never passes this way. | A file's geometry is taken as given. A move cannot be asked to be tighter than the curve it has to end on. Counting them apart keeps the audit honest. | The audit rule is one check. |
| 5 | STEP: sub-assemblies | A file's sub-assemblies are kept as sub-assemblies, each placed where the file places it, in and out. Nothing is flattened. | It is what the file says. | Not stored anew. |
| 6 | STEP: materials | A material the file names (name, density) is read and shown as the part's material until one is chosen over it, and written back out. | A material is an attribute of a thing (Model: attributes). Dropping it loses what the file said. | Choosing a material over it. |
| 7 | STEP: layers | A file's layer names are kept with the things they are given to, shown read-only in the inspector and written back out unchanged. Layers are no rows, no elements and no way of showing or hiding. | Nothing a file says is lost, and no new thing is invented for it (Model: things). | Dropping the attribute loses only the names. |
| 8 | STEP: a part of several separate pieces | It is written as one product holding one solid a piece, under the part's name. It is never refused and never split into several products. | The part is one thing to its owner, and STEP allows several solids in one product. | Export only; nothing stored. |
| 9 | Opening: keeping the import check | The result of checking an imported solid, and the accuracy it was found to fit, are kept in the document beside that solid, with a hash of its geometry and the checker's version. They are read only where both match; otherwise the solid is checked again. A document without them opens to the same model. | Opening must not repeat seconds of work whose answer cannot have changed. It is a kept answer, never a definition (Model: non-destructive). | The kept answer can be dropped from any file with no loss. |
| 10 | Opening: edges 1 to 10 µm off their faces | A point found beside the last one is trusted where it lies within the solid's own accuracy as the file gives it; the whole-surface search runs only past that. A test over the bench files shows both give the same point, and counts the searches saved. | The fixed 1 µm limit sent a file's ordinary looseness to the slowest search, which then found the same point every time. The file's own accuracy is a measurement, not a guess. | The limit is one rule. |
| 11 | Cuts and bosses made by Convert | They follow the volume when it is moved or turned: each is linked to the volume it was converted from by the ordinary link, as one modelled by hand on that volume would be. Unlinking one makes it stay. | Before Convert the hole moved with the part. Convert must not change what a move does. The rule that a separate cutter stays put is for cutters a person made apart. No new kind, one link mechanism (Model: links). | Unlinking, cut by cut. |
| 12 | Bottle neck bead (faces 28, 29, 30, 35, 37, 38: knife edges) | These count as faces that do not move yet, not as sound refusals. A face that meets its neighbour in a knife edge is to move as any other: the neighbour runs on along its own surface and the edge is found again where they meet. Until built, the refusal says a knife edge is the cause and lights it. It is worked after the faces that fail for commoner causes. | A file's geometry is never invalid, and a refusal is never counted as a pass. Six faces of one file do not go before whole classes. | A matter of order only. |
| 13 | Clash search: answers that differ in the last digits | Allowed, all three: a nested rule for volumes and areas, one seed distance that does not depend on search order, and starting a nearest search from the parent patch's foot. Each lands alone, with every clash and refusal the same as before, volumes equal to 11 digits or more, and a test that repeated runs and any number of threads give identical answers. | A clash search of most of a minute is a failure. No decision changes, only digits far below any tolerance. The order-free seed removes a dependence on search order, which is a gain in itself. | Each is its own commit. |
| 14 | Ctrl+Z in a feature open for editing | It takes back one change at a time, each redoable. With no change left since the feature was opened, the next one closes it, as Escape does. | A person who drew ten lines in an open sketch wants the last one back, not all ten. With nothing left it agrees with every other tool, where Ctrl+Z cancels. | Key handling only. |
| 15 | Enter with several separate rows selected | It opens their settings together: the inspector shows what all of them have, each once, differing values as Mixed, with the first value box taking the keys. A change sets it on all of them in one undo step. Where they share nothing to type, focus goes to the inspector and nothing else happens. It never opens one of them alone and never answers with a message. | Enter edits what is picked, and every action works on several things by the one path the inspector already has. Opening one of several would be a guess. | Key handling only. |

Notes on what is not decided by the above:

- Decision 3 reverses what is built now (on unless turned off). It is the one decision here that goes against a report
  as last written, so it is first in line for the owner to confirm.
- Decisions 1, 7 and 9 each add a stored field (a joint's zero, a layer name, a kept check). None is an element kind or
  a feature type. Each still moves the format on by one and is listed in docs/format-versions.md when it lands.
- Decisions 5 to 8 are taken from the items' names; where a thread held a fuller wording of an item that differs, that
  wording goes back to the owner.

### Recommended, waiting for the owner

These add to or reuse the stored kinds, so only the owner's own approval settles them (Model: closed kinds). Nothing is
built on them until then.

| Question | Recommendation | Reason |
|---|---|---|
| Gears | A gear is a shape of a solid, beside the sphere: one row, one inspector for spur, helical, herringbone, internal and rack. The 16 kinds stay. | One thing a person points at and edits. The other ways need four rows a gear, or show a gear as code. |
| Loft | A sweep may take two or more profiles, and is called Loft where it does. No new kind. | A loft and a sweep are the same thing in the hierarchy: a swept volume. |
| Hole | A Hole tool that makes an ordinary extrusion cut or revolve cut. No new kind now. A hole kind is asked for later, only if drawings need thread and standard callouts. | Works today with what exists, and loses nothing a later kind could not take over. |
| Dissolve | Dissolving a face is deleting a face, on any volume, shown as one row. Edges and corners are a cut or an extension. No new kind unless those prove unable to hold it. | Both are already visible elements. |
| Construction | No new element kind. Each missing way of making a plane, line or point is a form of the existing construction element, and stores what it reads as ordinary links. | Construction is already one of the 16, and a way of making a thing is not a thing. |
