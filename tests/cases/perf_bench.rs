//! Release-mode microbenchmarks covering Auriya's hot paths:
//! - `/proc/stat` parsing (`StackAllocator` + streaming fold vs legacy `HashMap` + `Vec`)
//! - `StackAllocator<1024>` vs `Global` scratch allocation latency
//! - `/proc/<pid>/cmdline`, sysfs FPS, and `SystemStatus` parsing speed
//! - `SystemStatusCache` (`read_unpoison` / `write_unpoison`) read/write & contention throughput
//! - `FrameBuffer::push`, `DropGuard` sconfig write, and async IPC Unix socket latency
//!
//! Run with:
//! `cargo test --release --target x86_64-unknown-linux-gnu --test tests cases::perf_bench -- --nocapture`

use auriya::core::alloc::StackAllocator;
use auriya::core::config::gamelist::GameList;
use auriya::core::fas::buffer::{FrameBuffer, TargetFps};
use auriya::core::fps::sysfs::parse_sysfs_fps;
use auriya::core::profile::ProfileMode;
use auriya::core::status::cache::SystemStatusCache;
use auriya::core::status::snapshot::SystemStatus;
use auriya::core::telemetry::cpu::CpuCollector;
use auriya::daemon::context::DaemonContext;
use auriya::daemon::ipc::handle_client;
use auriya::daemon::ipc::types::LogLevelCmd;
use auriya::daemon::state::CurrentState;
use auriya::platform::common::procfs::parse_package_from_cmdline;
use auriya::platform::display::DisplayMode;
use auriya::platform::thermal::sconfig::write_sconfig_to;
use std::collections::HashMap;
use std::hint::black_box;
use std::os::unix::fs::PermissionsExt;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, RwLock};
use std::time::{Duration, Instant};
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
use tokio::net::{UnixListener, UnixStream};

#[cfg(not(debug_assertions))]
const PARSE_ITERS: usize = 200_000;
#[cfg(debug_assertions)]
const PARSE_ITERS: usize = 2_000;

#[cfg(not(debug_assertions))]
const STAT_ITERS: usize = 50_000;
#[cfg(debug_assertions)]
const STAT_ITERS: usize = 1_000;

#[cfg(not(debug_assertions))]
const IPC_ITERS: usize = 2_000;
#[cfg(debug_assertions)]
const IPC_ITERS: usize = 100;

const PROC_STAT_A: &str = "\
cpu  1000 100 500 8000 200 0 10 0 0 0
cpu0 120 10 60 1000 20 0 1 0 0 0
cpu1 120 10 60 1000 20 0 1 0 0 0
cpu2 120 10 60 1000 20 0 1 0 0 0
cpu3 120 10 60 1000 20 0 1 0 0 0
cpu4 130 15 65 1000 30 0 2 0 0 0
cpu5 130 15 65 1000 30 0 2 0 0 0
cpu6 130 15 65 1000 30 0 2 0 0 0
cpu7 130 15 65 1000 30 0 2 0 0 0
intr 12345
";

const PROC_STAT_B: &str = "\
cpu  1500 100 700 8300 200 0 10 0 0 0
cpu0 180 10 85 1040 20 0 1 0 0 0
cpu1 180 10 85 1040 20 0 1 0 0 0
cpu2 180 10 85 1040 20 0 1 0 0 0
cpu3 180 10 85 1040 20 0 1 0 0 0
cpu4 195 15 90 1035 30 0 2 0 0 0
cpu5 195 15 90 1035 30 0 2 0 0 0
cpu6 195 15 90 1035 30 0 2 0 0 0
cpu7 195 15 90 1035 30 0 2 0 0 0
intr 12999
";

/// Legacy `/proc/stat` parser baseline (pre-StackAllocator) kept strictly inside
/// the benchmark to quantify the speedup of the zero-alloc streaming parser.
fn legacy_parse_proc_stat(
    content: &str,
    prev: &mut HashMap<usize, (u64, u64)>,
) -> (f32, HashMap<usize, f32>) {
    let mut total_load = 0.0f32;
    let mut core_map = HashMap::new();
    for line in content.lines() {
        if let Some(rest) = line.strip_prefix("cpu ") {
            let parts: Vec<&str> = rest.split_whitespace().collect();
            let total: u64 = parts.iter().filter_map(|s| s.parse::<u64>().ok()).sum();
            let idle: u64 = parts
                .get(3)
                .and_then(|s| s.parse::<u64>().ok())
                .unwrap_or(0)
                + parts
                    .get(4)
                    .and_then(|s| s.parse::<u64>().ok())
                    .unwrap_or(0);
            total_load = (total.saturating_sub(idle)) as f32;
        } else if let Some(rest) = line.strip_prefix("cpu") {
            let mut iter = rest.split_whitespace();
            let Some(core_id) = iter.next().and_then(|s| s.parse::<usize>().ok()) else {
                continue;
            };
            let parts: Vec<&str> = iter.collect();
            let total: u64 = parts.iter().filter_map(|s| s.parse::<u64>().ok()).sum();
            let idle: u64 = parts
                .get(3)
                .and_then(|s| s.parse::<u64>().ok())
                .unwrap_or(0)
                + parts
                    .get(4)
                    .and_then(|s| s.parse::<u64>().ok())
                    .unwrap_or(0);
            let pair = prev.entry(core_id).or_default();
            if pair.0 > 0 {
                let d_total = total.saturating_sub(pair.0);
                let d_idle = idle.saturating_sub(pair.1);
                if d_total > 0 {
                    core_map.insert(
                        core_id,
                        (100.0 * (d_total.saturating_sub(d_idle)) as f32 / d_total as f32)
                            .clamp(0.0, 100.0),
                    );
                }
            }
            *pair = (total, idle);
        } else {
            break;
        }
    }
    (total_load, core_map)
}

fn measure_ns_per_op(iters: usize, mut f: impl FnMut(usize)) -> f64 {
    // Warmup
    for i in 0..(iters / 20).max(16) {
        f(i);
    }
    let start = Instant::now();
    for i in 0..iters {
        f(i);
    }
    start.elapsed().as_nanos() as f64 / iters as f64
}

fn percentile(sorted: &[u64], pct: f64) -> u64 {
    if sorted.is_empty() {
        return 0;
    }
    let idx = ((sorted.len() - 1) as f64 * pct).round() as usize;
    sorted[idx.min(sorted.len() - 1)]
}

#[test]
fn bench_parsing_alloc_and_locks() {
    let mut collector = CpuCollector::default();
    let new_stat_ns = measure_ns_per_op(STAT_ITERS, |i| {
        let scratch = StackAllocator::<1024>::new();
        let mut core_loads = Vec::with_capacity_in(16, &scratch);
        let sample = if i % 2 == 0 { PROC_STAT_A } else { PROC_STAT_B };
        let total = collector.compute_loads_from_str(black_box(sample), &mut core_loads);
        black_box((total, core_loads.len()));
    });

    let mut legacy_prev = HashMap::new();
    let legacy_stat_ns = measure_ns_per_op(STAT_ITERS, |i| {
        let sample = if i % 2 == 0 { PROC_STAT_A } else { PROC_STAT_B };
        let res = legacy_parse_proc_stat(black_box(sample), &mut legacy_prev);
        black_box(res);
    });

    let stack_alloc_ns = measure_ns_per_op(PARSE_ITERS, |i| {
        let scratch = StackAllocator::<512>::new();
        let mut v: Vec<(usize, f32), _> = Vec::with_capacity_in(16, &scratch);
        for c in 0..8usize {
            v.push((c, (i & 63) as f32));
        }
        black_box(v.as_slice());
    });

    let global_alloc_ns = measure_ns_per_op(PARSE_ITERS, |i| {
        let mut v: Vec<(usize, f32)> = Vec::with_capacity(16);
        for c in 0..8usize {
            v.push((c, (i & 63) as f32));
        }
        black_box(v.as_slice());
    });

    let cmdline_samples: [&[u8]; 3] = [
        b"com.mobile.legends:UnityKillsMe\0--flag\0",
        b"com.miHoYo.GenshinImpact\0",
        b"<pre-initialized>\0",
    ];
    let cmdline_ns = measure_ns_per_op(PARSE_ITERS, |i| {
        let parsed = parse_package_from_cmdline(black_box(cmdline_samples[i % 3]));
        black_box(parsed);
    });

    let fps_samples = [
        "120.0\n",
        "fps: 117.7 duration:1000000 frame_count:118",
        "FPS: 59.8",
    ];
    let sysfs_fps_ns = measure_ns_per_op(PARSE_ITERS, |i| {
        let fps = parse_sysfs_fps(black_box(fps_samples[i % 3]));
        black_box(fps);
    });

    let status_raw =
        b"focused_app com.mobile.legends 4242 10123\nscreen_awake 1\nbattery_saver 0\nzen_mode 0\n";
    let status_parse_ns = measure_ns_per_op(PARSE_ITERS, |_| {
        let parsed = SystemStatus::parse(black_box(status_raw));
        black_box(parsed);
    });

    let mut fb = FrameBuffer::new(TargetFps::Single(120));
    let frame_push_ns = measure_ns_per_op(PARSE_ITERS, |i| {
        fb.push(black_box(Duration::from_micros(8333 + (i % 7) as u64)));
    });

    let cache = SystemStatusCache::new();
    cache.store(SystemStatus::parse(status_raw));
    let cache_read_ns = measure_ns_per_op(PARSE_ITERS, |_| {
        black_box(cache.focused_pid());
    });

    // 8-thread concurrent read/write contention benchmark on SystemStatusCache
    let shared_cache = Arc::new(cache);
    let running = Arc::new(AtomicBool::new(true));
    let ops = Arc::new(std::sync::atomic::AtomicU64::new(0));
    let mut handles = Vec::new();
    let contend_start = Instant::now();
    for tid in 0..8usize {
        let c = Arc::clone(&shared_cache);
        let r = Arc::clone(&running);
        let o = Arc::clone(&ops);
        handles.push(std::thread::spawn(move || {
            let mut local = 0u64;
            while r.load(Ordering::Relaxed) {
                if tid == 0 && local.is_multiple_of(256) {
                    c.store(SystemStatus {
                        focused_app: Some("com.mobile.legends".into()),
                        focused_pid: Some(4242),
                        screen_awake: Some(true),
                        battery_saver: Some(false),
                        ..Default::default()
                    });
                } else {
                    black_box(c.focused_pid());
                    black_box(c.is_floating());
                }
                local += 1;
            }
            o.fetch_add(local, Ordering::Relaxed);
        }));
    }
    std::thread::sleep(Duration::from_millis(200));
    running.store(false, Ordering::Relaxed);
    for h in handles {
        h.join().unwrap();
    }
    let contend_secs = contend_start.elapsed().as_secs_f64();
    let contend_ops_sec = ops.load(Ordering::Relaxed) as f64 / contend_secs;

    // DropGuard sconfig write latency on tmpfs
    let dir = tempfile::tempdir().unwrap();
    let node = dir.path().join("sconfig");
    std::fs::write(&node, "11").unwrap();
    std::fs::set_permissions(&node, std::fs::Permissions::from_mode(0o444)).unwrap();
    let sconfig_ns = measure_ns_per_op(200, |i| {
        write_sconfig_to(&node, if i % 2 == 0 { 2 } else { 11 }).unwrap();
    });

    let mode = if cfg!(debug_assertions) {
        "debug"
    } else {
        "release"
    };
    println!("\nAuriya Perf Benchmark ({mode})");
    println!(
        "  /proc/stat (StackAllocator+stream): {:8.1} ns/op  ({:.2}x faster vs legacy {:8.1} ns/op)",
        new_stat_ns,
        legacy_stat_ns / new_stat_ns,
        legacy_stat_ns
    );
    println!(
        "  Scratch Vec<16> (StackAllocator)  : {:8.1} ns/op  ({:.2}x faster vs Global {:8.1} ns/op)",
        stack_alloc_ns,
        global_alloc_ns / stack_alloc_ns,
        global_alloc_ns
    );
    println!(
        "  parse_package_from_cmdline        : {:8.1} ns/op",
        cmdline_ns
    );
    println!(
        "  parse_sysfs_fps                   : {:8.1} ns/op",
        sysfs_fps_ns
    );
    println!(
        "  SystemStatus::parse               : {:8.1} ns/op",
        status_parse_ns
    );
    println!(
        "  FrameBuffer::push                 : {:8.1} ns/op  ({:.2}M frames/sec)",
        frame_push_ns,
        1_000.0 / frame_push_ns
    );
    println!(
        "  SystemStatusCache::focused_pid    : {:8.1} ns/op",
        cache_read_ns
    );
    println!(
        "  SystemStatusCache 8-thr contention: {:8.2} M ops/sec",
        contend_ops_sec / 1_000_000.0
    );
    println!(
        "  write_sconfig_to (DropGuard tmpfs): {:8.1} us/op",
        sconfig_ns / 1_000.0
    );

    assert!(new_stat_ns > 0.0);
    assert!(contend_ops_sec > 10_000.0);
}

#[tokio::test]
async fn bench_ipc_and_watch_dispatch_latency() {
    let ctx = Arc::new(DaemonContext {
        enabled: Arc::new(AtomicBool::new(true)),
        shared_config: Arc::new(RwLock::new(Arc::new(GameList::default()))),
        override_foreground: Arc::new(RwLock::new(None)),
        current_state: Arc::new(RwLock::new(CurrentState::default())),
        balance_governor: Arc::new(RwLock::new("schedutil".to_string())),
        active_mode: Arc::new(RwLock::new(ProfileMode::Balance)),
        dnd_default: false,
        current_log_level: Arc::new(RwLock::new(LogLevelCmd::Info)),
        supported_modes: Arc::new(vec![DisplayMode {
            id: 1,
            width: 1080,
            height: 2400,
            fps: 120.0,
        }]),
        profile_lock: Arc::new(Mutex::new(())),
        fas_controller: None,
        reload_handle: None,
        start_time: Instant::now(),
    });

    // 1. Event-driven tokio::sync::watch dispatch latency (foreground callback -> loop wakeup)
    let (tx, mut rx) = tokio::sync::watch::channel(0u64);
    let mut watch_lat_ns = Vec::with_capacity(IPC_ITERS);
    for seq in 1..=(IPC_ITERS as u64) {
        let t0 = Instant::now();
        tx.send_replace(seq);
        rx.changed().await.unwrap();
        let v = *rx.borrow_and_update();
        black_box(v);
        watch_lat_ns.push(t0.elapsed().as_nanos() as u64);
    }
    watch_lat_ns.sort_unstable();

    // 2. Unix Domain Socket IPC roundtrip latency (PING + STATUS)
    let dir = tempfile::tempdir().unwrap();
    let sock_path = dir.path().join("auriya_bench.sock");
    let listener = UnixListener::bind(&sock_path).unwrap();
    let server_running = Arc::new(AtomicBool::new(true));
    let s_run = Arc::clone(&server_running);
    let s_ctx = Arc::clone(&ctx);
    let server = tokio::spawn(async move {
        while s_run.load(Ordering::Acquire) {
            tokio::select! {
                Ok((stream, _)) = listener.accept() => {
                    let c = Arc::clone(&s_ctx);
                    tokio::spawn(async move {
                        let _ = handle_client(stream, c).await;
                    });
                }
                _ = tokio::time::sleep(Duration::from_millis(5)) => {}
            }
        }
    });

    let mut ipc_ping_us = Vec::with_capacity(IPC_ITERS);
    for _ in 0..IPC_ITERS {
        let t0 = Instant::now();
        let stream = UnixStream::connect(&sock_path).await.unwrap();
        let (r, mut w) = stream.into_split();
        let mut reader = BufReader::new(r);
        let mut banner = String::new();
        reader.read_line(&mut banner).await.unwrap();
        assert_eq!(banner.trim(), "OK AURIYA IPC");
        w.write_all(b"PING\n").await.unwrap();
        let mut line = String::new();
        reader.read_line(&mut line).await.unwrap();
        assert_eq!(line.trim(), "PONG");
        ipc_ping_us.push(t0.elapsed().as_micros() as u64);
    }
    ipc_ping_us.sort_unstable();

    // Persistent-connection IPC roundtrip (PING + STATUS without reconnect overhead)
    let stream = UnixStream::connect(&sock_path).await.unwrap();
    let (r, mut w) = stream.into_split();
    let mut reader = BufReader::new(r);
    let mut banner = String::new();
    reader.read_line(&mut banner).await.unwrap();
    let mut ipc_reused_us = Vec::with_capacity(IPC_ITERS);
    for _ in 0..IPC_ITERS {
        let t0 = Instant::now();
        w.write_all(b"STATUS\n").await.unwrap();
        let mut line = String::new();
        reader.read_line(&mut line).await.unwrap();
        assert!(line.contains("ENABLED="));
        ipc_reused_us.push(t0.elapsed().as_micros() as u64);
    }
    ipc_reused_us.sort_unstable();

    server_running.store(false, Ordering::Release);
    let _ = server.await;

    println!(
        "\nAsync & IPC Latency ({} iters)\n  watch dispatch       : p50={} ns | p95={} ns | p99={} ns\n  UDS IPC connect+PING : p50={} us | p95={} us | p99={} us\n  UDS IPC reused STATUS: p50={} us | p95={} us | p99={} us\n",
        IPC_ITERS,
        percentile(&watch_lat_ns, 0.50),
        percentile(&watch_lat_ns, 0.95),
        percentile(&watch_lat_ns, 0.99),
        percentile(&ipc_ping_us, 0.50),
        percentile(&ipc_ping_us, 0.95),
        percentile(&ipc_ping_us, 0.99),
        percentile(&ipc_reused_us, 0.50),
        percentile(&ipc_reused_us, 0.95),
        percentile(&ipc_reused_us, 0.99),
    );
}

fn run_runtime_concurrency_workload(worker_threads: Option<usize>) -> (f64, u64, u64, u64, usize) {
    let mut builder = tokio::runtime::Builder::new_multi_thread();
    builder.enable_all();
    if let Some(n) = worker_threads {
        builder.worker_threads(n);
    }
    let rt = builder.build().unwrap();
    let effective_workers = rt.metrics().num_workers();

    let (throughput, p50, p95, p99) = rt.block_on(async {
        let ctx = Arc::new(DaemonContext {
            enabled: Arc::new(AtomicBool::new(true)),
            shared_config: Arc::new(RwLock::new(Arc::new(GameList::default()))),
            override_foreground: Arc::new(RwLock::new(None)),
            current_state: Arc::new(RwLock::new(CurrentState::default())),
            balance_governor: Arc::new(RwLock::new("schedutil".to_string())),
            active_mode: Arc::new(RwLock::new(ProfileMode::Balance)),
            dnd_default: false,
            current_log_level: Arc::new(RwLock::new(LogLevelCmd::Info)),
            supported_modes: Arc::new(vec![DisplayMode {
                id: 1,
                width: 1080,
                height: 2400,
                fps: 120.0,
            }]),
            profile_lock: Arc::new(Mutex::new(())),
            fas_controller: None,
            reload_handle: None,
            start_time: Instant::now(),
        });

        let dir = tempfile::tempdir().unwrap();
        let sock_path = dir.path().join("auriya_rt_bench.sock");
        let listener = UnixListener::bind(&sock_path).unwrap();
        let server_running = Arc::new(AtomicBool::new(true));
        let s_run = Arc::clone(&server_running);
        let s_ctx = Arc::clone(&ctx);
        let server = tokio::spawn(async move {
            while s_run.load(Ordering::Acquire) {
                tokio::select! {
                    Ok((stream, _)) = listener.accept() => {
                        let c = Arc::clone(&s_ctx);
                        tokio::spawn(async move {
                            let _ = handle_client(stream, c).await;
                        });
                    }
                    _ = tokio::time::sleep(Duration::from_millis(5)) => {}
                }
            }
        });

        // 8 parallel IPC clients each issuing STATUS bursts over persistent connections
        // plus 4 background async CPU/watch tasks simulating FAS + callback traffic.
        let clients = 8usize;
        let reqs_per_client = if cfg!(debug_assertions) { 50 } else { 400 };
        let bg_running = Arc::new(AtomicBool::new(true));
        let mut bg_handles = Vec::new();
        for _ in 0..4 {
            let r = Arc::clone(&bg_running);
            bg_handles.push(tokio::spawn(async move {
                let mut acc = 0u64;
                while r.load(Ordering::Relaxed) {
                    for k in 0..256u64 {
                        acc = acc.wrapping_add(black_box(k));
                    }
                    tokio::task::yield_now().await;
                }
                black_box(acc);
            }));
        }

        let t_total = Instant::now();
        let mut client_handles = Vec::with_capacity(clients);
        for _ in 0..clients {
            let path = sock_path.clone();
            client_handles.push(tokio::spawn(async move {
                let stream = UnixStream::connect(&path).await.unwrap();
                let (r, mut w) = stream.into_split();
                let mut reader = BufReader::new(r);
                let mut buf = String::new();
                reader.read_line(&mut buf).await.unwrap();
                let mut lats = Vec::with_capacity(reqs_per_client);
                for _ in 0..reqs_per_client {
                    buf.clear();
                    let t0 = Instant::now();
                    w.write_all(b"STATUS\n").await.unwrap();
                    reader.read_line(&mut buf).await.unwrap();
                    assert!(buf.contains("ENABLED="));
                    lats.push(t0.elapsed().as_micros() as u64);
                }
                lats
            }));
        }

        let mut all_lats = Vec::with_capacity(clients * reqs_per_client);
        for h in client_handles {
            all_lats.extend(h.await.unwrap());
        }
        let elapsed = t_total.elapsed().as_secs_f64();

        bg_running.store(false, Ordering::Relaxed);
        for h in bg_handles {
            let _ = h.await;
        }
        server_running.store(false, Ordering::Release);
        let _ = server.await;

        all_lats.sort_unstable();
        let throughput = (clients * reqs_per_client) as f64 / elapsed;
        (
            throughput,
            percentile(&all_lats, 0.50),
            percentile(&all_lats, 0.95),
            percentile(&all_lats, 0.99),
        )
    });

    (throughput, p50, p95, p99, effective_workers)
}

#[test]
fn bench_runtime_2_threads_vs_auto_multithread() {
    let (tp_2, p50_2, p95_2, p99_2, w2) = run_runtime_concurrency_workload(Some(2));
    let (tp_auto, p50_a, p95_a, p99_a, w_auto) = run_runtime_concurrency_workload(None);

    println!(
        "\nTokio Runtime Comparison (8 concurrent IPC clients + 4 async tasks)\n  worker_threads={w2:<2} (pinned) : {:9.0} req/s | p50={p50_2} us | p95={p95_2} us | p99={p99_2} us\n  worker_threads={w_auto:<2} (auto)   : {:9.0} req/s | p50={p50_a} us | p95={p95_a} us | p99={p99_a} us ({:.2}x throughput)\n",
        tp_2,
        tp_auto,
        tp_auto / tp_2
    );

    assert!(tp_2 > 0.0 && tp_auto > 0.0);
}
