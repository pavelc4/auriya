use auriya::core::config::gamelist::GameList;
use auriya::core::fps::SysfsFpsReader;
use auriya::core::profile::ProfileMode;
use auriya::core::telemetry::cpu::{ClusterType, CoreTelemetry, CpuSnapshot};
use auriya::core::telemetry::gpu::GpuSnapshot;
use auriya::core::telemetry::thermal::ThermalSnapshot;
use auriya::core::telemetry::{TelemetrySnapshot, ThermalThrottling};
use auriya::daemon::context::DaemonContext;
use auriya::daemon::ipc::{LogLevelCmd, handle_client};
use auriya::daemon::state::CurrentState;
use serde_json::Value;
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex, RwLock};
use std::time::{Duration, Instant};
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
use tokio::net::UnixStream;

fn context() -> Arc<DaemonContext> {
    Arc::new(DaemonContext {
        enabled: Arc::new(AtomicBool::new(true)),
        shared_config: Arc::new(RwLock::new(Arc::new(GameList::default()))),
        override_foreground: Arc::new(RwLock::new(None)),
        current_state: Arc::new(RwLock::new(CurrentState::default())),
        balance_governor: Arc::new(RwLock::new("schedutil".into())),
        active_mode: Arc::new(RwLock::new(ProfileMode::Balance)),
        dnd_default: false,
        current_log_level: Arc::new(RwLock::new(LogLevelCmd::Info)),
        supported_modes: Arc::new(Vec::new()),
        profile_lock: Arc::new(Mutex::new(())),
        fas_controller: None,
        reload_handle: None,
        start_time: Instant::now(),
    })
}

fn fps_reader(path: &std::path::Path) -> SysfsFpsReader {
    SysfsFpsReader {
        path: Some(path.to_str().unwrap().into()),
        last_poll: Instant::now(),
        cached: None,
    }
}

fn decode(json: &str) -> Value {
    assert!(json.ends_with('\n'));
    assert_eq!(json.lines().count(), 1);
    let response: Value = serde_json::from_str(json).unwrap();
    assert_eq!(response["success"], true);
    response["data"].clone()
}

fn cpu(load_pct: f32) -> CpuSnapshot {
    CpuSnapshot {
        cores: vec![CoreTelemetry {
            core_id: 0,
            online: true,
            cur_freq_khz: 1_804_800,
            governor: "performance".into(),
            cluster: ClusterType::Little,
            load_pct,
        }],
        load_pct,
    }
}

#[tokio::test]
async fn live_metrics_override_stale_hardware_and_preserve_session() {
    let ctx = context();
    {
        let mut state = ctx.current_state.write().unwrap();
        state.pkg = Some("com.example.game".into());
        state.pid = Some(1234);
        state.game_session = true;
        state.profile = ProfileMode::Fast;
        state.cpu_telemetry = Some(cpu(1.0));
        state.thermal_telemetry = Some(ThermalSnapshot {
            cpu_temp_c: Some(20.0),
            gpu_temp_c: Some(21.0),
            throttling: None,
        });
    }
    let throttling = ThermalThrottling {
        cpu_throttled: Some(true),
        gpu_throttled: Some(false),
        cpu_severity: Some(2),
        gpu_severity: Some(0),
        cpu_cooling_state: Some(3),
        gpu_cooling_state: Some(0),
        cpu_threshold_c: Some(95.0),
        gpu_threshold_c: Some(95.0),
    };
    let live = TelemetrySnapshot {
        cpu: Some(cpu(55.0)),
        gpu: None,
        thermal: Some(ThermalSnapshot {
            cpu_temp_c: Some(48.0),
            gpu_temp_c: Some(42.0),
            throttling: Some(throttling),
        }),
    };
    let file = tempfile::NamedTempFile::new().unwrap();
    std::fs::write(file.path(), "30.0\n").unwrap();
    let mut reader = fps_reader(file.path());
    let data = decode(
        &ctx.build_stats_json_live(200, Some(&live), Some(&mut reader))
            .await,
    );
    assert_eq!(data["cpu"]["load_pct"], 55.0);
    assert_eq!(data["cpu"]["cores"][0]["gov"], "performance");
    assert_eq!(data["thermal"]["cpu_c"], 48.0);
    assert_eq!(
        data["thermal"]["throttling"],
        serde_json::to_value(throttling).unwrap()
    );
    assert_eq!(data["session"]["pkg"], "com.example.game");
    assert_eq!(data["session"]["profile"], "fast");
    assert_eq!(data["session"]["active"], true);
    assert_eq!(data["session"]["is_game"], true);
    assert_eq!(data["fps"]["avg"], 30.0);
}

#[tokio::test]
async fn missing_live_metrics_fall_back_to_published_hardware() {
    let ctx = context();
    {
        let mut state = ctx.current_state.write().unwrap();
        state.cpu_telemetry = Some(cpu(12.0));
        state.gpu_telemetry = Some(GpuSnapshot {
            cur_freq_mhz: Some(600),
            load_pct: Some(25),
            vendor: Some("Adreno"),
            mem_mb: Some(42.5),
        });
    }
    let data = decode(
        &ctx.build_stats_json_live(200, Some(&TelemetrySnapshot::default()), None)
            .await,
    );
    assert_eq!(data["cpu"]["load_pct"], 12.0);
    assert_eq!(data["gpu"]["mhz"], 600);
    assert_eq!(data["gpu"]["mem_mb"], 42.5);
    assert_eq!(data["session"]["active"], false);
    assert_eq!(data["session"]["is_game"], false);
}

#[tokio::test]
async fn live_gpu_memory_uses_published_memtrack_only_when_missing() {
    let ctx = context();
    let gpu = GpuSnapshot {
        cur_freq_mhz: Some(600),
        load_pct: Some(25),
        vendor: Some("Adreno"),
        mem_mb: Some(42.5),
    };
    ctx.current_state.write().unwrap().gpu_telemetry = Some(gpu.clone());
    for (live_mem, expected) in [(None, 42.5), (Some(64.0), 64.0), (Some(0.0), 0.0)] {
        let live = TelemetrySnapshot {
            gpu: Some(GpuSnapshot {
                mem_mb: live_mem,
                ..gpu.clone()
            }),
            ..TelemetrySnapshot::default()
        };
        let data = decode(&ctx.build_stats_json_live(200, Some(&live), None).await);
        assert_eq!(data["gpu"]["mem_mb"], expected);
    }
}

#[tokio::test]
async fn battery_caching_does_not_cache_fps_or_session_changes() {
    let ctx = context();
    let file = tempfile::NamedTempFile::new().unwrap();
    let mut reader = fps_reader(file.path());
    for (fps, package) in [(30.0, "com.example.first"), (15.0, "com.example.second")] {
        std::fs::write(file.path(), format!("{fps}\n")).unwrap();
        ctx.current_state.write().unwrap().pkg = Some(package.into());
        let data = decode(
            &ctx.build_stats_json_live(200, None, Some(&mut reader))
                .await,
        );
        assert_eq!(data["fps"]["avg"], fps);
        assert_eq!(data["session"]["pkg"], package);
    }
}

#[tokio::test]
async fn missing_fps_node_falls_back_to_published_value() {
    let ctx = context();
    ctx.current_state.write().unwrap().fps = Some(24.0);
    let dir = tempfile::tempdir().unwrap();
    let mut reader = fps_reader(&dir.path().join("missing-fps"));
    let data = decode(
        &ctx.build_stats_json_live(200, None, Some(&mut reader))
            .await,
    );
    assert_eq!(data["fps"]["avg"], 24.0);
    assert_eq!(data["fps"]["frames"], 1);
}

#[tokio::test]
async fn unavailable_fps_stays_null_and_battery_fields_keep_the_wire_schema() {
    let ctx = context();
    let dir = tempfile::tempdir().unwrap();
    let mut reader = fps_reader(&dir.path().join("missing-fps"));
    let data = decode(
        &ctx.build_stats_json_live(200, None, Some(&mut reader))
            .await,
    );
    assert!(data["fps"].is_null());
    for key in ["pct", "current_ma", "voltage_v", "status", "health"] {
        assert!(
            data["battery"].get(key).is_some(),
            "missing battery field: {key}"
        );
    }
    assert!(data["thermal"].get("battery_c").is_some());
    let typed: auriya::core::stats::StatsSnapshot = serde_json::from_value(data).unwrap();
    assert!(!typed.session.active);
}

async fn exchange(reader: &mut BufReader<UnixStream>, command: &[u8]) -> String {
    reader.get_mut().write_all(command).await.unwrap();
    read_line(reader).await
}

async fn read_line(reader: &mut BufReader<UnixStream>) -> String {
    let mut line = String::new();
    let count = tokio::time::timeout(Duration::from_secs(5), reader.read_line(&mut line))
        .await
        .expect("IPC response timed out")
        .unwrap();
    assert!(count > 0, "IPC closed before replying");
    line
}

#[tokio::test]
async fn concurrent_stats_and_ping_clients_complete_on_one_runtime_thread() {
    let ctx = context();
    let mut tasks = tokio::task::JoinSet::new();
    for index in 0..8 {
        let (client, server) = UnixStream::pair().unwrap();
        let server_ctx = Arc::clone(&ctx);
        tasks.spawn(async move { handle_client(server, server_ctx).await.unwrap() });
        tasks.spawn(async move {
            let mut reader = BufReader::new(client);
            assert_eq!(read_line(&mut reader).await, "OK AURIYA IPC\n");
            for _ in 0..10 {
                if index % 2 == 0 {
                    decode(&exchange(&mut reader, b"GET_STATS\n").await);
                } else {
                    assert_eq!(exchange(&mut reader, b"PING\n").await, "PONG\n");
                }
            }
            assert_eq!(exchange(&mut reader, b"QUIT\n").await, "BYE\n");
        });
    }
    while let Some(result) = tasks.join_next().await {
        result.unwrap();
    }
}

#[tokio::test]
async fn stats_stream_can_stop_and_resume_normal_commands() {
    let (client, server) = UnixStream::pair().unwrap();
    let server = tokio::spawn(handle_client(server, context()));
    let mut reader = BufReader::new(client);
    assert_eq!(read_line(&mut reader).await, "OK AURIYA IPC\n");
    assert_eq!(
        exchange(&mut reader, b"STREAM_STATS 200\n").await,
        "STREAM_START\n"
    );
    for _ in 0..3 {
        decode(&read_line(&mut reader).await);
    }
    assert_eq!(exchange(&mut reader, b"STOP\n").await, "STREAM_STOPPED\n");
    assert_eq!(exchange(&mut reader, b"PING\n").await, "PONG\n");
    decode(&exchange(&mut reader, b"GET_STATS\n").await);
    assert_eq!(exchange(&mut reader, b"QUIT\n").await, "BYE\n");
    server.await.unwrap().unwrap();
}

#[tokio::test]
async fn disconnected_stream_releases_its_client_handler() {
    let (client, server) = UnixStream::pair().unwrap();
    let server = tokio::spawn(handle_client(server, context()));
    let mut reader = BufReader::new(client);
    read_line(&mut reader).await;
    assert_eq!(
        exchange(&mut reader, b"STREAM_STATS 200\n").await,
        "STREAM_START\n"
    );
    decode(&read_line(&mut reader).await);
    drop(reader);
    tokio::time::timeout(Duration::from_secs(5), server)
        .await
        .unwrap()
        .unwrap()
        .unwrap();
}

#[tokio::test]
async fn stats_stream_quit_stops_streaming_and_allows_a_clean_close() {
    let (client, server) = UnixStream::pair().unwrap();
    let server = tokio::spawn(handle_client(server, context()));
    let mut reader = BufReader::new(client);
    read_line(&mut reader).await;
    assert_eq!(
        exchange(&mut reader, b"STREAM_STATS 200\n").await,
        "STREAM_START\n"
    );
    decode(&read_line(&mut reader).await);
    assert_eq!(exchange(&mut reader, b"QUIT\n").await, "STREAM_STOPPED\n");
    assert_eq!(exchange(&mut reader, b"QUIT\n").await, "BYE\n");
    server.await.unwrap().unwrap();
}

#[tokio::test]
async fn repeated_stats_requests_use_the_current_session() {
    let ctx = context();
    let (client, server) = UnixStream::pair().unwrap();
    let server = tokio::spawn(handle_client(server, Arc::clone(&ctx)));
    let mut reader = BufReader::new(client);
    read_line(&mut reader).await;
    let first = decode(&exchange(&mut reader, b"GET_STATS\n").await);
    assert!(first["session"]["pkg"].is_null());
    {
        let mut state = ctx.current_state.write().unwrap();
        state.pkg = Some("com.example.next".into());
        state.profile = ProfileMode::Performance;
        state.game_session = true;
    }
    let second = decode(&exchange(&mut reader, b"GET_STATS\n").await);
    assert_eq!(second["session"]["pkg"], "com.example.next");
    assert_eq!(second["session"]["profile"], "performance");
    assert_eq!(second["session"]["is_game"], true);
    assert_eq!(exchange(&mut reader, b"QUIT\n").await, "BYE\n");
    server.await.unwrap().unwrap();
}

#[test]
fn status_temperature_fields_keep_missing_values_and_wire_names() {
    let state = CurrentState {
        thermal_telemetry: Some(ThermalSnapshot {
            cpu_temp_c: Some(45.5),
            gpu_temp_c: None,
            throttling: None,
        }),
        ..CurrentState::default()
    };
    let status = auriya::daemon::context::format_telemetry(&state);
    assert!(status.contains("TEMP_CPU=45.5 TEMP_GPU=N/A TEMP_BAT="));
    assert_eq!(status.lines().count(), 1);
    assert!(auriya::daemon::context::format_telemetry(&CurrentState::default()).is_empty());
}
