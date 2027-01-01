# Libraries and artwork

The desktop builds the electronics editors and the design kernel from the commits pinned by
[`dittoTRACE`](../dittoTRACE) and its `kernel` submodule. The editors use AGPL-3.0-or-later.
The [kernel's records](../dittoTRACE/kernel/REUSE.toml) list each source's authors and terms.
Its [licence texts](../dittoTRACE/kernel/LICENSES) accompany those records in About.

The [dittoTRACE notices](../dittoTRACE/third-party/third-party.txt) supply the attributions for the
editor mark (CC-BY-3.0), the renderer (AGPL-3.0-only), its graphics libraries and their Rust dependencies.
The desktop reads these notices and their texts from the pinned source when it packs the app.
