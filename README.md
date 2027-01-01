<p align="center"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/title-dark.svg"><img alt="dittoCAD, alpha" src="docs/readme/title-light.svg" width="838"></picture></p>

<h3 align="center">State, not history. Iteration, not time travel.<br>Avoid destructive actions. Use accessible controls or define geometry in code.</h3>

<p align="center">
  <a href="https://github.com/isycat/dittoCAD/releases/latest"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/button-download-dark.svg"><img alt="Download" src="docs/readme/button-download-light.svg"></picture></a>
</p>

<p align="center"><a href="https://ditto.tools/">learn more about ditto.</a></p>

<p align="center"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/app-dark.webp"><img alt="A peg rack in dittoCAD, partly written in Kotlin, with its controls above the code" src="docs/readme/app-light.webp" width="838"></picture></p>

**The model is what it is now, not how it got there.** Most parametric CAD replays a history, so a change near its
start can break what comes after it. In dittoCAD, moving a part a hundred times leaves one part with one position. The order comes from
what depends on what, and only what your change reaches is rebuilt.

**Drawn and written parts are the same kind of thing.** They sit in one model, so you can sketch a plate, write its pegs in
Kotlin and cut through both. Drag a face of a written part and the number behind it in the script changes. Extrusions
and revolves can turn into code, and simple scripts back into drawn parts.

**The kernel is ours.** Most CAD is built on a kernel licensed from someone else. This one is written from scratch in
Kotlin, and the same code runs on the desktop and in the browser.

[How the kernel works](docs/kernel.md) · [How code is written here](AGENTS.md) · [AGPL-3.0](LICENSE)

## dittoCAD principles (*RFC 2119*)

### How dittoCAD?

- **Composition.** A model is built from elements that **MUST** combine, nest and come apart again. A composite **MUST** act as one thing in every respect, and splitting it **MUST NOT** lose what it was made of.
- **Current state; hierarchy, not history.** The hierarchy **MUST** list things that *exist*, never things that *happened*. There is no timeline. Evaluation order **MUST** come from dependencies, so you edit the model as it is now. **PRIORITY** **MAY** resolve genuine ambiguity, and nothing else.
- **Non-destructive.** Every action **MUST** be defined by parameters and links, and stay editable. Nothing **NEEDS** to be baked or flattened. Cuts, extensions and deletes **MUST** stay visible in the hierarchy. A user **MAY** bake anything if they're feeling crazy, and that is always their choice, never ours.
- **Iteration.** You **MUST** be able to change anything at any time, and everything that depends on it follows. Links **MUST** persist while they make sense. A link breaks only when it no longer makes sense, only with the user's confirmation, and only the part that has to break. No more starting over to keep the timeline clean, or sacrificing all best practices and disabling it.
- **Change isolation/impact minimization.** Maintaining a rigorous dependency graph allows us to limit every edit and every check to what it changed. What an edit does not reach **MUST** cost nothing: editing one element linked to four in a document of 100,000 costs what it would if the rest did not exist. Results of unchanged elements, composites, combinations and pairs **MUST** be reused, never worked out again. An iterative edit **MUST** be merged into the element it changes, never piled up as another row on a timeline.

  ![Confusion365™ piling one Move after another onto its timeline instead of merging them](docs/readme/timeline-piling-moves.gif)

- **Visual and code, one model.** The same element **MUST** be drivable by direct manipulation and by code at once. Neither **MAY** silently overwrite, flatten or duplicate the other.
- **Intuitive by default, fast for experts.** Tools **MUST** appear where you are working, on what you selected. The same thing **MUST** look and behave the same everywhere. There **MUST NOT** be selection-order rituals or workspace silos.
- **Customizable, accessible.** This is *your* software. We don't force the user to dig holes with spoons. Every keybinding **MUST** be rebindable, every command **MUST** be reachable from search, and anything a user does repeatedly **SHOULD** be something they can make faster their own way.
- **Instant.** A basic action **MUST NOT** make you wait. Slowness is a bug, never a trade-off we hide. Performance optimizations **SHOULD NOT** ever impact UX: no visible shortcuts, stale results or degraded interaction in exchange for speed.
- **Failures explain themselves.** When an action can't be done, the app **MUST** leave your model as it was, highlight the faces, edges or constraints involved in the viewport, and tell you in plain words what failed, which input caused it and what you can change to fix it. If the cause isn't known, it **MUST** say that instead of inventing one. It **MUST NOT** fail silently or produce broken geometry. Failures **MUST NEVER** be our fault, and we **NEVER** blame the user, only help them or get out of their way.  
- **Yours.** Your models, formats and data **MUST** stay yours. No lock-in.

### Why dittoCAD?
![alt text](docs/readme/cad-pile-2.png)\
***[All your favorite (and least favorite) CAD software uses the same two geometric kernels!](https://www.engineering.com/parasolid-d-cubed-and-siemens-the-heart-of-your-cad-software-belongs-to-another/)***\
*(That's the bit that does all the CAD parts of the... CAD software)*\
***[And one of them is dying out!](https://www.engineering.com/parasolid-d-cubed-and-siemens-the-heart-of-your-cad-software-belongs-to-another/)***

#### Bad for *building*
Professional CAD is outdated, **ineffective and unintuitive**, and it  **performs *abysmally*.** 
\
That includes Offshape™. Confusion365™ barely improves on SeldomWorks™, and its timeline is a failure of both UX and tech: it will ***always*** be **slow**, and it punishes **iterative** work. Do a subtractive extrusion and the cutting volume can never fully be treated the same again, without "going back in time" and hoping your changes don't render a face unrecognizable to a timeline engine that is somehow simultaneously oversimplistic and **bloated**, and that is the *best* case: a tracked feature. Missing data from **destructive actions** is a big part of why going from CAD to CAM is so painful and it just doesn't need to be so hard. Fillets like to break when you touch a neighbouring face **without a good or valid explanation.** Selecting something often leaves you with **zero tools or information in the viewport**, and ***"1x FACE / AREA: 1234mmHAT2"*** in tiny text in the bottom right. **Consistency** across terminology, controls and information is just terrible everywhere.

#### Bad for the *soul*
The business model of all of these companies is predatory and unethical (*and should probably just be illegal?*). The free alternatives are just not good enough to count as real alternatives, and the reasonably priced alternatives just don't exist. We are here to *improve everything* and replace lazy, bloated, greedy corporations camping the space collecting their unearned lordly tax while delivering absolutely f***all.\
![slug!](docs/readme/slug2.webp)

#### Trying to bring some *good*
We may be trying something slightly different, but we are intensely focused on current and historical CAD community feedback, highly invested in intuitive UX, and, though we aim to make the software refreshingly pleasant for experienced CAD users, we don't cater to old CAD e*mac*s-esque zealotry.\
We just want to make things... ***better***. \
We aim to lower the skill floor drastically by pure means of improved UX, without lowering the ceiling, all on our own kernel.

Shout out to [SolidCraft](https://github.com/tangency-labs/solidcraft); that's [pretty neat](https://c.tenor.com/KKZKDez5wj8AAAAC/tenor.gif). We're on a different mission, though.

*(Names are for illustrative purposes and don't necessarily point the finger at specific companies or software.)

***Parasolid and ACIS geometric modeling kernels are hereby DEAD (to me)***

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
| `dittocad-revision` | The commit a build is made from, written for each build apart from the code that shows it, so a new commit compiles only this |
| `dittocad-strings` | Every word the interface shows, compiled from `dittocad-ui/src/fluent/strings`, apart from the interface so that each compiles without the other |
| `dittocad-ui` | The interface, the same on every platform: the shared ditto parts (compose-lib's, through the editor module host), the panes, the viewport |
| `dittocad-art` | The app's artwork (`branding/`) scaled into the icons the desktop and the site are packed with |
| `dittocad-desktop` | The desktop app around it: the window, the opening card, the exe |
| `dittocad-web` | The browser app around it: the page, served as the Kotlin compiler writes it |
| `dittocad-bench` | Timings |

Numbers, kernel, code, model, constraints, viewport and the interface are Kotlin Multiplatform common code, built for
the JVM and for Wasm, so Kotlin scripts run in the browser as on the desktop; the common modules' tests run on both,
Wasm in V8, Chrome's JavaScript engine, on its own. The same interface runs on the desktop and in a browser.

## Building

JDK 25, Rust's cargo (wgpu's native library is built from source with a small patch, `tools/wgpu-native`, once per
machine) and checkouts of `kotl`, `kool`, `dittoTRACE` and its kernel (`git submodule update --init --recursive`).
The Gradle wrapper fetches everything else and puts V8 and Binaryen in `build/tools`. The browser loads the
compiler's own ES modules and Wasm, with Skia and js-joda beside them, all from Maven. Nothing in the build uses Node,
npm, Yarn or a bundler.

```
./gradlew unitTests                    every module's tests on the JVM, headless
./gradlew wasmTests                    the common modules' tests in Wasm on V8
./gradlew lint                         ktlint and detekt
./gradlew ktlintFormat                 fix formatting
./gradlew :dittocad-desktop:run        the app in a window
./gradlew :dittocad-desktop:snapshot   the window and the opening card, drawn off-screen into build/snapshots
./gradlew :dittocad-desktop:createExe  build/launch4j/dittoCAD.exe, with lib and the Java runtime it ships with beside it
./gradlew :dittocad-desktop:portableExe   build/portable/dittoCAD.exe, one file carrying the app and its Java runtime
./gradlew :dittocad-web:site           the browser app, built into dittocad-web/build/site
./gradlew :dittocad-web:serve          that site at http://localhost:8080, through the JDK's own file server
./gradlew :dittocad-bench:bench        timings, written to dittocad-bench/build/bench/results.md
./gradlew :dittocad-bench:stepDrawingBench -Pstep=<file>   the work of drawing a STEP file, counted, into build/bench/step-drawing.md
tools/kernel-gate.sh <cut files> <door stop>   in a kernel push's check (tools/check.sh runs it): four public files cut sound, the door stop's move ranges counted
```

### Releases

A tag `release-<x.y.z>` on a commit of `main` releases it ([release.yml](.github/workflows/release.yml)): the app is built
for Windows (x64) and Linux (x64), and for macOS (Apple silicon) once the repository is public, and attached to the
GitHub Release; then the web app of the same commit goes live. Push the tag, or run the workflow "Tag a release" with the
version, which writes it on a commit of `main` whose CI has passed. `python tools/deploy/release-web-setup.py`, run once
by the owner of the Google Cloud project, lets release tags deploy the web app with no key stored.

Once the repository is public, every push to `main` puts its web app on a second site to try before a release
([preview.yml](.github/workflows/preview.yml)); the same script run once with `--preview` makes that site and its sign-in.

A release's Windows exe updates itself from the releases after it (the editor module host's updater, its
docs/updates.md): as it starts it looks for a newer release, and asks whether to take it now, for the next launch or not
today. The release job signs the exe with the repository's secret `RELEASE_KEY` and attaches the signed manifest,
`update.json`, beside it. The version is `dittocad.version` in gradle.properties, and a release's tag must name it. About shows
it in every build: a release's number as it is, any other build as `<version>-dev` with its commit. Only a release
updates (`-PreleaseVersion`), so an exe built from a branch is never replaced by a release. While the repository is private, GitHub shows its releases to nobody
signed out, and the app finds nothing and asks nothing. The Linux folder and the Mac's bundle do not update yet.
`tools/deploy/update-check.py` updates a build from one version to the next off a server of its own, with keys of its own.

### The installed exe

The portable Windows executable can be cross-built on Linux. `tools/deploy/cloud-exe.sh --publish`, run from a
clean checkout of `dev`, builds the portable Windows exe from Linux (`portableExe` with
`-PtargetOs=windows`: wgpu's library by Rust's MinGW target, the Java runtime linked for Windows from Azul's JDK of the
build's release, the stub compiled by Mono) and pushes it to its own branch, one commit with no history:

```
exe/<time>-<commit>                        <time> the commit's (UTC, yyyymmdd-HHMMSS), <commit> its first 12 hex digits
  dittoCAD-<commit>.exe.part00, part01...  the exe in parts under GitHub's 50 MB file warning, joined in name order
  dittoCAD-<commit>.exe.sha256             the joined exe's SHA-256
https://github.com/isycat/dittoCAD/tree/exe/<time>-<commit>
https://api.github.com/repos/isycat/dittoCAD/tarball/refs/heads/exe/<time>-<commit>    the branch as one download
```

The newest branch's name sorts last. It prints UNCHANGED when the newest branch already ships what HEAD ships, and keeps
the newest three branches. The container needs push access to the repository and installs `mingw-w64`, `mono-mcs` and
`mono-devel` itself; measured 2026-12-15, a fresh container built it in about 12 minutes and again with Gradle's caches
warm in about 7.

On the PC, `powershell -File tools\deploy\install-cloud-exe.ps1 -Config <settings.psd1> -Commit <commit or exe/ branch>` (required: it
refuses without one, never taking the newest) takes that exe's branch, downloads its archive with the token git keeps for github.com, joins the parts, checks the hash
and hands the exe to `deploy-exe.ps1 -CloudExe`: the exe is unpacked (writing its runtime's class archive), checked
alone in an empty folder, installed in `PortableDir` and checked again after the install, rolled back to the last exe
that passed where a check fails. It prints UNCHANGED when that exe is installed or has failed before, with how many
commits dev is past it.

Fast rounds while working, with the Gradle daemon (not `--no-daemon`): the first build in a fresh daemon takes 15 to
50 s to start and configure; after that, configuration comes from its cache and lint and test workers stay warm.

```
./gradlew lint                                   every module, after a one-file change: about 3 to 7 s
./gradlew :dittocad-ui:ktlintCheck :dittocad-ui:detekt    one module's lint: about 2 to 5 s
./gradlew :dittocad-ui:jvmCheck                  one module's lint and JVM tests
tools/kernel-loop.sh run <sample> <out>          a kernel change compiled, put in a warm JVM, and a sample of corpus
                                                 cases made with it: seconds (tools/face-move-corpus.md)
tools/check.sh                                   before a push, in the cloud: the modules this branch changed, those that
                                                 use them, and the kernel gate and face recount for kernel code
tools/check.sh --full                            everything; the daily check of dev
```

## Hosting

The browser app is hosted on Firebase Hosting, unlisted, through Hosting's own API: nothing is downloaded or installed
(no Firebase CLI, no Node). The one tool is the `gcloud` already on the machine and signed in (`gcloud auth login`), which
only hands the tasks an access token; its settings are never changed. Where it's deployed (the Google Cloud project and
the Hosting site) is kept out of git, in `hosting.local.properties` (`googleProject=`, `hostingSite=`).

```
./gradlew hostingSetup   adds Firebase and the Hosting site to the project (once)
./gradlew deployApp      builds the site for hosting (build/hosted), opens it in a headless browser, and deploys it if it
                         starts
```

The page and the modules are asked about on every load; each .wasm is named by its content in the hosted copy and kept
by browsers for good. The page, its headers and robots.txt ask search engines to leave it be.

Projects on GitHub need the sign-in endpoint (`dittocad-github-signin`), a small server on a domain of its own that holds
the GitHub App's secret and keeps nothing about anyone: who stays signed in holds that sealed, a page as a cookie and a
desktop in the system's credential store. `tools/deploy/github-sign-in-setup.py` sets it up and says what goes in
`hosting.local.properties`. Its address, `githubSignIn=` there or the repository variable `SIGN_IN_ADDRESS` for a release,
is what puts GitHub in the app: without it, the app offers no GitHub. No hosting address may be in a built site: its
build (`hostedSite`) fails where one is.
