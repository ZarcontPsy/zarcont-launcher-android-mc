//! Link arguments for the Android cdylib.
//!
//! When the standard library is built from source (`-Z build-std`, see
//! `work/build-android-*.ps1`), LLVM's outline atomics for aarch64 call the `__aarch64_*`
//! helpers that bionic only exports from API 30; the NDK ships them for older APIs in
//! `libclang_rt.builtins-aarch64-android.a`. The build passes that archive in
//! `HORIZON_ANDROID_BUILTINS`; normal builds use the prebuilt std and need nothing.
fn main() {
    println!("cargo:rerun-if-env-changed=HORIZON_ANDROID_BUILTINS");
    if let Some(path) = std::env::var_os("HORIZON_ANDROID_BUILTINS") {
        let path = std::path::PathBuf::from(path);
        if !path.is_file() {
            panic!("HORIZON_ANDROID_BUILTINS does not name a file: {}", path.display());
        }
        // Forward slashes: the path goes to the linker as a command-line argument.
        println!("cargo:rustc-link-arg={}", path.display().to_string().replace('\\', "/"));
    }
}
