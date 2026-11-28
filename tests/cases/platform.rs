use auriya::platform::cpu::classify_from_freqs;
use auriya::platform::procfs::is_pid_valid;
use auriya::platform::thermal::ThermalPreset;

#[test]
fn test_platform_facade_cpu() {
    let freqs = [(0, 1_800_000), (1, 2_400_000)];
    let (little, big, prime) = classify_from_freqs(&freqs);
    assert_eq!(little, 1);
    assert_eq!(big, 2);
    assert_eq!(prime, 0);
}

#[test]
fn test_platform_facade_procfs() {
    assert!(is_pid_valid(std::process::id() as i32));
}

#[test]
fn test_platform_facade_thermal_preset() {
    let p = "extreme".parse::<ThermalPreset>().unwrap();
    assert_eq!(p, ThermalPreset::Extreme);
}

#[test]
fn test_probe_screen_awake_drm_and_backlight() {
    use auriya::platform::binder::client::probe_screen_awake_from;

    let tmp = tempfile::tempdir().unwrap();
    let drm = tmp.path().join("drm");
    let dsi = drm.join("card0-DSI-1");
    let bl = tmp.path().join("backlight");
    let panel = bl.join("panel0-backlight");
    let legacy = tmp.path().join("lcd-backlight-brightness");
    std::fs::create_dir_all(&dsi).unwrap();
    std::fs::create_dir_all(&panel).unwrap();

    // Active display: DPMS On and backlight > 0
    std::fs::write(dsi.join("dpms"), "On\n").unwrap();
    std::fs::write(panel.join("brightness"), "430\n").unwrap();
    assert_eq!(probe_screen_awake_from(&drm, &bl, &legacy), Some(true));

    // Backlight 0 while DPMS still transitioning -> asleep
    std::fs::write(panel.join("brightness"), "0\n").unwrap();
    assert_eq!(probe_screen_awake_from(&drm, &bl, &legacy), Some(false));

    // DPMS Off immediately reports asleep regardless of backlight
    std::fs::write(panel.join("brightness"), "200\n").unwrap();
    std::fs::write(dsi.join("dpms"), "Off\n").unwrap();
    assert_eq!(probe_screen_awake_from(&drm, &bl, &legacy), Some(false));

    // Legacy LED fallback when DRM and backlight dirs are missing
    let missing = tmp.path().join("missing");
    std::fs::write(&legacy, "120\n").unwrap();
    assert_eq!(
        probe_screen_awake_from(&missing, &missing, &legacy),
        Some(true)
    );
    std::fs::write(&legacy, "0\n").unwrap();
    assert_eq!(
        probe_screen_awake_from(&missing, &missing, &legacy),
        Some(false)
    );
    std::fs::remove_file(&legacy).unwrap();
    assert_eq!(probe_screen_awake_from(&missing, &missing, &legacy), None);
}

#[test]
fn test_parse_drm_display_modes() {
    use auriya::platform::display::{parse_drm_modes, read_drm_display_modes_from};

    let raw = "1080x2400x60vid\n1080x2400x120vid\n1080x2400x90vid\n1080x2400@120\ninvalid\n";
    let modes = parse_drm_modes(raw);
    assert_eq!(modes.len(), 3);
    assert_eq!(modes[0].width, 1080);
    assert_eq!(modes[0].height, 2400);
    assert_eq!(modes[0].fps, 60.0);
    assert_eq!(modes[1].fps, 120.0);
    assert_eq!(modes[2].fps, 90.0);

    let tmp = tempfile::tempdir().unwrap();
    let dsi = tmp.path().join("card0-DSI-1");
    std::fs::create_dir_all(&dsi).unwrap();
    std::fs::write(dsi.join("modes"), raw).unwrap();
    let from_dir = read_drm_display_modes_from(tmp.path());
    assert_eq!(from_dir.len(), 3);
}

#[test]
fn test_parse_packages_list() {
    use auriya::daemon::ipc::parse_packages_list;

    let sample = "\
com.android.systemui 10173 0 /data/user/0/com.android.systemui platform:privapp\n\
com.miHoYo.GenshinImpact 10256 0 /data/user/0/com.miHoYo.GenshinImpact default\n\
malformed_without_dot 1000 0 /data\n";
    let pkgs = parse_packages_list(sample);
    assert_eq!(
        pkgs,
        vec![
            "com.android.systemui".to_string(),
            "com.miHoYo.GenshinImpact".to_string(),
        ]
    );
}

#[test]
fn test_thermal_hal_state_aggregation() {
    use auriya::platform::binder::{ThermalHalState, ThrottlingSeverity};

    let mut state = ThermalHalState::default();
    state.apply_sample(0, 62.5, 1); // CPU Light
    state.apply_sample(1, 58.0, 2); // GPU Moderate
    state.apply_sample(3, 41.2, 2); // Skin Moderate
    state.apply_sample(0, -10.0, 5); // invalid temp ignored
    assert_eq!(state.cpu_temp_c, Some(62.5));
    assert_eq!(state.gpu_temp_c, Some(58.0));
    assert_eq!(state.skin_temp_c, Some(41.2));
    assert_eq!(state.throttling, ThrottlingSeverity::Moderate);

    // Skin temperature recovery lowers throttling severity
    state.apply_sample(3, 35.0, 0);
    assert_eq!(state.throttling, ThrottlingSeverity::None);
}

#[test]
fn test_memtrack_and_adpf_host_contract() {
    use auriya::platform::binder::{GpuMemoryUsage, PowerHintSession, SessionHint, WorkDuration};

    let usage = GpuMemoryUsage {
        gl_bytes: 64 * 1024 * 1024,
        graphics_bytes: 128 * 1024 * 1024,
    };
    assert_eq!(usage.total_bytes(), 192 * 1024 * 1024);
    assert!((usage.total_mb() - 192.0).abs() < 0.01);

    assert!(PowerHintSession::create(0, 0, &[1], 16_666_666).is_none());
    let mut session = PowerHintSession::create(1234, 10256, &[1234], 16_666_666).unwrap();
    assert_eq!(session.target_duration_ns(), 16_666_666);
    session.update_target_work_duration(8_333_333).unwrap();
    assert_eq!(session.target_duration_ns(), 8_333_333);
    session.send_hint(SessionHint::CpuLoadUp).unwrap();
    session
        .report_actual_work_duration(&[WorkDuration {
            timestamp_nanos: 1_000,
            duration_nanos: 9_000_000,
        }])
        .unwrap();
}

#[test]
fn test_fps_meter_uses_surfaceflinger_push_watch() {
    use auriya::core::fps::{FpsMeter, FpsSource};
    use tokio::sync::watch;

    let (tx, rx) = watch::channel(None);
    let mut meter = FpsMeter::with_surfaceflinger(None, Some(rx));
    assert!(meter.read().is_none());

    tx.send_replace(Some(119.5));
    let reading = meter.read().expect("expected SurfaceFlinger FPS sample");
    assert_eq!(reading.source, FpsSource::SurfaceFlinger);
    assert!((reading.fps - 119.5).abs() < 0.01);

    meter.clear();
    assert!(meter.read().is_none());
}

#[test]
fn test_actuator_worker_saturation_no_deadlock() {
    use auriya::daemon::pipeline::actuator::{ActuatorCmd, ActuatorWorker};
    use auriya::platform::binder::PowerMode;
    use std::time::{Duration, Instant};

    let worker = ActuatorWorker::spawn();
    let start = Instant::now();

    let mut handles = Vec::new();
    for t in 0..4 {
        let w = worker.clone();
        handles.push(std::thread::spawn(move || {
            for i in 0..150 {
                w.send(ActuatorCmd::SetPowerMode(
                    PowerMode::SustainedPerformance,
                    (t + i) % 2 == 0,
                ));
                w.send(ActuatorCmd::SetHighTouchPolling(i % 2 == 0));
            }
        }));
    }

    for h in handles {
        h.join().expect("producer thread panicked");
    }
    drop(worker);

    assert!(
        start.elapsed() < Duration::from_secs(3),
        "ActuatorWorker saturated burst took too long (possible deadlock)"
    );
}

#[test]
fn test_status_cache_concurrent_read_write_no_deadlock() {
    use auriya::core::status::{SystemStatus, SystemStatusCache};
    use std::time::{Duration, Instant};

    let cache = SystemStatusCache::new();
    let start = Instant::now();

    let mut handles = Vec::new();
    for i in 0..4 {
        let c = cache.clone();
        handles.push(std::thread::spawn(move || {
            for step in 0..500 {
                if i % 2 == 0 {
                    c.store(SystemStatus {
                        focused_app: Some(format!("com.test.app{}", step % 5)),
                        focused_pid: Some(1000 + step),
                        focused_uid: Some(10000 + i),
                        screen_awake: Some(step % 3 != 0),
                        battery_saver: Some(step % 4 == 0),
                        zen_mode: None,
                        is_floating: Some(false),
                    });
                    c.invalidate_power_cache();
                } else {
                    let _ = c.power_state();
                    let _ = c.focused_package();
                    let _ = c.focused_pid();
                    let _ = c.focused_uid();
                }
            }
        }));
    }

    for h in handles {
        h.join().expect("status cache thread panicked");
    }

    assert!(
        start.elapsed() < Duration::from_secs(3),
        "SystemStatusCache concurrent stress took too long (possible deadlock)"
    );
}

#[tokio::test]
async fn test_ipc_server_graceful_shutdown_no_deadlock() {
    use auriya::core::config::GameList;
    use auriya::core::profile::ProfileMode;
    use auriya::daemon::context::DaemonContext;
    use auriya::daemon::ipc::{LogLevelCmd, start_with_shutdown};
    use auriya::daemon::model::state::CurrentState;
    use std::sync::atomic::AtomicBool;
    use std::sync::{Arc, Mutex, RwLock};
    use std::time::Duration;
    use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
    use tokio::net::UnixStream;
    use tokio::sync::watch;

    let tmp = tempfile::tempdir().unwrap();
    let sock_path = tmp.path().join("auriya_shutdown_test.sock");
    let ctx = Arc::new(DaemonContext {
        enabled: Arc::new(AtomicBool::new(true)),
        shared_config: Arc::new(RwLock::new(Arc::new(GameList::default()))),
        override_foreground: Arc::new(RwLock::new(None)),
        current_state: Arc::new(RwLock::new(CurrentState::default())),
        balance_governor: Arc::new(RwLock::new("schedutil".to_string())),
        active_mode: Arc::new(RwLock::new(ProfileMode::Balance)),
        dnd_default: true,
        current_log_level: Arc::new(RwLock::new(LogLevelCmd::Info)),
        supported_modes: Arc::new(Vec::new()),
        profile_lock: Arc::new(Mutex::new(())),
        fas_controller: None,
        reload_handle: None,
        start_time: std::time::Instant::now(),
    });

    let (shutdown_tx, shutdown_rx) = watch::channel(false);
    let server_path = sock_path.clone();
    let server = tokio::spawn(async move {
        start_with_shutdown(server_path, ctx, shutdown_rx)
            .await
            .unwrap();
    });

    // Wait briefly for UnixListener::bind
    for _ in 0..40 {
        if sock_path.exists() {
            break;
        }
        tokio::time::sleep(Duration::from_millis(10)).await;
    }

    // Issue concurrent PING requests to verify responsiveness
    let mut client_tasks = Vec::new();
    for _ in 0..4 {
        let p = sock_path.clone();
        client_tasks.push(tokio::spawn(async move {
            let stream = UnixStream::connect(p).await.unwrap();
            let (r, mut w) = stream.into_split();
            let mut reader = BufReader::new(r);
            let mut line = String::new();
            reader.read_line(&mut line).await.unwrap();
            assert_eq!(line.trim(), "OK AURIYA IPC");
            w.write_all(b"PING\nQUIT\n").await.unwrap();
            line.clear();
            reader.read_line(&mut line).await.unwrap();
            assert_eq!(line.trim(), "PONG");
        }));
    }
    for task in client_tasks {
        tokio::time::timeout(Duration::from_secs(2), task)
            .await
            .expect("client timed out")
            .unwrap();
    }

    // Signal shutdown and confirm server exits cleanly without hanging
    shutdown_tx.send(true).unwrap();
    tokio::time::timeout(Duration::from_secs(2), server)
        .await
        .expect("IPC server hung on shutdown (possible deadlock)")
        .unwrap();
}
