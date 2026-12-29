//! Horizon on Android: the crate root of `horizon-android` (a NativeActivity
//! cdylib, ANDROID.md). It sits beside `main.rs` so `mod game;` compiles the
//! same game; this file only replaces `main` with `android_main`.
#![cfg(target_os = "android")]
#![allow(dead_code)]
mod android_msa;
mod android_setup;
use horizon_client::game;

use horizon_client::{crash, logging};
use horizon_client_render::graphics::GraphicsApi;
use winit::platform::android::activity::AndroidApp;

// MOD_API_LEVEL removed in upstream horizon-mod-package

/// The "Horizon" folder in shared storage when the launcher chose it and it can be written.
fn shared_home(internal: &std::path::Path) -> Option<std::path::PathBuf> {
    let path = std::fs::read_to_string(internal.join("home-path.txt")).ok()?;
    let path = std::path::PathBuf::from(path.trim());
    if path.as_os_str().is_empty() || std::fs::create_dir_all(&path).is_err() {
        return None;
    }
    let probe = path.join(".horizon-write-test");
    std::fs::write(&probe, b"1").ok()?;
    let _ = std::fs::remove_file(probe);
    Some(path)
}

/// Called by android-activity on its own thread once the activity starts.
#[unsafe(no_mangle)]
fn android_main(app: AndroidApp) {
    // The game's home: the app's external files folder
    // (/sdcard/Android/data/dev.horizonlab.horizon/files), which a file manager or
    // `adb push` can reach; internal storage when there is none. The launcher can move it to a
    // "Horizon" folder in the root of the storage (Storage.java), which `home-path.txt` names;
    // used only while it can be written (the all-files permission can be taken back).
    let app_home = app
        .external_data_path()
        .or_else(|| app.internal_data_path())
        .unwrap_or_else(|| "/data/local/tmp/horizon".into());
    let home = app.internal_data_path().and_then(|internal| shared_home(&internal)).unwrap_or_else(|| app_home.clone());
    let _ = std::fs::create_dir_all(&home);
    // SAFETY: nothing else runs yet; the game reads these on this thread.
    unsafe {
        std::env::set_var("HORIZON_HOME", &home);
        if std::env::var_os("HORIZON_RESOURCES").is_none() {
            std::env::set_var("HORIZON_RESOURCES", home.join("resources"));
        }
        // The player's own skin and cape chosen in the launcher (the same variables the desktop
        // launcher sets): horizon-skin.png + horizon-skin.txt (model) are also read live by
        // game/interface/local_skin.rs; the cape is read once from HORIZON_OFFLINE_CAPE.
        let skin = home.join("horizon-skin.png");
        if skin.is_file() {
            std::env::set_var("HORIZON_OFFLINE_SKIN", &skin);
            let slim = std::fs::read_to_string(home.join("horizon-skin.txt"))
                .is_ok_and(|t| t.contains("model:slim"));
            std::env::set_var("HORIZON_OFFLINE_SKIN_MODEL", if slim { "slim" } else { "classic" });
        }
        let cape = home.join("horizon-cape.png");
        if cape.is_file() {
            std::env::set_var("HORIZON_OFFLINE_CAPE", &cape);
        }
        std::env::set_var("HOME", &home);
        if let Some(internal) = app.internal_data_path() {
            std::env::set_var("HORIZON_CACHE", internal.join("horizon-cache"));
        }
        std::env::set_var("TMPDIR", app.internal_data_path().unwrap_or(home.clone()).join("tmp"));
        // `spikes.txt` in the game folder (a number of milliseconds) turns on HORIZON_SPIKES:
        // frames slower than that log their timings, without a debug build.
        if let Ok(text) = std::fs::read_to_string(home.join("spikes.txt"))
            && text.trim().parse::<f32>().is_ok()
        {
            std::env::set_var("HORIZON_SPIKES", text.trim());
        }
    }
    let _ = std::fs::create_dir_all(app_home.join("..").join("cache"));
    let _ = std::env::set_current_dir(&home);
    // The folders players drop things into, ready in the Files app's Horizon root.
    for dir in ["saves", "resourcepacks", "mods", "shaderpacks"] {
        let _ = std::fs::create_dir_all(home.join(dir));
    }
    logging::init(&home, "Render thread");
    log::info!("Horizon {} (Android) home {}", crash::version(), home.display());
    crash::install(home.clone(), "client");
    // An account that owns Minecraft is required. The launcher checks it before it opens this
    // activity; this also covers any other way in.
    if !app.internal_data_path().is_some_and(|internal| android_msa::prepare(&internal, &home)) {
        log::error!("Horizon: no signed-in account that owns Minecraft: Java Edition; not starting");
        let _ = game::ANDROID_APP.set(app.clone());
        logging::flush();
        game::finish_activity();
        return;
    }
    if let Some(internal) = app.internal_data_path() {
        apply_vulkan_driver(&internal);
        apply_safe_mode(&internal, &home);
        // ViaHorizon (the launcher's beta tab): joining 1.20.2–26.2 servers through the
        // protocol adapter.
        if internal.join("no-glow.txt").is_file() {
            // SAFETY: still before the game's threads start.
            unsafe { std::env::set_var("HORIZON_NO_GLOW", "1") };
        }
        if internal.join("viahorizon.txt").is_file() {
            // SAFETY: still before the game's threads start.
            unsafe { std::env::set_var("HORIZON_OLDER_SERVERS", "1") };
            log::info!("ViaHorizon on: servers 1.20.2 to 26.2 can be joined");
        }
        // Launcher's performance profile: auto | low | balanced | high (android_perf.rs).
        let perf = std::fs::read_to_string(internal.join("perf-mode.txt")).unwrap_or_default();
        let perf = match perf.trim().to_ascii_lowercase().as_str() {
            "low" | "balanced" | "high" => perf.trim().to_ascii_lowercase(),
            _ => "auto".to_owned(),
        };
        // Play with Friends, safe mode: never ask the router (no PCP/NAT-PMP/UPnP) and no STUN;
        // invite codes carry only LAN and VPN (Tailscale/ZeroTier) addresses.
        let join = std::fs::read_to_string(internal.join("auto-join.txt")).ok();
        // SAFETY: still before the game's threads start.
        unsafe {
            std::env::set_var("HORIZON_ANDROID_PERF", &perf);
            std::env::set_var("HORIZON_FRIENDS_LOCAL_ONLY", "1");
            std::env::set_var("HORIZON_FRIENDS_UPNP", "0");
            if std::env::var_os("HORIZON_STUN_SERVERS").is_none() {
                std::env::set_var("HORIZON_STUN_SERVERS", "none");
            }
        }
        log::info!("Android performance profile: {perf}");
        // One-shot "Join" from the launcher: an address or invite code for --server.
        if let Some(text) = join {
            let _ = std::fs::remove_file(internal.join("auto-join.txt"));
            let text = text.trim();
            if !text.is_empty() && text.len() <= 256 && !text.chars().any(char::is_control) {
                // SAFETY: still before the game's threads start.
                unsafe { std::env::set_var("HORIZON_AUTO_JOIN", text) };
                log::info!("Joining at start: {text}");
            }
        }
    }
    // One-shot test/benchmark flags from `launch-args.txt` in the game folder (read and removed).
    let extra = take_launch_args(&home);
    if !extra.is_empty() {
        log::info!("Extra launch arguments: {}", extra.join(" "));
        // SAFETY: still before the game's threads start.
        unsafe { std::env::set_var("HORIZON_EXTRA_ARGS", extra.join("\n")) };
    }
    log::info!("CPU: {:?} fast cores of {}", horizon_threads::fast_core_count(), std::thread::available_parallelism().map_or(0, |n| n.get()));
    let _ = game::ANDROID_APP.set(app.clone());
    // The platform side of the engine (desktop: horizon_mod_host::main_with): the engine refuses
    // to start without its platform socket ("engine platform socket is not installed"), and the
    // mod instrumentation has to be in place before any registration.
    if let Err(error) = install_platform() {
        log::error!("Horizon: {error}");
        crash::report_error(&home, "client", &std::io::Error::other(error));
        logging::flush();
        game::finish_activity();
        return;
    }
    // A panic here is already in the crash report (crash::install). Catch it so the activity is
    // still finished below: a NativeActivity whose loop died shows a dead window otherwise.
    match std::panic::catch_unwind(std::panic::AssertUnwindSafe(horizon_client::entry::run_android)) {
        Ok(Err(error)) => {
            log::error!("Horizon: {error}");
            crash::report_error(&home, "client", &*error);
        }
        Ok(Ok(())) => clear_launch_marks(&app),
        Err(_) => log::error!("Horizon: the game thread panicked"),
    }
    logging::flush();
    // Quit Game only leaves the native loop. Finish the activity or the next
    // launch resumes a dead window (black, then it minimizes).
    game::finish_activity();
}

/// One-shot extra launch arguments for on-device benchmarks and tests: `launch-args.txt` in the
/// game folder, read once and removed. Only the flags below (each with at most one single-token
/// value) are accepted, so the file cannot pass arbitrary switches to the game. Examples:
/// `--quickPlaySingleplayer "New World"`, `--benchmark travel`, `--benchmark forest --profile`.
fn take_launch_args(home: &std::path::Path) -> Vec<String> {
    const PLAIN: &[&str] = &["--profile", "--creative"];
    const WITH_VALUE: &[&str] = &[
        "--benchmark",
        "--benchmark-set",
        "--quickPlaySingleplayer",
        "--world",
        "--seed",
        "--render-distance",
        "--frames",
        "--world-frames",
    ];
    let path = home.join("launch-args.txt");
    let Ok(text) = std::fs::read_to_string(&path) else {
        return Vec::new();
    };
    if std::fs::remove_file(&path).is_err() {
        return Vec::new();
    }
    let mut out = Vec::new();
    let mut tokens = text.split_whitespace();
    while let Some(tok) = tokens.next() {
        if PLAIN.contains(&tok) {
            out.push(tok.to_owned());
        } else if WITH_VALUE.contains(&tok) {
            let Some(value) = tokens.next() else { break };
            if value.len() <= 128 && !value.chars().any(char::is_control) {
                out.push(tok.to_owned());
                out.push(value.to_owned());
            }
        }
    }
    out
}

/// Installs the engine's platform socket (horizon_engine_slots) and the mod instrumentation
/// (mod_api::__private), as horizon_mod_host::main_with does for the desktop executables.
fn install_platform() -> Result<(), String> {
    mod_api::__private::initialize().map_err(|error| format!("mod instrumentation is unavailable: {error}"))?;
    horizon_engine_slots::install_platform(horizon_engine_slots::Platform {
        install_packages: mod_api::__private::install_packages,
        install_registration_data: mod_api::__private::install_registration_data,
        install_parts: mod_api::__private::install_parts,
        profiler_is_enabled: mod_api::__private::profiler::is_enabled,
        profiler_start: mod_api::__private::profiler::start,
        profiler_stop: mod_api::__private::profiler::stop,
        profiler_summary: mod_api::__private::profiler::summary,
        profiler_firefox_profile: mod_api::__private::profiler::firefox_profile,
        profiler_rotate: mod_api::__private::profiler::rotate,
        profiler_trace_set: mod_api::__private::profiler::trace_set,
        profiler_trace_take: mod_api::__private::profiler::trace_take,
        profiler_set_turn: mod_api::__private::profiler::set_turn,
    })
    .map_err(|error| format!("engine platform socket: {error}"))
}

/// `vulkan-driver.txt` in internal storage (Profile -> Graphics driver, experimental) names a
/// custom Vulkan driver `.so` (Turnip). The renderer opens it itself and goes back to the system
/// driver when it can't (wgpu-hal `vulkan/instance.rs`).
///
/// A launch that dies before the game has been up for a while leaves `vulkan-driver.pending`
/// behind; the next launch sees it, turns the custom driver off and leaves a note for the
/// profile screen, so a bad driver can never lock the game out.
fn apply_vulkan_driver(internal: &std::path::Path) {
    let choice = internal.join("vulkan-driver.txt");
    let pending = internal.join("vulkan-driver.pending");
    if pending.exists() {
        let _ = std::fs::remove_file(&pending);
        if choice.exists() {
            log::warn!("Horizon: the custom Vulkan driver did not start last time; back to the system driver");
            let _ = std::fs::rename(&choice, internal.join("vulkan-driver.failed"));
            return;
        }
    }
    let Ok(text) = std::fs::read_to_string(&choice) else {
        return;
    };
    let path = text.trim();
    if path.is_empty() {
        return;
    }
    if !std::path::Path::new(path).is_file() {
        log::warn!("Horizon: Vulkan driver missing: {path}");
        return;
    }
    let _ = std::fs::write(&pending, b"1");
    log::info!("Horizon: custom Vulkan driver {path}");
    // SAFETY: still before any other thread starts.
    unsafe { std::env::set_var("HORIZON_VULKAN_LIB", path) };
    let pending = pending.clone();
    std::thread::spawn(move || {
        std::thread::sleep(std::time::Duration::from_secs(25));
        let _ = std::fs::remove_file(pending);
    });
}

/// The player quit on purpose: however short the launch, it did not fail. Without this, opening
/// the game and quitting twice within 25 seconds turned safe start on.
fn clear_launch_marks(app: &AndroidApp) {
    if let Some(internal) = app.internal_data_path() {
        let _ = std::fs::remove_file(internal.join("launch.pending"));
        let _ = std::fs::remove_file(internal.join("vulkan-driver.pending"));
    }
}

/// Safe start: a launch that died within its first 25 seconds (with the system driver)
/// leaves `launch.pending`; after two such launches in a row the next ones start on
/// OpenGL ES with GPU occlusion culling off. Some drivers (Adreno 740 on certain firmware,
/// Mali on old Android) fail inside Vulkan before the first frame. `safe-mode.txt` in
/// internal storage keeps it on until the profile screen's "Try Vulkan again" deletes it, or
/// the player picks another graphics API in the video settings than the one that failed
/// (`safe-mode.txt` names it): that one is tried, and two more failed launches bring safe
/// start back.
fn apply_safe_mode(internal: &std::path::Path, home: &std::path::Path) {
    let pending = internal.join("launch.pending");
    let forced = internal.join("safe-mode.txt");
    // Safe start on OpenGL ES failed for this release (the safe launch died before its first
    // 120 frames): some GPUs cannot run wgpu's OpenGL ES backend at all (Adreno 618: the
    // terrain pipeline fails wgpu validation). Going back to the normal API is right, but
    // entering safe start again after two more failures would only loop crashes; remember the
    // failed safe start until the next version or an explicit API change.
    let gles_failed = internal.join("safe-mode-opengl-failed.txt");
    let mut failures: u32 = std::fs::read_to_string(&pending)
        .ok()
        .and_then(|t| t.trim().parse().ok())
        .unwrap_or(0);
    let chosen = chosen_api(home);
    let version = crash::version();
    if let Ok(note) = std::fs::read_to_string(&forced)
        && note.lines().find_map(|l| l.strip_prefix("version:")) != Some(version.as_str())
        && chosen != GraphicsApi::OpenGl
    {
        // Safe start from another release: this one may have fixed what failed. Tried once; a
        // single failure brings safe start back. Checked before the failed-GLES test below so an
        // old note never marks this release as one whose OpenGL ES safe start failed.
        log::info!("Horizon: safe start was from another release; trying {} again", chosen.label());
        let _ = std::fs::remove_file(&forced);
        failures = 1;
    }
    if forced.exists() && failures >= 3 {
        log::warn!(
            "Horizon: OpenGL ES safe start failed too; keeping {} for this release",
            chosen.label()
        );
        let _ = std::fs::write(&gles_failed, format!("{version}\n"));
        let _ = std::fs::remove_file(&forced);
        failures = 0;
    }
    let gles_blocked = std::fs::read_to_string(&gles_failed)
        .ok()
        .is_some_and(|note| note.trim() == version);
    if gles_blocked {
        // Stay on the normal API for this release; don't carry its failure count to the next.
        failures = 0;
    } else if gles_failed.exists() {
        // A marker from another release: let safe start try again with a fresh count.
        let _ = std::fs::remove_file(&gles_failed);
        if !forced.exists() {
            failures = failures.min(1);
        }
    }
    if let Ok(note) = std::fs::read_to_string(&forced) {
        // A note from before 0.4.6 names no API: only Vulkan picked since lifts it.
        let failed = note
            .lines()
            .find_map(|l| l.strip_prefix("api:"))
            .map(|name| GraphicsApi::from_name(name).unwrap_or_default());
        let changed = match failed {
            Some(failed) => failed != chosen,
            None => chosen == GraphicsApi::Vulkan,
        };
        if chosen != GraphicsApi::OpenGl && changed {
            log::info!(
                "Horizon: {} picked in the video settings after safe start; trying it again",
                chosen.label()
            );
            let _ = std::fs::remove_file(&forced);
            failures = 0;
        }
    }
    let safe = forced.exists() || (failures >= 2 && !gles_blocked);
    if failures >= 2 && !forced.exists() && !gles_blocked {
        let _ = std::fs::write(
            &forced,
            format!(
                "Vulkan failed to start twice; delete this file to try it again\napi:{}\nversion:{}\n",
                chosen.name(),
                version
            ),
        );
    }
    if safe && std::env::var_os("HORIZON_GRAPHICS_API").is_none() {
        log::warn!("Horizon: safe start (OpenGL ES, no GPU culling) after {failures} failed launches");
        // SAFETY: still before any other thread starts.
        unsafe {
            std::env::set_var("HORIZON_GRAPHICS_API", "opengl");
            std::env::set_var("HORIZON_GPU_CULL", "0");
        }
    }
    let _ = std::fs::write(&pending, format!("{}", failures + 1));
    // Cleared once the renderer has drawn 120 frames (game/perf_log.rs): a launch that dies
    // creating its pipelines counts, however long the loading took.
    // SAFETY: still before any other thread starts.
    unsafe { std::env::set_var("HORIZON_LAUNCH_PENDING", &pending) };
}

/// The graphics API the video settings name (horizon-graphics.txt in the game folder, which
/// `Settings::load` reads beside options.txt), read by the game's own parser: Auto when unset.
fn chosen_api(home: &std::path::Path) -> GraphicsApi {
    std::fs::read_to_string(home.join(horizon_client_render::graphics::FILE))
        .map(|text| horizon_client_render::graphics::Graphics::parse(&text).api)
        .unwrap_or_default()
}
