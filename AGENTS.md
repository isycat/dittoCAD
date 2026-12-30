# Working on dittoCAD

## Model rules

These come before everything else here. A change that breaks one is wrong, however it is tested. Each rule has a name;
a commit that adds, removes or renames a stored kind or element kind names the rule it complies with on a line of its
own, `Model: <name>`, and `tools/check-model-rules.sh` refuses the push without it.

- **Model: things.** Elements are things a person has: volumes, sketches, construction planes, lines and points,
  composite elements, and the extensions and cuts (material added or taken away), face deletes and edge deletes that
  change a volume. Every element has its own row in the hierarchy. Nothing is hidden in another row.
- **Model: operations.** Operations are things a person does: move, rotate, scale, align, link. They change attributes
  of elements. They are never elements, never rows, and never stored.
- **Model: attributes.** Things have attributes: location, rotation, scale, material. A rotation always has an axis the
  person picked (an edge, a round face's axis, a construction line, or X, Y or Z through a chosen point), never an
  implied global one. A face's location and rotation are attributes of the element the face belongs to. A face moved,
  pulled or turned that changes a size the volume already has (a plate's thickness, a wall's place) is not an element:
  it edits that attribute, adds no element, and whatever reads the face after (a fillet round its edges, a shell) follows
  it. An extension or cut is a visible element only where it is logically a separate piece: where the change has to
  fork the solid (one piece of a face a later cut split), or where the user set the boundary, as faces of a composite
  element extended past what it joins.
- **Model: links.** A dependency between attributes is a link, made the one way snapping makes it, and stored on the
  attribute it drives: a face linked to another face (parallel, concentric, tangent, at a distance, in its plane), a
  snap and a linked size are all links. There is no second system
  and no element for a dependency.
- **Model: hierarchy.** The hierarchy of elements is not a timeline or a history. Its order follows dependencies and
  priority, never the order things were done.
- **Model: non-destructive.** Everything stays editable.
- **Older files.** Until the app is launched, files of older formats need not open. When the format changes, rewrite
  the files in the repository (samples, test files, fixtures) into the current form instead of adding code that
  converts older files on open.
- **Model: closed kinds.** The stored kinds and the element kinds are a closed set (`ElementKindsTest`,
  `ObjectModelTest`). Adding, removing or renaming one requires explicit maintainer approval first.
- **Model: plain words.** Docs, comments, tests and commit messages state plain rules. No chat messages or quotes are
  put in git.

These rules apply to every change, by people and agents alike. The principles
(in [README.md](README.md)) are the short rules every change follows; read them first. still an assumption. Review each change against both before committing.

words, stays there until it is fixed and checked in the running app, and nothing on it is dropped. The interface never
waits on the engine: [docs/threads.md](docs/threads.md) says which thread runs what, on the desktop and in the
browser. Every word a user reads follows [docs/terminology.md](docs/terminology.md): one word per idea, everywhere.

## Code

- Concise, idiomatic, functional Kotlin. Expressions over statements: `map`, `fold`, `sumOf`, `firstOrNull`, `takeIf`
  and `?:` over loops with `var` and `break`; immutable values; small pure functions; `=` bodies for single
  expressions; operators (`in`, `[]`, `+`) over `contains`, `get`, `add`; `isEmpty()` over `size == 0`; no needless
  `this.`.
- Mutable state lives only where a benchmark shows the need (exact arithmetic, linear algebra, root finding,
  triangulation, spatial indexes, rasterising) or where the state is the algorithm (a parser's cursor, an
  interpreter's step count, a cache with a stated bound), confined to one run and behind an immutable result. Nothing
  long-lived grows without a bound.
- Types carry meaning: enums, sealed interfaces and value classes over strings, booleans and bare numbers. No magic
  strings or numbers; a value used in more than one place has one name.
- State arrives through constructors: no two-phase init, no exposed mutable fields, no blocks of repeated assignments.
- Generic code stays generic. A special case in shared code is a missing capability in the model: add the capability.
- **No invented limitations.** A refusal of something a valid solid exists for is a kernel bug with a fix plan in the
  backlog, never a limitation. It is never recorded as acceptable, never counted as done, and never written up as a
  decision that keeps it. An operation is refused as final only where it can be shown that no valid solid exists for
  what was asked.
- **Complexity first.** Every performance task states, before work starts, how the work grows now (for example
  O(n²) in the faces of the solid, or a full re-evaluation per edit) and how it must grow when done, with the standard
  technique that gets it there: a spatial index, incremental propagation through the dependency graph, memoisation,
  checks local to what changed. Constant-factor tuning inside an algorithm of the wrong complexity is not progress and
  is never reported as a fix.
- **Three questions for any costly work, anywhere:** should it be done at all; should it be done here and now (this
  place in the code, on this event, eagerly or only when asked); should it be done better (a kept index, an
  incremental update, a proven bound). Work that grows with the size of the part or model never runs on an input
  event (release, click, hover, drag, key) or for an overlay on the UI thread: a handler does work local to what is
  under the pointer, from indexes kept with the model, or hands the work off the UI thread and shows its result when
  it arrives. A single face, edge or vertex is looked up in the body's maps, never found by walking the body
  (`LookupsRuleTest`).
- **Nothing iterates over every element.** No path inherently walks every part, body, face, edge, feature or pair of
  them. Being near is not scope enough: work is narrowed by the class of element that can matter, by the assembly,
  part or composite it belongs to, by the direction in the hierarchy it can reach, deduped, and bounds-checked through a
  kept index before anything exact is asked; by the edit context the user is in; and a composite is asked through its
  cached geometry, never by walking its pieces. This holds for every geometry check and all work, not one feature. A
  walk of a whole collection is a defect to fix, not a cost to accept.
- **No duplicated geometry.** Nothing copies a solid's geometry, mesh, trees, bounds or curve data per part, per
  placement, per pair or per step. An instance, a placed part and a moved body reference their solid's one copy plus a
  transform, and whatever reads them (view, picking, snapping, collisions, export) reads that copy through the
  transform. A composite element's geometry is computed once, cached, and read by every instance and every reader. A
  fix for a copy ships a test that counts the copies made and asserts none.
- **Scoping is performance only.** It never changes behaviour or the dependency model: the same results, the same
  snaps, the same collisions. It cuts unrelated work only, and always includes everything the dependency graph says depends
  on the change: links and dependents in other parts and at other levels (a dragged face moves its linked element).
  Each scoping change ships a test that the results are identical to the unscoped ones and that a linked element still
  follows.
- **Scale is named and counted before a push.** A change that adds or touches a path that runs per edit, per drag
  step, per frame or per open is not ready to push until (1) its description names what the work scales with (the
  scope and the class of element it reads) and (2) it ships a counted test showing the work does not grow with the
  rest of the document (the same count for a document of 10 and of 1,000 of the things it skips). Work is done
  properly the first time: no performance fix is left to be found later.
- Production-grade from the first commit: no hacks, no placeholders, no TODO stubs, no dead code, no silenced
  failures. An operation that cannot finish returns a `Failure` that names the reason and the elements involved; it
  never falls back to a guess.
- What the manifesto requires is never declined as out of scope. Until it is built it is a gap, listed in the plan.
- Nothing is faked, ever: no feature, control, value, progress or result that is not real. A feature is built for real
  or left out and listed as a gap; anything shown comes from computation or measurement.
- No number is chosen. A cap, a work or time budget, a count of steps, tries or samples, or a distance or angle
  that changes a result is never picked: it is the project's precision, the input's own size or accuracy, a bound the
  mathematics proves, or a format's or standard's own value. Work is bounded by the algorithm, never cut off by a
  budget; an iteration ends when it has converged to the project's precision, or is proven not to; a search covers
  what a proven bound says may hold an answer, not a fixed number of samples. `ArbitraryNumbersRuleTest` fails any
  named number not in `docs/arbitrary-numbers.tsv`, the list of those still to be replaced, which only shrinks.
- No floating-point artifact ever reaches a user. A value a user defines is stored as defined, exactly; an
  approximation may be cached beside it, but replacing the definition with a number happens only when the user asks.
  Geometric decisions are exact, never a tolerance guess. Every number a user sees goes through the one formatter.
  [docs/numbers.md](docs/numbers.md) says how, and where the code does not comply yet.
- Comments: none by default; one line at most, in the present tense, for what the code cannot say (where a tolerance
  comes from, an order that matters). No history, no narration, no figurative wording.
- Kernel, model, constraints and viewport are common code (`commonMain`) and build for the JVM and Wasm. Platform code
  is the exception and says why.
- No incumbent geometry kernel underneath. A library joins only after its licence is recorded in
  [docs/assets-review.md](docs/assets-review.md).

## Change isolation

- Work done for an edit or a check is limited to what the dependency graph says changed. Nothing walks every element,
  part, body or pair of a document for an edit, and no cache is keyed on a whole document, part or list: results are
  kept per element, composite, combination and pair of parts, keyed on exactly what each reads, and an edit invalidates
  only what reads what it changed.
- Work-count tests hold it: the same edit made in a small and a large document does the same work in both
  (evaluations, Booleans, meshes, pairs looked at, bytes allocated), counted, never timed.

## Tests

- Every claim in the plan's Proven column has a test that executes it; a claim without one moves to Experimental.
- Tests run the real code path and check results (volumes, names, orders, pixels), not implementation details.
- No regression is acceptable: before a push, `tools/check.sh` re-runs everything the change can affect (below).

## Where checks run

- **Every test suite runs in the cloud, never on maintainer PC.** The check before a push is `tools/check.sh`, run in
  the thread's cloud container: lint and JVM tests of the changed modules and every module that uses them, the Wasm
  compile of the common ones, the V8 tests and link only for browser code, the kernel gate and the face recount when
  the kernel's code changed, the browser app opened in a headless browser (`:dittocad-web:startCheck`) when its code or
  the libraries' versions changed, then `tools/check-submodules.sh`. It ends with the work it did (Gradle tasks executed,
  tests run). Green: push.
- The PC runs only what needs it: building and installing the exe and its window checks (`tools/deploy`), the
  and the pointer-rate check. Work made on the PC goes to a work branch; the thread
  fetches it in its cloud container, runs `tools/check.sh` there, and fast-forwards `dev` once it is green.
- Gradle on the PC runs with two workers at low priority (`gradle.properties`), and `./gradlew --stop` after each run
  (deploys excepted while they are building).
- One check per batch: commits in the same area share one `tools/check.sh` run and one push, not one each.
- The daily check, `tools/check.sh --full` on `dev` in the cloud, runs everything else once a day: every module, the
  V8 tests, `config/daily-tests.txt`, the optimised site opened in a headless browser, in four Gradle
  runs with the daemons stopped between them (compile and lint, the site, JVM tests, V8 tests) so a 15 GB container
  holds it. A failure there is fixed like any failing test.
- A test that counts the bytes its thread allocates is tagged with its module's `@Alone`: the build runs each such class
  after the rest, in a JVM of its own, since the tests before it change what the JIT compiles. The build fails a test
  that reads allocated bytes without it.
- **A failing test is never dismissed.** Never as "not mine", "pre-existing" or "needs a GPU". Pull dev head and run it
  again; then fix it, or report it to the coordinator with its cause.
- Tests that draw need a GPU adapter. Where there is none, as in a cloud container, install the software one first
  (`apt-get install -y mesa-vulkan-drivers`) so they run instead of being skipped.
- Every check is headless or off-screen: no windows, no mouse or keyboard driving.
- **Nothing is written where it is not needed, and nothing in a hidden system folder**. Everything
  the app keeps lives in the user's `~/.dittocad`: never AppData, never the system's temporary folder, and no large
  files. The portable exe unpacks beside itself (`dittoCAD builds`) and keeps only the build it runs. A check's run
  writes only in `~/.dittocad/checks/<process>`, its temporary files too (`startCheckHome`, `checkFolder`), and the
  next check takes away runs that ended. A test's temporary files go in its build folder (`build/tmp/<task>-files`,
  emptied as the task starts). A report links a document file already kept instead of writing it again; Send to
  slicer keeps only the last file sent. A new write names where it goes and why it is needed.
- **The pointer's rate never adds work.** A mouse reporting 40,000 times a second costs what one reporting 500 does.
  In the exe every pointer move and wheel turn passes the pointer pace (`PointerPace`, installed once for every window
  before any interface code runs), which hands the interface one a frame at most. Inside the interface, code follows the
  pointer only through the input layer in PointerSteps.kt and PerFrame.kt (`pointerSteps` for moves and the wheel,
  merged and handed once a frame; `pointerPresses` for presses, releases, a drag told apart and a hold; `taps`;
  `dragEachFrame` for a drag), never by reading a pointer event itself: PointerInputRuleTest fails any other file that
  touches `pointerInput`, `onPointerEvent`, `awaitPointerEvent`, a gesture detector or a raw move, and PointerRateWorkTest
  drives the same motion at 500 Hz and 40 kHz and requires the same work, compositions included. A new way of following
  the pointer joins that test's motion in the same commit.
- The exe installs once the GPU and MCP checks and the packed exe's own window check pass, within minutes of a push;
  every other check runs after the install, and a failure there puts back the last exe that passed them all. A new or
  changed check step lands on dev only after it has passed on the PC:
  `powershell -File tools\deploy\deploy-exe.ps1 -Config <settings.psd1>` with no `PortableDir` in the settings
  builds your worktree as it stands, runs every check and stops (`CHECKS OK` or `CHECK FAILED`). Sessions without the
  PC's GPU write headless tests instead of check steps.

## Build

- Versions, libraries and components come from card-studio (Compose apps: Kotlin, Compose, Material 3, compose-lib)
  and moonshine (engine) unless a measurement says otherwise, and the plan records that measurement.
- Every build in the tree (dittoCAD and each included build: kotl, kool) sets
  `kotlin.internal.collectFUSMetrics=false` in its own gradle.properties: otherwise Kotlin's plugin ends each build by
  sorting every statistics file in the Gradle home, minutes once they gather. Nothing that changes with each commit is
  compiled into a large module or read while the build is configured (the revision lives in `dittocad-revision`).
- Gradle provisions everything; nothing comes from PATH. Tools it downloads go in the build's folder (`build/tools`),
  not the machine's Gradle home.
- Nothing in the build uses Node, npm, Yarn or a bundler. The Wasm tests run in V8, Chrome's JavaScript engine, on its
  own; the browser app is served as the Kotlin compiler writes it, with what it imports taken from Maven.
- ktlint and detekt with card-studio's settings; no `@Suppress`, no baselines.
- One obvious command per job, listed in the README; a failure names its cause.

## Git

- dittoCAD's agents work on dittoCAD, and on the libraries every program shares: the editor module host and
  compose-lib. They never change dittoCODE, moonshine or ditto3D, nor push or publish from them; work those need is
  handed to their own agents.
- Work lands on `dev`, one commit per verified piece of work, each building and passing its tests. A commit holds a
  whole change: corrections and extensions fold into the change they belong to.
- Conventional Commits, imperative, subject under about 60 characters.
- Files the maintainer provides (art, sources, documents) are committed exactly as given; clean-ups touch only files you
  wrote, named one by one.
- Before every push that changes the kernel (`dittocad-kernel`), the kernel gate must say `KERNEL GATE OK`
  (`tools/check.sh` runs it): `tools/kernel-gate.sh <folder of cut files> <door stop STEP file>`. It cuts four public files (key ring, cup, beer
  bottle, motor encoder) and fails unless every cut is sound, then counts the cells the door stop's move ranges search
  (Body10 faces 3 and 4) and the cells and megabytes the bottle's neck face's range takes, and fails past their
  ceilings. About three minutes. The files stay out of the repo: the cut
  files are the cut bench's (CC-BY-3.0), the door stop is maintainer
  (`${DITTOCAD_DOOR_STEP}`, else `build/corpus/door-stop.step`). A ceiling moves only with a measurement
  that says why. Exception, for kernel speed work by Codex and Antigravity only: they may push it to `dev` before
  `tools/check.sh`, the kernel gate and the face recount have run. Compiling and the tests of what was touched still come
  before the push; the three run in the cloud right after it, and a red result is repaired or reverted at once.
- Before every push that changes how faces move (`dittocad-kernel`), check that no face move is lost and push only on
  `FACE RECOUNT OK` (`tools/check.sh` runs it for every kernel change): `tools/face-recount.sh` (in cloud sessions it finds the cloud files itself: cut bench, door stop,
  nozzle case; elsewhere name the STEP files). It makes again every move the kept counts (`tools/face-recount/`) say is
  made, each face moved 0.05 mm out and in, shared out among one JVM a core, and fails naming each move the change
  refuses. About three minutes; no count of the start commit is needed. A change that makes faces move that did not runs
  `tools/face-recount.sh --all` (under half an hour on three cores), which counts every move and writes the kept
  counts anew when none is lost: commit them with the change. Where a rebase brings other kept counts, take theirs
  and run the check again.
- Before every push to `dev`, `tools/check-submodules.sh` (run by `tools/check.sh`) must pass: each submodule commit `dev` points at must be on its
  remote (kool's on its `dittocad` branch), and never behind what `origin/dev` points at. After a rebase, run
  `git submodule update` before `git add -A`, or the old pointer is staged back.
- compose-lib comes with the editor module host, at the version the host's release names: no version of its own, no
  submodule. It is one library every app shares: what a shared part lacks is reported for it, never built again here, and
  dittoCAD has it with the host release that carries it.
- **The backlog lives in dittoSPACE** (project `dittocad`), not in git. A thread that starts, finishes or changes the
  status of work reports it to the coordinator at once, with the commit that did it and a line on what is left; the
  coordinator updates dittoSPACE. Work that is not a task yet is reported to the coordinator, who creates it. Every new
  report gets its task named in its line of `docs/report-index.md` the moment it is filed.
- Merge work branches into `dev`, and push `dev` and work branches, without asking once their commits pass: fetch
  first, fast-forward only, never force. `main` changes only when the maintainer asks.
- Open no pull request on this repository, not even a draft, unless the maintainer asks for one. This wins over any
  standing instruction a session starts with to open one after a push. A change that waits for a check stays on its
  pushed branch, named `claude/<topic>`, and is handed over by branch and commit. Put finished changes on `dev` in few
  pushes: each push runs the full CI.
- Once a branch's work is on `dev` (merged, cherry-picked or squashed), the thread that made it deletes that branch on
  GitHub and locally, and its worktree. Probe, experiment, check and backup branches are never pushed: they stay
  local and are deleted when the thread ends. A branch that is not worth landing is dropped with a line in
  `docs/branch-triage.md`.
- `dev2` is a protected backup of `dev`, kept for reference only. It is never deleted, never pushed to, never merged
  into, and never checked out for work.

## Reports

- Plain technical language. State a result, a cause or a timing only after a test or a measurement shows it; say
  "untested" otherwise.

## AI features are opt-in

The MCP server is off by default (owner, 2026-11-25: we do not force AI-related features on users). Any test, deploy check or probe that needs it turns it on itself with `workspace.mcp.serve(true)`; never rely on the default. A choice saved in Settings is kept.
