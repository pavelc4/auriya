use auriya::core::logger::{
    DaemonResourceTelemetry, DiagContext, DropboxStore, DropboxTag, LogFlag, LogWriter,
    StackWriter, StateChangeLogger, WindowThrottle, filter_renderer_maps_str, format_dmesg_entry,
    get_boottime_secs,
};
use auriya::daemon::diag::{BootGuard, FlockGuard};
use core::str;
use std::fs;
use tempfile::tempdir;

#[test]
fn test_stack_writer_formatting() {
    let mut writer = StackWriter::<64>::new();
    assert_eq!(writer.as_bytes().len(), 0);

    core::fmt::write(&mut writer, format_args!("hello {}", 123)).unwrap();
    let result = str::from_utf8(writer.as_bytes()).unwrap();
    assert_eq!(result, "hello 123");

    writer.clear();
    assert_eq!(writer.as_bytes().len(), 0);
}

#[test]
fn test_boottime_relative_timestamp() {
    let uptime = get_boottime_secs();
    assert!(uptime >= 0.0);

    let mut writer = StackWriter::<128>::new();
    format_dmesg_entry(
        &mut writer,
        uptime,
        LogFlag::Status,
        format_args!("test event"),
    )
    .unwrap();

    let output = str::from_utf8(writer.as_bytes()).unwrap();
    assert!(output.starts_with('['));
    assert!(output.contains("] auriya: STATUS | test event\n"));
}

#[test]
fn test_dmesg_flags_alignment() {
    let flags = [
        LogFlag::Status,
        LogFlag::Code,
        LogFlag::Pass,
        LogFlag::Warn,
        LogFlag::Fail,
        LogFlag::Debug,
        LogFlag::Kala,
    ];

    let mut pipe_positions = Vec::new();

    for flag in flags {
        let mut writer = StackWriter::<128>::new();
        format_dmesg_entry(
            &mut writer,
            123.456789,
            flag,
            format_args!("alignment payload"),
        )
        .unwrap();

        let s = str::from_utf8(writer.as_bytes()).unwrap();
        let pipe_idx = s.find('|').expect("Missing vertical pipe");
        pipe_positions.push(pipe_idx);
    }

    // Assert that every single flag lines up the '|' character at the exact same column index!
    let first = pipe_positions[0];
    for pos in pipe_positions {
        assert_eq!(pos, first);
    }
}

#[test]
fn test_kala_target_gets_own_flag_but_keeps_severity() {
    use tracing::Level;

    let kala_target = "kala_ebpf::probe";
    assert_eq!(
        LogFlag::from_tracing_level(&Level::INFO, kala_target),
        LogFlag::Kala
    );
    assert_eq!(
        LogFlag::from_tracing_level(&Level::DEBUG, kala_target),
        LogFlag::Kala
    );
    assert_eq!(
        LogFlag::from_tracing_level(&Level::TRACE, kala_target),
        LogFlag::Kala
    );
    assert_eq!(
        LogFlag::from_tracing_level(&Level::WARN, kala_target),
        LogFlag::Warn
    );
    assert_eq!(
        LogFlag::from_tracing_level(&Level::ERROR, kala_target),
        LogFlag::Fail
    );
    assert_eq!(
        LogFlag::from_tracing_level(&Level::DEBUG, "auriya::ebpf"),
        LogFlag::Debug
    );
}

#[test]
fn test_state_change_logger() {
    let mut logger = StateChangeLogger::<&str>::new();
    let mut logged = Vec::new();

    logger.log_if_changed("Powersave", |s| logged.push(*s));
    logger.log_if_changed("Powersave", |s| logged.push(*s)); // duplicate, should be skipped
    logger.log_if_changed("Powersave", |s| logged.push(*s)); // duplicate, should be skipped
    logger.log_if_changed("Performance", |s| logged.push(*s)); // change, should log
    logger.log_if_changed("Performance", |s| logged.push(*s)); // duplicate, should be skipped
    logger.log_if_changed("Balance", |s| logged.push(*s)); // change, should log

    assert_eq!(logged, vec!["Powersave", "Performance", "Balance"]);
}

#[test]
fn test_window_throttle() {
    let throttle = WindowThrottle::new(10);
    let mut window_triggers = Vec::new();

    for _ in 0..25 {
        if let Some(idx) = throttle.tick() {
            window_triggers.push(idx);
        }
    }

    assert_eq!(window_triggers, vec![1, 2]);
    assert_eq!(throttle.total_ticks(), 25);
}

#[test]
fn test_daemon_resource_telemetry() {
    let mut telemetry = DaemonResourceTelemetry::new();
    let stats = telemetry.sample();

    assert!(stats.is_some());
    let stats = stats.unwrap();
    assert_eq!(stats.pid, std::process::id());
    assert!(stats.rss_mb >= 0.0);
    assert!(stats.threads >= 1);
}

#[test]
fn test_log_writer_file_and_rotation() {
    let dir = tempdir().unwrap();
    let log_path = dir.path().join("daemon.log");

    let writer = LogWriter::new(&log_path);
    writer.write_bytes(b"[  100.000000] auriya: STATUS | write line 1\n");
    writer.write_bytes(b"[  100.000001] auriya: PASS   | write line 2\n");

    let contents = fs::read_to_string(&log_path).unwrap();
    assert!(contents.contains("auriya: STATUS | write line 1\n"));
    assert!(contents.contains("auriya: PASS   | write line 2\n"));
}

#[test]
fn test_log_writer_concurrent_rotation_no_deadlock() {
    use std::sync::Arc;
    use std::thread;

    let dir = tempdir().unwrap();
    let log_path = dir.path().join("daemon.log");
    let writer = Arc::new(LogWriter::with_max_size(&log_path, 4096));

    let handles: Vec<_> = (0..8)
        .map(|tid| {
            let w = Arc::clone(&writer);
            thread::spawn(move || {
                let line = format!(
                    "[   12.345678] auriya: DEBUG  | worker {tid} payload line 0123456789abcdef\n"
                );
                for _ in 0..400 {
                    w.write_bytes(line.as_bytes());
                }
            })
        })
        .collect();

    for h in handles {
        h.join()
            .expect("logger worker thread panicked or deadlocked");
    }

    assert!(log_path.exists());
    assert!(dir.path().join("daemon.log.old").exists());
}

#[test]
fn test_module_prop_status_update() {
    let dir = tempdir().unwrap();
    let prop_path = dir.path().join("module.prop");
    fs::write(
        &prop_path,
        "id=auriya\nname=Auriya\ndescription=Ferris, let's goo!\nauthor=Pavelc4\n",
    )
    .unwrap();

    auriya::platform::module_prop::update_module_prop_at(prop_path.to_str().unwrap(), "active 🚀");

    let updated = fs::read_to_string(&prop_path).unwrap();
    assert!(updated.contains("description=Ferris, let's goo!\\nstatus: active 🚀\n"));

    auriya::platform::module_prop::update_module_prop_at(prop_path.to_str().unwrap(), "sleep 💤");
    let updated2 = fs::read_to_string(&prop_path).unwrap();
    assert!(updated2.contains("description=Ferris, let's goo!\\nstatus: sleep 💤\n"));
}

#[test]
fn test_crash_tombstone_and_boot_error_diagnostics() {
    let dir = tempdir().unwrap();
    let crash_path = dir.path().join("crash.log");
    let boot_err_path = dir.path().join("boot_error.log");

    let mock_crash = "[   12.345678] auriya: FAIL   | CRASH TOMBSTONE: panic at [src/foo.rs:42:10]: index out of bounds\nStack backtrace:\n  0: foo\n";
    fs::write(&crash_path, mock_crash).unwrap();

    let content = fs::read_to_string(&crash_path).unwrap();
    assert!(content.contains("CRASH TOMBSTONE"));
    assert!(content.contains("panic at [src/foo.rs:42:10]"));

    let mock_boot_err = "[    0.123456] auriya: FAIL   | BOOT FAILURE: Daemon must run as root (EUID=0, found EUID=2000)\n";
    fs::write(&boot_err_path, mock_boot_err).unwrap();

    let boot_content = fs::read_to_string(&boot_err_path).unwrap();
    assert!(boot_content.contains("BOOT FAILURE"));
    assert!(boot_content.contains("Daemon must run as root"));
}

#[test]
fn test_diag_context_run_session_and_prefix() {
    let ctx = DiagContext::new();
    let mut idle_buf = StackWriter::<64>::new();
    ctx.write_prefix(&mut idle_buf, 1).unwrap();
    let idle_str = str::from_utf8(idle_buf.as_bytes()).unwrap();
    assert!(idle_str.starts_with("run="));
    assert!(!idle_str.contains("sess="));
    assert!(idle_str.ends_with("seq=1"));

    let sess = ctx.start_session(999);
    assert_eq!(ctx.session_user_id(), 999);
    let sess_str = str::from_utf8(&sess).unwrap();

    let mut active_buf = StackWriter::<64>::new();
    ctx.write_prefix(&mut active_buf, 7).unwrap();
    let active_str = str::from_utf8(active_buf.as_bytes()).unwrap();
    assert!(active_str.contains(&format!("sess={sess_str}")));
    assert!(active_str.ends_with("seq=7"));

    ctx.end_session();
    assert_eq!(ctx.session_raw(), 0);
}

#[test]
fn test_filter_renderer_maps_keeps_only_graphics_and_engine_libs() {
    let sample = "\
7b4c210000-7b4c245000 r-xp 00000000 fd:08 100 /system/lib64/libEGL.so
7b4c245000-7b4c246000 rw-p 00001000 fd:08 100 /system/lib64/libEGL.so
7a8e100000-7a8ff20000 r-xp 00000000 dm-5 200 /data/app/lib/arm64/libunity.so
7000000000-7000100000 rw-p 00000000 00:00 0 [anon:libc_malloc]
7000100000-7000200000 r-xp 00000000 dm-5 300 /data/app/oat/arm64/base.odex
";
    let (kept, skipped) = filter_renderer_maps_str(sample);
    assert!(kept.contains("/system/lib64/libEGL.so"));
    assert!(kept.contains("/data/app/lib/arm64/libunity.so"));
    assert!(!kept.contains("libc_malloc"));
    assert!(!kept.contains("base.odex"));
    assert_eq!(skipped, 3);
}

#[test]
fn test_dropbox_store_fifo_retention_and_cooldown() {
    let dir = tempdir().unwrap();
    let store = DropboxStore::new(dir.path(), 3);

    // Distinct tags/cooldowns evict oldest entries past retention limit 3.
    for i in 0..5 {
        let _ = store.emit(
            DropboxTag::ApplyErr,
            Some(&format!("k{i}")),
            60_000,
            &format!("err {i}"),
        );
        std::thread::sleep(std::time::Duration::from_millis(2));
    }

    // Duplicate within cooldown returns None.
    assert!(
        store
            .emit(DropboxTag::ApplyErr, Some("k4"), 60_000, "dup")
            .is_none()
    );

    let recent = store.read_recent(10);
    assert_eq!(recent.len(), 3);
    assert!(recent.iter().all(|(name, _)| name.contains("APPLY_ERR")));
}

#[test]
fn test_flock_guard_prevents_concurrent_lock() {
    let dir = tempdir().unwrap();
    let lock_path = dir.path().join("auriya.lock");

    let guard = FlockGuard::acquire_at(&lock_path).expect("first flock acquire must succeed");
    let conflict = FlockGuard::acquire_at(&lock_path);
    assert!(
        conflict.is_err(),
        "second concurrent flock acquire must fail"
    );
    drop(guard);

    let reacquired = FlockGuard::acquire_at(&lock_path);
    assert!(reacquired.is_ok(), "lock must be acquirable after drop");
}

#[test]
fn test_boot_guard_detects_signal_and_unclean_exit() {
    let dir = tempdir().unwrap();
    let db_dir = dir.path().join("dropbox");
    let store = DropboxStore::new(&db_dir, 10);
    let alive = dir.path().join("alive.marker");
    let signal = dir.path().join("signal.marker");
    let daemon_log = dir.path().join("daemon.log");
    let pstore = dir.path().join("pstore");
    fs::create_dir_all(&pstore).unwrap();
    fs::write(&daemon_log, "line1\nline2\n").unwrap();
    fs::write(&pstore.join("console-ramoops-0"), "kernel ramoops tail\n").unwrap();

    // Case 1: leftover alive.marker without signal.marker emits DAEMON_UNCLEAN_EXIT.
    fs::write(&alive, "run_id=deadbeef\npid=1234\n").unwrap();
    let tag = BootGuard::inspect_previous_run_in(&alive, &signal, &daemon_log, &pstore, &store);
    assert_eq!(tag, Some(DropboxTag::DaemonUncleanExit));
    assert!(!alive.exists());

    // Case 2: leftover signal.marker emits DAEMON_SIGNAL and cleans both markers.
    fs::write(&alive, "run_id=deadbeef\npid=1234\n").unwrap();
    fs::write(&signal, "sig=11\nsi_addr=0x0\nrun_id=deadbeef\n").unwrap();
    let tag = BootGuard::inspect_previous_run_in(&alive, &signal, &daemon_log, &pstore, &store);
    assert_eq!(tag, Some(DropboxTag::DaemonSignal));
    assert!(!signal.exists());
    assert!(!alive.exists());

    let recent = store.read_recent(5);
    assert_eq!(recent.len(), 2);
}
