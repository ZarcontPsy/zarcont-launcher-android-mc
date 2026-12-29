//! Android performance profiles for low-end phones (Galaxy Tab S6 Lite, Redmi Note 14 and
//! similar): the launcher picks one (Auto, Low-end, Balanced, Quality) and the game applies it
//! on every start, capping what melts a small phone without touching anything else.
//!
//! `HORIZON_ANDROID_PERF` carries the launcher's choice (`auto`, `low`, `balanced`, `high`);
//! Auto reads `/proc/meminfo`: 4 GB phones get Low-end, 6-8 GB phones Balanced, more Quality.
//!
//! Tuned on a Galaxy Tab S6 Lite (Snapdragon 720G, Adreno 618, 4 GB) with the travel benchmark:
//! - The chunk generation/meshing pool is left automatic (`workers = 0`: one worker per core but
//!   one, 7 of 8 cores here). A fixed 2 stalled world loads at 26.5 s; automatic took 18-19 s.
//! - Battery Mode is off: it halves every pool and caps the game at 60 fps (30 in menus). The
//!   same tablet ran 109-111 fps at 2000x1200 and loaded worlds 9 s sooner without it. The
//!   thermal guard (`thermal.rs`) still lowers the cap when the battery or the SoC runs hot.
//! - Dynamic Resolution starts at 75% and climbs to 100% while the GPU has room (Adreno 618
//!   held full resolution at ~109 fps); it drops back when a heavier scene needs the frames.
use crate::graphics::{
    EntityCullingMode, FarDetail, FrameGeneration, GpuCullingMode, HdrMode, ParallelTickMode,
    ParticleCullingMode, Preset, RayTracingMode, Upscaling,
};
use crate::settings::Settings;

pub const ENV: &str = "HORIZON_ANDROID_PERF";

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AndroidPerf {
    Auto,
    Low,
    Balanced,
    High,
}

impl AndroidPerf {
    pub const ALL: [AndroidPerf; 4] = [
        AndroidPerf::Auto,
        AndroidPerf::Low,
        AndroidPerf::Balanced,
        AndroidPerf::High,
    ];

    pub fn name(self) -> &'static str {
        match self {
            AndroidPerf::Auto => "auto",
            AndroidPerf::Low => "low",
            AndroidPerf::Balanced => "balanced",
            AndroidPerf::High => "high",
        }
    }

    pub fn parse(text: &str) -> Self {
        match text.trim().to_ascii_lowercase().as_str() {
            "low" | "bajo" | "baja" => AndroidPerf::Low,
            "balanced" | "medio" | "equilibrado" => AndroidPerf::Balanced,
            "high" | "alto" | "calidad" => AndroidPerf::High,
            _ => AndroidPerf::Auto,
        }
    }

    /// The launcher's choice (`HORIZON_ANDROID_PERF`), Auto when unset or unknown.
    pub fn from_env() -> Self {
        std::env::var(ENV)
            .map(|v| Self::parse(&v))
            .unwrap_or(AndroidPerf::Auto)
    }
}

/// The profile a device gets in Auto: RAM decides (4 GB phones -> Low, 6-8 GB -> Balanced,
/// more -> High). `ram_kb` is `/proc/meminfo`'s MemTotal; 0 (unknown) is Balanced.
pub fn resolve(profile: AndroidPerf, ram_kb: u64) -> AndroidPerf {
    match profile {
        AndroidPerf::Auto if ram_kb > 0 && ram_kb <= 4_600_000 => AndroidPerf::Low,
        AndroidPerf::Auto if ram_kb == 0 || ram_kb <= 8_500_000 => AndroidPerf::Balanced,
        AndroidPerf::Auto => AndroidPerf::High,
        other => other,
    }
}

/// `/proc/meminfo`'s MemTotal in KiB; 0 when it can't be read (not Android, or no procfs).
pub(crate) fn mem_total_kb() -> u64 {
    let Ok(text) = std::fs::read_to_string("/proc/meminfo") else {
        return 0;
    };
    text.lines()
        .find_map(|line| line.strip_prefix("MemTotal:"))
        .and_then(|rest| rest.split_whitespace().next())
        .and_then(|kb| kb.parse().ok())
        .unwrap_or(0)
}

/// Whether a Low/Balanced profile is in charge right now (so the first-launch hardware-tier
/// preset must not overwrite it).
pub fn active() -> bool {
    let profile = resolve(AndroidPerf::from_env(), mem_total_kb());
    matches!(profile, AndroidPerf::Low | AndroidPerf::Balanced)
}

impl Settings {
    /// Applies the Android performance profile on top of the saved settings (called on every
    /// Android start). Low-end and Balanced set the safe values below; High leaves the player's
    /// settings alone.
    pub fn apply_android_perf(&mut self, profile: AndroidPerf, ram_kb: u64) {
        let resolved = resolve(profile, ram_kb);
        let (low, balanced) = (
            resolved == AndroidPerf::Low,
            resolved == AndroidPerf::Balanced,
        );
        if !low && !balanced {
            return;
        }
        // Vanilla options: the picture and the load.
        self.render_distance = if low { 5 } else { 6 };
        self.simulation_distance = if low { 5 } else { 6 };
        self.clouds = "false".into();
        self.particles = 2;
        self.entity_shadows = false;
        self.biome_blend = 0;
        self.mipmap_levels = 0;
        self.entity_distance = 0.5;
        self.cutout_leaves = false;
        self.weather_radius = 3;
        self.max_fps = 60;
        self.vsync = false;
        self.menu_blur = 0;
        // Horizon's own graphics: the optimizations that keep the picture, plus the cheapest
        // resolution, effects and memory budgets for a small phone.
        let g = &mut self.horizon;
        g.preset = Preset::Custom;
        g.lod_distance = 0;
        g.far_detail = if low {
            FarDetail::Reduced
        } else {
            FarDetail::Full
        };
        g.cave_culling = true;
        g.gpu_culling = GpuCullingMode::Auto;
        g.entity_culling = EntityCullingMode::Asynchronous;
        g.particle_culling = ParticleCullingMode::Asynchronous;
        g.opaque_ice = low;
        g.cache_shulker_boxes = true;
        g.cache_signs = true;
        g.cache_decorated_pots = true;
        g.cache_bells = true;
        g.cache_chests = true;
        g.cache_banners = true;
        g.cache_copper_golem_statues = true;
        g.chunk_updates = if low { 2 } else { 0 };
        g.upload_budget_kib = if low { 1024 } else { 0 };
        g.texture_budget_mib = if low { 128 } else { 192 };
        g.pbr_budget_mib = if low { 16 } else { 32 };
        // 0 = automatic: one worker per core but one (7 on an 8-core tablet), halved only by
        // Battery Mode, which is off here. See the module docs for the measurements.
        g.workers = 0;
        g.parallel_tick = ParallelTickMode::Off;
        // The floor of Dynamic Resolution, which climbs to 100% while the GPU has room.
        g.resolution_scale = 75;
        g.dynamic_resolution = true;
        g.target_fps = 60;
        g.fxaa = false;
        g.taa = false;
        g.msaa4x = false;
        g.upscaling = Upscaling::Native;
        g.frame_generation = FrameGeneration::Off;
        g.hdr = HdrMode::Off;
        g.battery = false;
        g.shadow_cache = false;
        g.opaque_split = true;
        g.ray_tracing = RayTracingMode::Off;
        g.shader_pack.clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn heavy() -> Settings {
        let mut s = Settings::default();
        s.render_distance = 16;
        s.simulation_distance = 12;
        s.max_fps = 120;
        s.horizon.resolution_scale = 100;
        s.horizon.workers = 6;
        s.horizon.shader_pack = "my-pack".into();
        s
    }

    #[test]
    fn auto_picks_by_ram() {
        assert_eq!(resolve(AndroidPerf::Auto, 3_700_000), AndroidPerf::Low); // 4 GB phone
        assert_eq!(resolve(AndroidPerf::Auto, 5_700_000), AndroidPerf::Balanced); // 6 GB phone
        assert_eq!(resolve(AndroidPerf::Auto, 7_500_000), AndroidPerf::Balanced); // 8 GB phone
        assert_eq!(resolve(AndroidPerf::Auto, 15_000_000), AndroidPerf::High);
        assert_eq!(resolve(AndroidPerf::Auto, 0), AndroidPerf::Balanced);
        assert_eq!(resolve(AndroidPerf::Low, 15_000_000), AndroidPerf::Low);
        assert_eq!(resolve(AndroidPerf::High, 3_700_000), AndroidPerf::High);
        assert_eq!(AndroidPerf::parse("low"), AndroidPerf::Low);
        assert_eq!(AndroidPerf::parse(" HIGH "), AndroidPerf::High);
        assert_eq!(AndroidPerf::parse("nonsense"), AndroidPerf::Auto);
    }

    #[test]
    fn low_end_caps_the_heavy_settings() {
        let mut s = heavy();
        s.apply_android_perf(AndroidPerf::Low, 0);
        assert_eq!(s.render_distance, 5);
        assert_eq!(s.simulation_distance, 5);
        assert_eq!(s.max_fps, 60);
        assert!(!s.entity_shadows && s.mipmap_levels == 0 && s.clouds == "false");
        assert_eq!(s.horizon.resolution_scale, 75);
        assert!(s.horizon.dynamic_resolution && !s.horizon.battery);
        assert_eq!(s.horizon.target_fps, 60);
        assert_eq!(s.horizon.workers, 0);
        assert!(s.horizon.texture_budget_mib <= 128);
        assert!(s.horizon.shader_pack.is_empty());
        assert!(matches!(s.horizon.hdr, HdrMode::Off));
        assert!(matches!(s.horizon.frame_generation, FrameGeneration::Off));
        assert!(matches!(s.horizon.ray_tracing, RayTracingMode::Off));
    }

    #[test]
    fn balanced_is_lighter_than_default_and_quality_changes_nothing() {
        let mut s = heavy();
        s.apply_android_perf(AndroidPerf::Balanced, 0);
        assert_eq!(s.render_distance, 6);
        assert_eq!(s.simulation_distance, 6);
        assert_eq!(s.horizon.resolution_scale, 75);
        assert_eq!(s.horizon.target_fps, 60);
        assert!(!s.horizon.battery && s.horizon.dynamic_resolution);
        assert_eq!(s.horizon.workers, 0);
        assert!(s.horizon.shader_pack.is_empty());
        let before = heavy();
        let mut high = heavy();
        high.apply_android_perf(AndroidPerf::High, 3_700_000);
        assert_eq!(high.render_distance, before.render_distance);
        assert_eq!(
            high.horizon.resolution_scale,
            before.horizon.resolution_scale
        );
        assert_eq!(high.horizon.shader_pack, before.horizon.shader_pack);
    }
}
