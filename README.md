# dittoCAD

Multi-platform CAD with its own geometry kernel, code and visual authoring over one model, and feature order derived
from dependencies rather than history. The mandate is [`docs/dittoCAD-MANIFESTO.md`](docs/dittoCAD-MANIFESTO.md);
where things stand and what comes next is [`docs/implementation-plan.md`](docs/implementation-plan.md); what was
reused from where, and under which licence, is [`docs/assets-review.md`](docs/assets-review.md); how the kernel works,
and what it shares with other kernels and what it does not, is [`docs/kernel.md`](docs/kernel.md); how code is written
here is [`AGENTS.md`](AGENTS.md).

## Modules

| Module | Holds |
|---|---|
| `dittocad-numbers` | Exact numbers: big integers, rationals, exact reals (π and roots symbolic, the rest evaluated with a certified bound); the one formatter for every number a user sees, and its units |
| `dittocad-kernel` | Exact predicates, curves and surfaces, B-rep topology, extrusion, Booleans, chamfers and fillets, meshing, mass properties, checks and failure reports |
| `dittocad-code` | The boundary every script language builds against: units, exact literals, maths, the instructions solids are made by, declarations, controls |
| `dittocad-code-kotlin` | Kotlin scripts: the modelling API on kotl, the Kotlin interpreter, in the app on every platform |
| `dittocad-model` | Documents, parameters, features, evaluation order, target inference, caching, JSON format |
| `dittocad-drawing` | Drawings: views of a part made from it as evaluated (base, projected, section, detail) with hidden edges, dimensions that name its edges, the sheet laid out and written as PDF, DXF and SVG |
| `dittocad-constraints` | Assembly relations, the placement solver, freedoms, conflicts, dragging |
| `dittocad-viewport` | Camera, the CPU reference renderer, picking, the selection's sizes drawn on the model |
| `dittocad-render` | The model drawn on the GPU with kool (WebGPU, through wgpu on the desktop): faces, edges, sheets, the grid and hidden faces, meshes uploaded once per body, highlights as per-face state; read back into the window on the desktop |
| `dittocad-ui` | The interface, the same on every platform: compose-lib's title bar and palette, the theme, the panes, the viewport |
| `dittocad-desktop` | The desktop app around it: the window, the opening card, the icons, the exe |
| `dittocad-web` | The browser app around it: the page, served as the Kotlin compiler writes it |
| `dittocad-bench` | Timings |

Numbers, kernel, code, model, constraints, viewport and the interface are Kotlin Multiplatform common code, built for
the JVM and for Wasm, so Kotlin scripts run in the browser as on the desktop; the common modules' tests run on both,
Wasm in V8, Chrome's JavaScript engine, on its own. The same interface runs on the desktop and in a browser.

## Building

JDK 25 and checkouts of the `compose-lib`, `kotl` and `kool` submodules (`git submodule update --init`); the Gradle wrapper fetches
everything else, V8 and Binaryen into `build/tools`. Nothing in the build uses Node, npm, Yarn or a bundler: the
browser loads the compiler's own ES modules and Wasm, with Skia and js-joda beside them, all from Maven.

```
./gradlew unitTests                    every module's tests on the JVM, headless
./gradlew wasmTests                    the common modules' tests in Wasm on V8
./gradlew lint                         ktlint and detekt
./gradlew ktlintFormat                 fix formatting
./gradlew :dittocad-desktop:run        the app in a window
./gradlew :dittocad-desktop:snapshot   the window and the opening card, drawn off-screen into build/snapshots
./gradlew :dittocad-desktop:createExe  build/launch4j/dittoCAD.exe, with lib and the Java runtime it ships with beside it
./gradlew :dittocad-web:site           the browser app, built into dittocad-web/build/site
./gradlew :dittocad-web:serve          that site at http://localhost:8080, through the JDK's own file server
./gradlew :dittocad-bench:bench        timings, written to dittocad-bench/build/bench/results.md
./gradlew :dittocad-bench:stepDrawingBench -Pstep=<file>   the work of drawing a STEP file, counted, into build/bench/step-drawing.md
tools/kernel-gate.sh <cut files> <door stop>   before a kernel push: four public files cut sound, the door stop's move ranges counted
```

Fast rounds while working, with the Gradle daemon (not `--no-daemon`): the first build in a fresh daemon takes 15 to
50 s to start and configure; after that, configuration comes from its cache and lint and test workers stay warm.

```
./gradlew lint                                   every module, after a one-file change: about 3 to 7 s
./gradlew :dittocad-ui:ktlintCheck :dittocad-ui:detekt    one module's lint: about 2 to 5 s
./gradlew :dittocad-ui:jvmCheck                  one module's lint and JVM tests
powershell -File tools\check.ps1                 the modules this branch changed and those that use them
```

## Hosting

The browser app is hosted on Firebase Hosting, unlisted, through Hosting's own API: nothing is downloaded or installed
(no Firebase CLI, no Node). The one tool is the `gcloud` already on the machine and signed in (`gcloud auth login`), which
only hands the tasks an access token; its settings are never changed. Where it's deployed (the Google Cloud project and
the Hosting site) is kept out of git, in `hosting.local.properties` (`googleProject=`, `hostingSite=`).

```
./gradlew hostingSetup   adds Firebase and the Hosting site to the project (once)
./gradlew deployApp      builds the site for hosting (build/hosted) and deploys it
```

The page and the modules are asked about on every load; each .wasm is named by its content in the hosted copy and kept
by browsers for good. The page, its headers and robots.txt ask search engines to leave it be.
