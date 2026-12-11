// Battery telemetry via sysfs.
//
// Unlike DnD / refresh-rate (which must go through the companion because they
// need Android framework APIs), battery data lives in sysfs, so the root daemon
// reads it directly. IPC clients share a 150 ms cache; diagnostics can request
// uncached readings without changing the daemon's telemetry cadence.
//
// Standard node: /sys/class/power_supply/battery/{capacity,temp,current_now,
// voltage_now,status,health}. Every field is best-effort — a missing or
// unparsable node degrades that field to `None`, never fails the snapshot.

use std::fs;
use std::time::{Duration, Instant};

const CAPACITY_PATH: &str = "/sys/class/power_supply/battery/capacity";
const TEMP_PATH: &str = "/sys/class/power_supply/battery/temp";
const CURRENT_NOW_PATH: &str = "/sys/class/power_supply/battery/current_now";
const VOLTAGE_NOW_PATH: &str = "/sys/class/power_supply/battery/voltage_now";
const STATUS_PATH: &str = "/sys/class/power_supply/battery/status";
const HEALTH_PATH: &str = "/sys/class/power_supply/battery/health";

#[derive(Debug, Clone, Default, PartialEq)]
pub struct BatterySnapshot {
    /// Charge level, 0–100 %.
    pub pct: Option<u8>,
    /// Battery temperature in °C. Sits in the UI's *thermal* card, not battery.
    pub temp_c: Option<f32>,
    /// Instantaneous current in mA. Sign is **device-specific** (this SoC
    /// reports negative while charging); callers must use `status`, not the
    /// sign, to decide charge direction. Reported faithfully (signed) so no
    /// information is discarded.
    pub current_ma: Option<i32>,
    /// Terminal voltage in V (2 dp).
    pub voltage_v: Option<f32>,
    /// e.g. "Charging" / "Discharging" / "Full". Authoritative for direction.
    pub status: Option<String>,
    /// e.g. "Good" / "Overheat".
    pub health: Option<String>,
}

/// Shares battery readings for at most 150 ms without extending their lifetime on cache hits.
#[derive(Default)]
pub struct BatteryCache {
    sample: Option<(Instant, BatterySnapshot)>,
}

impl BatteryCache {
    /// Return a sample only while its acquisition time is less than 150 ms old.
    pub fn get(&self, now: Instant) -> Option<BatterySnapshot> {
        let (at, sample) = self.sample.as_ref()?;
        (now.checked_duration_since(*at)? < Duration::from_millis(150)).then(|| sample.clone())
    }

    /// Replace expired data, including unavailable fields, with one fresh reading.
    pub fn get_or_refresh(
        &mut self,
        now: Instant,
        read: impl FnOnce() -> BatterySnapshot,
    ) -> BatterySnapshot {
        if let Some(sample) = self.get(now) {
            return sample;
        }
        let sample = read();
        self.sample = Some((now, sample.clone()));
        sample
    }
}

/// Reuse a recent battery sample or read slow power-supply nodes off the async runtime.
pub async fn snapshot_cached() -> BatterySnapshot {
    static CACHE: tokio::sync::Mutex<BatteryCache> =
        tokio::sync::Mutex::const_new(BatteryCache { sample: None });
    let mut cache = CACHE.lock().await;
    let now = Instant::now();
    if let Some(sample) = cache.get(now) {
        return sample;
    }
    // Keep concurrent readers waiting asynchronously while one worker refreshes the sample.
    let sample = tokio::task::spawn_blocking(snapshot)
        .await
        .unwrap_or_else(|error| {
            tracing::debug!(target: "auriya::telemetry", "Battery sampling worker failed: {error}");
            BatterySnapshot::default()
        });
    cache.get_or_refresh(now, || sample)
}

fn read_i32(path: &str) -> Option<i32> {
    let mut buf = [0u8; 32];
    let n = match fs::File::open(path) {
        Ok(mut f) => std::io::Read::read(&mut f, &mut buf).ok()?,
        Err(_) => return None,
    };
    std::str::from_utf8(&buf[..n])
        .ok()?
        .trim()
        .parse::<i32>()
        .ok()
}

fn read_str(path: &str) -> Option<String> {
    let mut buf = [0u8; 32];
    let n = match fs::File::open(path) {
        Ok(mut f) => std::io::Read::read(&mut f, &mut buf).ok()?,
        Err(_) => return None,
    };
    let s = std::str::from_utf8(&buf[..n]).ok()?.trim();
    match s.is_empty() {
        true => None,
        false => Some(s.to_string()),
    }
}

/// Parse the raw `temp` node to °C.
///
/// The Linux power_supply ABI defines `temp` in tenths of a degree (deci-°C),
/// which this device confirms (402 → 40.2 °C). Some vendor kernels instead
/// report milli-°C, so if the deci-°C reading is out of a sane battery range we
/// retry as milli-°C.
// ponytail: deci-°C is the ABI standard; the milli-°C retry covers the common
// deviation. Non-conformant "plain integer °C" kernels are not handled — add a
// third branch only if a real device needs it.
pub fn parse_temp_c(raw: i32) -> Option<f32> {
    let deci = raw as f32 / 10.0;
    if (-20.0..=100.0).contains(&deci) {
        return Some(deci);
    }
    let milli = raw as f32 / 1000.0;
    if (-20.0..=100.0).contains(&milli) {
        return Some(milli);
    }
    None
}

/// Read only battery temperature when the other power-supply fields are not needed.
pub fn temperature_c() -> Option<f32> {
    read_i32(TEMP_PATH).and_then(parse_temp_c)
}

pub fn snapshot() -> BatterySnapshot {
    let pct = read_i32(CAPACITY_PATH).and_then(|v| u8::try_from(v.clamp(0, 100)).ok());
    let temp_c = temperature_c();
    // current_now / voltage_now are in µA / µV.
    let current_ma = read_i32(CURRENT_NOW_PATH).map(|ua| ua / 1000);
    let voltage_v =
        read_i32(VOLTAGE_NOW_PATH).map(|uv| (uv as f32 / 1_000_000.0 * 100.0).round() / 100.0);
    let status = read_str(STATUS_PATH);
    let health = read_str(HEALTH_PATH);

    BatterySnapshot {
        pct,
        temp_c,
        current_ma,
        voltage_v,
        status,
        health,
    }
}
