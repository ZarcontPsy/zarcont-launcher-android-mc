//! Android thermal guard: the system's thermal status (and the battery's temperature as a
//! fallback) lowers the frame cap when the phone gets hot, so long sessions stay smooth instead
//! of throttling hard or overheating. A no-op on other platforms.
use std::sync::atomic::{AtomicI32, Ordering};

static THERMAL_STATUS: AtomicI32 = AtomicI32::new(-1);
static BATTERY_TENTHS_C: AtomicI32 = AtomicI32::new(-1);

/// Records the latest reading: the system's thermal status (0 none .. 6 shutdown, -1 unknown)
/// and the battery temperature in tenths of a degree (-1 unknown).
pub fn set_reading(thermal_status: i32, battery_tenths_c: i32) {
    THERMAL_STATUS.store(thermal_status, Ordering::Relaxed);
    BATTERY_TENTHS_C.store(battery_tenths_c, Ordering::Relaxed);
}

/// The frame cap thermal pressure asks for, if any: 45 fps at MODERATE (or 43 °C), 30 fps at
/// CRITICAL and above (or 45 °C).
pub fn thermal_cap(thermal_status: i32, battery_tenths_c: i32) -> Option<i32> {
    if thermal_status >= 4 || battery_tenths_c >= 450 {
        Some(30)
    } else if thermal_status >= 2 || battery_tenths_c >= 430 {
        Some(45)
    } else {
        None
    }
}

/// `limit` (fps: 260 unlimited, 0 not drawing) lowered by the latest thermal reading.
pub fn cap_fps(limit: i32) -> i32 {
    if !cfg!(target_os = "android") || limit <= 0 {
        return limit;
    }
    match thermal_cap(
        THERMAL_STATUS.load(Ordering::Relaxed),
        BATTERY_TENTHS_C.load(Ordering::Relaxed),
    ) {
        Some(cap) => limit.min(cap),
        None => limit,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn thermal_pressure_lowers_the_cap() {
        assert_eq!(thermal_cap(0, 300), None);
        assert_eq!(thermal_cap(1, 380), None);
        assert_eq!(thermal_cap(2, 380), Some(45));
        assert_eq!(thermal_cap(3, 380), Some(45));
        assert_eq!(thermal_cap(4, 380), Some(30));
        assert_eq!(thermal_cap(6, 380), Some(30));
        assert_eq!(thermal_cap(-1, 429), None);
        assert_eq!(thermal_cap(-1, 430), Some(45));
        assert_eq!(thermal_cap(-1, 450), Some(30));
    }
}
