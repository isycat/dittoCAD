# wgpu-native, as dittoCAD builds it

The root build (`wgpuNativeSource`, `wgpuNativeBuild`, `wgpuLibrary`) fetches wgpu-native at the release in
`gradle/libs.versions.toml` (`wgpu-native`), applies the patches here in name order, puts `bindings/` in its `ffi`
folder and builds it with cargo, found as `-Pcargo`, `CARGO_HOME`'s bin, `~/.cargo/bin` or the PATH.

- `memory-usage.patch`: asks wgpu for its `MemoryUsage` memory blocks (8 MB growing to 64 MB) rather than its default
  `Performance` ones (128 MB growing to 512 MB per memory type). wgpu-native's C API has no way to ask before v29.
- `bindings-made-ahead.patch`: the build script copies the bindings to `ffi/wgpu.h` made ahead rather than running
  bindgen, which needs libclang on every building machine.

## The bindings

`bindings/unix.rs` serves every 64-bit target but MSVC's, `bindings/msvc.rs` MSVC's, where a C enum is an int rather
than an unsigned int. Their layout tests check them as wgpu-native compiles. They are bindgen's output for the release,
made again whenever the release changes: in an unpatched checkout, with libclang and the targets' Rust libraries,

    BINDGEN_EXTRA_CLANG_ARGS_aarch64_unknown_linux_gnu=-ffreestanding cargo check --release --lib --target aarch64-unknown-linux-gnu
    cargo check --release --lib --target x86_64-pc-windows-msvc

then copy each `target/<target>/release/build/wgpu-native-*/out/bindings.rs` here as `unix.rs` and `msvc.rs`.
