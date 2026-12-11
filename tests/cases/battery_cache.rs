use auriya::core::telemetry::battery::{BatteryCache, BatterySnapshot};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Barrier, Mutex};
use std::time::{Duration, Instant};

fn sample(pct: u8) -> BatterySnapshot {
    BatterySnapshot {
        pct: Some(pct),
        temp_c: Some(36.2),
        current_ma: Some(-450),
        voltage_v: Some(4.18),
        status: Some("Charging".into()),
        health: Some("Good".into()),
    }
}

#[test]
fn cold_cache_reads_all_battery_fields() {
    let mut cache = BatteryCache::default();
    let now = Instant::now();
    assert!(cache.get(now).is_none());
    assert_eq!(cache.get_or_refresh(now, || sample(85)), sample(85));
    assert_eq!(cache.get(now), Some(sample(85)));
}

#[test]
fn fresh_cache_avoids_hardware_reads() {
    let mut cache = BatteryCache::default();
    let now = Instant::now();
    let reads = AtomicUsize::new(0);
    for millis in 0..150 {
        let value = cache.get_or_refresh(now + Duration::from_millis(millis), || {
            reads.fetch_add(1, Ordering::Relaxed);
            sample(85)
        });
        assert_eq!(value, sample(85));
    }
    assert_eq!(reads.load(Ordering::Relaxed), 1);
}

#[test]
fn cache_expires_at_exactly_150_milliseconds() {
    let mut cache = BatteryCache::default();
    let now = Instant::now();
    cache.get_or_refresh(now, || sample(85));
    assert!(cache.get(now + Duration::from_millis(149)).is_some());
    assert!(cache.get(now + Duration::from_millis(150)).is_none());
    assert_eq!(
        cache.get_or_refresh(now + Duration::from_millis(150), || sample(84)),
        sample(84)
    );
}

#[test]
fn cache_hits_do_not_extend_the_sample_lifetime() {
    let mut cache = BatteryCache::default();
    let now = Instant::now();
    cache.get_or_refresh(now, || sample(85));
    for millis in [50, 100, 149] {
        cache.get_or_refresh(now + Duration::from_millis(millis), || {
            panic!("fresh cache attempted hardware I/O")
        });
    }
    assert!(cache.get(now + Duration::from_millis(150)).is_none());
}

#[test]
fn expired_sample_is_replaced_including_missing_fields() {
    let mut cache = BatteryCache::default();
    let now = Instant::now();
    cache.get_or_refresh(now, || sample(85));
    let missing = BatterySnapshot::default();
    assert_eq!(
        cache.get_or_refresh(now + Duration::from_secs(1), BatterySnapshot::default),
        missing
    );
    assert_eq!(cache.get(now + Duration::from_secs(1)), Some(missing));
}

#[test]
fn missing_battery_data_recovers_after_expiry() {
    let mut cache = BatteryCache::default();
    let now = Instant::now();
    cache.get_or_refresh(now, BatterySnapshot::default);
    assert_eq!(
        cache.get_or_refresh(now + Duration::from_millis(149), || {
            panic!("missing nodes should share the bounded cache too")
        }),
        BatterySnapshot::default()
    );
    assert_eq!(
        cache.get_or_refresh(now + Duration::from_millis(150), || sample(86)),
        sample(86)
    );
}

#[test]
fn partial_readings_preserve_signed_current_and_optional_values() {
    let mut cache = BatteryCache::default();
    let value = BatterySnapshot {
        pct: None,
        temp_c: Some(-10.0),
        current_ma: Some(i32::MIN / 1000),
        voltage_v: None,
        status: Some("Not charging".into()),
        health: None,
    };
    let now = Instant::now();
    assert_eq!(cache.get_or_refresh(now, || value.clone()), value);
    assert_eq!(cache.get(now), Some(value));
}

#[test]
fn modifying_a_response_cannot_change_the_cached_sample() {
    let mut cache = BatteryCache::default();
    let now = Instant::now();
    let mut response = cache.get_or_refresh(now, || sample(85));
    response.status.as_mut().unwrap().clear();
    response.health = None;
    response.pct = Some(0);
    assert_eq!(cache.get(now), Some(sample(85)));
}

#[test]
fn earlier_timestamp_cannot_return_a_future_sample() {
    let mut cache = BatteryCache::default();
    let now = Instant::now();
    cache.get_or_refresh(now + Duration::from_secs(1), || sample(85));
    assert!(cache.get(now).is_none());
    assert_eq!(cache.get_or_refresh(now, || sample(84)), sample(84));
}

#[test]
fn repeated_expiry_keeps_the_latest_complete_sample() {
    let mut cache = BatteryCache::default();
    let now = Instant::now();
    let mut reads = 0;
    for index in 0..1000 {
        let at = now + Duration::from_millis(index * 150);
        let expected = sample((index % 101) as u8);
        assert_eq!(
            cache.get_or_refresh(at, || {
                reads += 1;
                expected.clone()
            }),
            expected
        );
    }
    assert_eq!(reads, 1000);
}

#[test]
fn concurrent_consumers_share_a_single_hardware_read() {
    let cache = Arc::new(Mutex::new(BatteryCache::default()));
    let barrier = Arc::new(Barrier::new(16));
    let reads = Arc::new(AtomicUsize::new(0));
    let now = Instant::now();
    let workers: Vec<_> = (0..16)
        .map(|_| {
            let cache = Arc::clone(&cache);
            let barrier = Arc::clone(&barrier);
            let reads = Arc::clone(&reads);
            std::thread::spawn(move || {
                barrier.wait();
                cache.lock().unwrap().get_or_refresh(now, || {
                    reads.fetch_add(1, Ordering::Relaxed);
                    sample(85)
                })
            })
        })
        .collect();
    for worker in workers {
        assert_eq!(worker.join().unwrap(), sample(85));
    }
    assert_eq!(reads.load(Ordering::Relaxed), 1);
}

#[test]
fn failed_refresh_does_not_publish_a_half_written_sample() {
    let mut cache = BatteryCache::default();
    let now = Instant::now();
    cache.get_or_refresh(now, || sample(85));
    let failed = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        cache.get_or_refresh(now + Duration::from_secs(1), || {
            panic!("sensor read failed")
        });
    }));
    assert!(failed.is_err());
    assert!(cache.get(now + Duration::from_secs(1)).is_none());
    assert_eq!(
        cache.get_or_refresh(now + Duration::from_secs(1), || sample(84)),
        sample(84)
    );
}

#[tokio::test]
async fn concurrent_async_callers_receive_complete_battery_snapshots() {
    let mut tasks = tokio::task::JoinSet::new();
    for _ in 0..32 {
        tasks.spawn(auriya::core::telemetry::battery::snapshot_cached());
    }
    let mut completed = 0;
    while let Some(result) = tasks.join_next().await {
        let sample = result.unwrap();
        assert!(sample.pct.is_none_or(|value| value <= 100));
        assert!(
            sample
                .temp_c
                .is_none_or(|value| (-20.0..=100.0).contains(&value))
        );
        completed += 1;
    }
    assert_eq!(completed, 32);
}
