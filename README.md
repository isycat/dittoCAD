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
| `dittocad-viewport` | Camera, the CPU reference renderer, picking, measurements beside the selection |
| `dittocad-app` | The Compose desktop app, on compose-lib's tabbed title bar and Material 3 |
| `dittocad-bench` | Timings |

Kernel, model, constraints and viewport are Kotlin Multiplatform common code, built for the JVM and for Wasm; their
tests run on both, Wasm in V8, Chrome's JavaScript engine, on its own. Nothing runs in a browser yet.

## Building

JDK 21 and a checkout of the `compose-lib` submodule (`git submodule update --init`); the Gradle wrapper fetches
everything else, V8 into `build/tools`. Nothing in the build uses Node, npm or Yarn.

```
./gradlew unitTests                every module's tests on the JVM, headless
./gradlew wasmTests                the common modules' tests in Wasm on V8
./gradlew lint                     ktlint and detekt
./gradlew ktlintFormat             fix formatting
./gradlew :dittocad-app:run        the app in a window
./gradlew :dittocad-app:snapshot   the window content rendered off-screen to dittocad-app/build/snapshots/app.png
./gradlew :dittocad-bench:bench    timings, written to dittocad-bench/build/bench/results.md
```
