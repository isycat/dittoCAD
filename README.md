# dittoCAD

Multi-platform CAD with its own geometry kernel, code and visual authoring over one model, and feature order derived
from dependencies rather than history. The mandate is [`docs/dittoCAD-MANIFESTO.md`](docs/dittoCAD-MANIFESTO.md);
where things stand and what comes next is [`docs/implementation-plan.md`](docs/implementation-plan.md); what was
reused from where, and under which licence, is [`docs/assets-review.md`](docs/assets-review.md).

## Modules

| Module | Holds |
|---|---|
| `dittocad-kernel` | Exact predicates, curves and surfaces, B-rep topology, extrusion, Booleans, chamfers and fillets, meshing, mass properties, checks and failure reports |
| `dittocad-model` | Documents, units, parameters, the code language, features, evaluation order, target inference, caching, JSON format |
| `dittocad-constraints` | Assembly relations, the placement solver, freedoms, conflicts, dragging |
| `dittocad-viewport` | Camera, the CPU reference renderer, picking, measurements beside the selection |
| `dittocad-app` | The Compose desktop app |
| `dittocad-bench` | Timings |

Kernel, model, constraints and viewport are Kotlin Multiplatform common code and build for the JVM and for the browser
(Wasm).

## Building

JDK 21; the Gradle wrapper fetches everything else.

```
./gradlew unitTests                      every module's tests, headless
./gradlew lint                           ktlint and detekt
./gradlew :dittocad-kernel:wasmJsNodeTest the kernel's tests in Wasm on Node
./gradlew :dittocad-app:run              the app in a window
./gradlew :dittocad-app:snapshot         the app's window content rendered off-screen to dittocad-app/build/snapshots
./gradlew :dittocad-bench:bench          timings, written to dittocad-bench/build/bench/results.md
```
