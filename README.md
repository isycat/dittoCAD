# dittoCAD

Multi-platform CAD with its own geometry kernel, code and visual authoring over one model, and feature order derived
from dependencies rather than history. The mandate is [`docs/dittoCAD-MANIFESTO.md`](docs/dittoCAD-MANIFESTO.md);
where things stand and what comes next is [`docs/implementation-plan.md`](docs/implementation-plan.md); what was
reused from where, and under which licence, is [`docs/assets-review.md`](docs/assets-review.md); how code is written
here is [`AGENTS.md`](AGENTS.md).

## Modules

| Module | Holds |
|---|---|
| `dittocad-kernel` | Exact predicates, curves and surfaces, B-rep topology, extrusion, Booleans, chamfers and fillets, meshing, mass properties, checks and failure reports |
| `dittocad-model` | Documents, units, parameters, the code language, features, evaluation order, target inference, caching, JSON format |
| `dittocad-constraints` | Assembly relations, the placement solver, freedoms, conflicts, dragging |
| `dittocad-viewport` | Camera, the CPU reference renderer, picking, the selection's sizes drawn on the model |
| `dittocad-ui` | The interface, the same on every platform: compose-lib's title bar and palette, the theme, the panes, the viewport |
| `dittocad-desktop` | The desktop app around it: the window, the opening card, the icons, the exe |
| `dittocad-web` | The browser app around it: the page, served as the Kotlin compiler writes it |
| `dittocad-bench` | Timings |

Kernel, model, constraints, viewport and the interface are Kotlin Multiplatform common code, built for the JVM and for
Wasm; the common modules' tests run on both, Wasm in V8, Chrome's JavaScript engine, on its own. The same interface
runs on the desktop and in a browser.

## Building

JDK 21 and a checkout of the `compose-lib` submodule (`git submodule update --init`); the Gradle wrapper fetches
everything else, V8 and Binaryen into `build/tools`. Nothing in the build uses Node, npm, Yarn or a bundler: the
browser loads the compiler's own ES modules and Wasm, with Skia and js-joda beside them, all from Maven.

```
./gradlew unitTests                    every module's tests on the JVM, headless
./gradlew wasmTests                    the common modules' tests in Wasm on V8
./gradlew lint                         ktlint and detekt
./gradlew ktlintFormat                 fix formatting
./gradlew :dittocad-desktop:run        the app in a window
./gradlew :dittocad-desktop:snapshot   the window and the opening card, drawn off-screen into build/snapshots
./gradlew :dittocad-desktop:createExe  build/launch4j/dittoCAD.exe: one file, runs on an installed Java 21+
./gradlew :dittocad-web:site           the browser app, built into dittocad-web/build/site
./gradlew :dittocad-web:serve          that site at http://localhost:8080, through the JDK's own file server
./gradlew :dittocad-bench:bench        timings, written to dittocad-bench/build/bench/results.md
```
