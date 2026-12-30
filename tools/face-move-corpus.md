# Face-move corpus

Face drags dittoCAD refused on real files, each with what reference kernels did with the same drag, and the drags it
made on the same files with what reference C made of them, kept as test data that runs headless and in minutes. One
YAML file per STEP file. Neither the corpora nor the STEP files are in the repository: `tools/face-move-corpus.sh` is
told where each is, or finds them under `${DITTOCAD_CORPUS_DIR:-build/corpus}`, the corpora in its `face-move-corpus`
folder. It fails where a file is missing.

| File | STEP file | Drags | Groups (representatives) |
|---|---|---|---|
| `wabeco.yaml` | Support Wabeco.STEP | 1,310 | 121 |
| `buggy.yaml` | RC nitro buggy.stp | 8,163 | 519 |
| `wabeco-made.yaml` | Support Wabeco.STEP | 3,128 | 29 |
| `buggy-made.yaml` | RC nitro buggy.stp | 5,969 | 35 |
| `wabeco-fillets.yaml` | Support Wabeco.STEP | 11,958 | 294 |
| `buggy-fillets.yaml` | RC nitro buggy.stp | 35,143 | 381 |

The `-made` files hold drags dittoCAD made when the comparison ran (`ours: made` throughout, no classes), grouped by
surface, direction and C's outcome. A drag there refused now fails the run, and the report counts flat faces whose volume
change is unlike C's, to be looked into: C carries the faces running smoothly into the moved one along with it, so a
difference is not by itself a fault.
A drag made whose solid's volume cannot be measured is listed (`UNMEASURED`), as a fault of the solid made.

Each drag is one face moved ±0.5 mm along its normal as the app drags a face (`FaceDrag` in `FaceDragSweep.kt`).
Instances of one part are counted once. A drag carries a face whole; reference A offsets it along its normal everywhere.
For a flat face the two are the same move; for a round face they are not (a hole carried sideways, against a hole made
wider), so A's result for a round face says only that A made or refused its own move, and volumes are compared for flat
faces alone.

The `-fillets` files hold fillets as reference kernels made them on the same files, each made again as the app does it
(`FilletOp`): a Fillet element put on one edge (`op: create`, the edge between `face` and `other`, radius `by`), the
Fillet element holding a face given radius `by` (`op: resize`), and a fillet's face deleted (`op: remove`). A
reference's faces and edges were matched to dittoCAD's names through a catalog of the file's faces and edges
(`FaceEdgeCatalog`), which also asks the kernel which faces hold a reference's point and which edge it lies on, so they
match however the two kernels split faces and edges. Where a reference saw no fillet to resize or delete, its outcome
says `fillet: false`. Volume changes are compared with the references' for every op, as both make the same change.

## Format

- `step`: the STEP file's name. `route`: how the drag is made (`drag`, the app's own).
- `references`: what each reference letter stands for. A is a commercial kernel's face offset; B, where present, an
  open-source kernel's; C, where present, another commercial kernel's offset faces, which carries the faces running
  smoothly into the one moved along with it, so its volumes are of another move and are not compared. Products are not
  named.
- `classes`: the refusal classes, the first clause of the refusal with its numbers and face letters made general.
- `groups`: refusal class, surface of the face, direction, and what reference A did. Drags alike in all four make a
  group; one of each group, the cheapest to open (fewest faces), is its representative (`rep: true`).
- `cases`: one line a drag: `part`, `face`, `op` and `other` where not a drag (see above), `surface` (of the face, or
  the edge's curve for `create`), `by` (millimetres along the outward normal), `ours` (the index
  of the class it was refused with, or `made`), `group`, `rep`, and per reference `made`, where made the `volume` and
  face count `faces` before and after, the face at its target (`target`, surface and area), and the faces the move
  added or changed (`added`) and removed or changed (`removed`), each `surface|area`, in the reference's coordinates;
  for C each also carries its centre, `surface|area|x,y,z`, in millimetres in the file's coordinates. A reference's
  face that ours holds as several pieces gives its outcome to each piece with `piece: true` and no volume, since it
  moved the whole face and the drag moves one piece.

## Running

```
tools/face-move-corpus.sh wabeco [STEP file]          # the representatives, minutes
tools/face-move-corpus.sh --all buggy [STEP file]     # every drag
tools/face-move-corpus.sh --write ...                 # also write drags made now as made
```

The report (`dittocad-bench/build/face-move-corpus/<run>/report.md`) counts per class the drags made now, those still
refused that a reference made (gaps), those still refused that no reference made, and those made whose volume change is
unlike reference A's beyond the faces' tolerance; a chamfer beside the face that dittoCAD keeps at its size while A
enlarges it is counted apart as the expected difference. A refusal is never a pass, whatever the references did: a
refusal no reference has is a gap, and one they share is still listed. The run fails (`FACE CORPUS FAILED`) on a drag
the corpus holds as made that is refused now, on a part or face the file no longer has, and on a run that came back
short. With `--write`, drags made now are written as made in the corpus where it is kept, so the refusals only shrink.

## The kernel loop: a change and a sample in seconds

While working on the kernel, in a cloud container, `tools/kernel-loop.sh` makes a sample of cases with each change
without building, packing or starting anything again: one JVM is kept running with the STEP files read and the corpora
parsed, Kotlin compiles only the files changed (incrementally, which it does for a multiplatform module only when let:
the script lets it), and the classes compiled again are put in place of the running ones. Each run evaluates with fresh
evaluators lent the files' solids, so a result never comes from an earlier run's cache.

```
tools/kernel-loop.sh start <folder of corpus yamls> <folder of STEP files>    # once: builds, starts the JVM
tools/kernel-loop.sh run <sample> <new out folder> [lanes] [limit ms]          # each change: compile, swap, run
tools/kernel-loop.sh stop
```

A sample lists `<corpus>#<case index>` in its first column, one case a line (the samples kernel threads draw from the
review bundle have that column). Results go to `<out folder>/l0/<corpus>/r1.tsv`, the runner's lines, which the
sample scorers read as they read a lane run. `KERNEL_LOOP_JAVA_ARGS` passes options to the JVM (`-Dbench.quality=1`
where the bench measures quality); `KERNEL_LOOP_GRADLE_ARGS` passes options to Gradle (a cloud container's init script).

Measured on a 4-core, 15 GB cloud container (dev 8a302ac, 996 drag and fillet cases of the RC buggy and Wabeco files,
quality measured): a one-line kernel change compiles in 1 to 3 s (31 s when Kotlin compiles the module whole); the files
are read once in 13 to 16 s; the 996 cases take 1 min 50 s to 2 min warm (8 min 11 s as four lanes of separate JVMs,
each reading its file again for each corpus); 40 cases about 8 s. What is left is the cases' own work. A change that
adds or removes a method or field cannot be put in place: the script starts the JVM again by itself (the files read
again, about 15 s). The JVM takes a 6 GB heap, so that it, Gradle's daemon and Kotlin's fit in 15 GB together.
`tools/check.sh` still compiles everything without the incremental shortcut before a push.

Two runs of the same sample on the same code agree case by case, refusal text and volumes included, apart from cases
that pass the time limit on one run and not the other (TEST-16): compare runs by their `OVER` lines apart. Kotlin's
daemon grows with every compile; when the loop's JVM is killed for memory, stop the daemon (`./gradlew --stop`) and
start the loop again.

## Where it comes from

The corpus is rebuilt from a comparison run's tables by an ingest kept with that data, outside the repository, as the
tables name the products. A rebuild keeps the format above. The generated families in
`dittocad-kernel/src/commonTest/.../FaceMoveFamilies.kt` cover the same classes on small solids with answers in closed
form; they run in the normal test run (`FaceMoveFamiliesTest`).
