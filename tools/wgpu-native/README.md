# wgpu-native, as dittoCAD builds it

The root build (`wgpuNativeSource`, `wgpuNativeBuild`, `wgpuLibrary`) fetches wgpu-native at the release in
`gradle/libs.versions.toml` (`wgpu-native`), applies the patches here in name order, puts `bindings/` in its `ffi`
folder and builds it with cargo, found as `-Pcargo`, `CARGO_HOME`'s bin, `~/.cargo/bin` or the PATH.

- `memory-usage.patch`: asks wgpu for its `MemoryUsage` memory blocks (8 MB growing to 64 MB) rather than its default
  `Performance` ones (128 MB growing to 512 MB per memory type). wgpu-native's C API has no way to ask before v29.
- `bindings-made-ahead.patch`: the build script copies the bindings to `ffi/wgpu.h` made ahead rather than running
  bindgen, which needs libclang on every building machine.
- `patched-wgpu.patch`: builds wgpu from `../wgpu`, its source at the tag wgpu-native names, cloned there and patched
  with `tools/wgpu`'s patches by `wgpuNativeSource`, rather than the tag itself; and offers the app what wgpu's Vulkan
  devices hold of GPU memory (`wgpuDittoMemoryHeld`, read by kool's `WgpuReport.memory`).
- `shared-pictures.patch`: pictures wgpu draws into for the editor host's interface to show on the same GPU, with
  nothing read back (`wgpuDittoSharedPicture*`, used by kool's `SharedTarget`): a texture whose memory, and a ready and
  a done semaphore, are exported by Windows handles, handed between wgpu's queue and the interface's with a queue
  family transfer. Vulkan on Windows; elsewhere the calls answer false.
- `survive-lost-device.patch`: a device lost, as when its driver stops, no longer ends the process at the next call that
  meets it: submitting, polling, configuring a surface or asking it for a texture come to nothing instead.
  `wgpuDittoDeviceLost` says so, which kool asks after each frame, and lets the app make another device;
  `wgpuDittoDeviceLose` loses one, for the tests. Any other error of those calls is fatal as before. It builds on
  `shared-pictures.patch`, whose own submissions meet a loss too, and is applied after it.

## wgpu's own patches (`tools/wgpu`)

- `vulkan-memory-held.patch`: counts the memory wgpu-hal's Vulkan devices allocate and free, by memory type, and the
  command encoders they make (`wgpu_hal::vulkan::held`). With `WGPU_RELEASE_COMMAND_MEMORY` set, each encoder's
  command pool gives the driver back its memory as it is reset, rather than keeping what its largest frame needed.
- `vulkan-shared-pictures.patch`: what `shared-pictures.patch` builds on (`wgpu_hal::vulkan::shared`): images with
  exportable dedicated memory, exportable semaphores, and the submissions that hand an image over to another API and
  back on wgpu's queue.

## The bindings

`bindings/unix.rs` serves every 64-bit target but MSVC's, `bindings/msvc.rs` MSVC's, where a C enum is an int rather
than an unsigned int. Their layout tests check them as wgpu-native compiles. They are bindgen's output for the release,
made again whenever the release changes: in an unpatched checkout, with libclang and the targets' Rust libraries,

    BINDGEN_EXTRA_CLANG_ARGS_aarch64_unknown_linux_gnu=-ffreestanding cargo check --release --lib --target aarch64-unknown-linux-gnu
    cargo check --release --lib --target x86_64-pc-windows-msvc

then copy each `target/<target>/release/build/wgpu-native-*/out/bindings.rs` here as `unix.rs` and `msvc.rs`.
