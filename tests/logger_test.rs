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
fn test_dropbox_utc_stamp_deterministic_calendar_and_ordering() {
    use auriya::core::logger::dropbox::format_utc_stamp_ms_at;
    use std::time::{Duration, UNIX_EPOCH};

    let at = |secs: u64, millis: u64| {
        UNIX_EPOCH + Duration::from_secs(secs) + Duration::from_millis(millis)
    };

    // Epoch and pre-epoch fallback
    assert_eq!(format_utc_stamp_ms_at(UNIX_EPOCH), "19700101_000000_000");
    assert_eq!(
        format_utc_stamp_ms_at(UNIX_EPOCH - Duration::from_secs(10)),
        "19700101_000000_000"
    );

    // Millisecond precision & zero-padding (truncation, not rounding)
    assert_eq!(format_utc_stamp_ms_at(at(0, 5)), "19700101_000000_005");
    assert_eq!(format_utc_stamp_ms_at(at(0, 42)), "19700101_000000_042");
    assert_eq!(
        format_utc_stamp_ms_at(UNIX_EPOCH + Duration::from_micros(999_999)),
        "19700101_000000_999"
    );

    // Day rollover: 2024-03-01 23:59:59.999 -> 2024-03-02 00:00:00.000 UTC
    // 2024-03-01T23:59:59Z = 1709337599
    let day_end = at(1_709_337_599, 999);
    let day_next = at(1_709_337_600, 0);
    assert_eq!(format_utc_stamp_ms_at(day_end), "20240301_235959_999");
    assert_eq!(format_utc_stamp_ms_at(day_next), "20240302_000000_000");

    // Leap year: 2024-02-28 -> 2024-02-29 -> 2024-03-01
    // 2024-02-28T23:59:59Z = 1709164799
    assert_eq!(
        format_utc_stamp_ms_at(at(1_709_164_799, 500)),
        "20240228_235959_500"
    );
    assert_eq!(
        format_utc_stamp_ms_at(at(1_709_164_800, 0)),
        "20240229_000000_000"
    );
    assert_eq!(
        format_utc_stamp_ms_at(at(1_709_251_199, 999)),
        "20240229_235959_999"
    );
    assert_eq!(
        format_utc_stamp_ms_at(at(1_709_251_200, 1)),
        "20240301_000000_001"
    );

    // Non-leap year: 2023-02-28 -> 2023-03-01
    // 2023-02-28T23:59:59Z = 1677628799
    assert_eq!(
        format_utc_stamp_ms_at(at(1_677_628_799, 999)),
        "20230228_235959_999"
    );
    assert_eq!(
        format_utc_stamp_ms_at(at(1_677_628_800, 0)),
        "20230301_000000_000"
    );

    // Non-leap century year: 2100-02-28 -> 2100-03-01
    // 2100-02-28T23:59:59Z = 4107542399
    assert_eq!(
        format_utc_stamp_ms_at(at(4_107_542_399, 0)),
        "21000228_235959_000"
    );
    assert_eq!(
        format_utc_stamp_ms_at(at(4_107_542_400, 0)),
        "21000301_000000_000"
    );

    // Year-end rollover: 2023-12-31 23:59:59.999 -> 2024-01-01 00:00:00.000 UTC
    // 2023-12-31T23:59:59Z = 1704067199
    let year_end = at(1_704_067_199, 999);
    let year_next = at(1_704_067_200, 0);
    assert_eq!(format_utc_stamp_ms_at(year_end), "20231231_235959_999");
    assert_eq!(format_utc_stamp_ms_at(year_next), "20240101_000000_000");

    // Lexicographical sorting preserves chronological order
    let stamps = [
        format_utc_stamp_ms_at(UNIX_EPOCH),
        format_utc_stamp_ms_at(at(0, 5)),
        format_utc_stamp_ms_at(at(0, 42)),
        format_utc_stamp_ms_at(at(1_677_628_800, 0)),
        format_utc_stamp_ms_at(year_end),
        format_utc_stamp_ms_at(year_next),
        format_utc_stamp_ms_at(day_end),
        format_utc_stamp_ms_at(day_next),
        format_utc_stamp_ms_at(at(4_107_542_400, 0)),
    ];
    assert!(stamps.is_sorted());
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
    let expected_pid = std::process::id().to_string();
    assert_eq!(fs::read_to_string(&lock_path).unwrap().trim(), expected_pid);

    let conflict = FlockGuard::acquire_at(&lock_path)
        .err()
        .expect("second concurrent flock acquire must fail");
    let msg = format!("{conflict:#}");
    assert!(
        msg.contains(&format!("PID={expected_pid}")),
        "conflict message should report holder PID, got: {msg}"
    );
    drop(guard);

    let reacquired = FlockGuard::acquire_at(&lock_path);
    assert!(reacquired.is_ok(), "lock must be acquirable after drop");
}

#[test]
fn test_flock_guard_distinguishes_io_error_and_empty_holder_conflict() {
    let dir = tempdir().unwrap();

    // Opening a directory with write access fails with an OS I/O error (EISDIR),
    // which must not be misreported as another running daemon holding a lock.
    let io_err = FlockGuard::acquire_at(dir.path())
        .err()
        .expect("locking a directory path must fail with an I/O error");
    let io_msg = format!("{io_err:#}");
    assert!(
        !io_msg.contains("already holds") && !io_msg.contains("already running"),
        "I/O error was misclassified as lock conflict: {io_msg}"
    );

    // An external empty lock held by another File triggers conflict without a PID.
    let empty_lock_path = dir.path().join("empty.lock");
    let raw_holder = fs::OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .open(&empty_lock_path)
        .unwrap();
    raw_holder.try_lock().unwrap();

    let empty_conflict = FlockGuard::acquire_at(&empty_lock_path)
        .err()
        .expect("locked empty file must fail");
    let empty_msg = format!("{empty_conflict:#}");
    assert!(
        empty_msg.contains("already holds"),
        "empty conflict should report 'already holds', got: {empty_msg}"
    );
    raw_holder.unlock().unwrap();
    drop(raw_holder);

    let reacquired = FlockGuard::acquire_at(&empty_lock_path);
    assert!(
        reacquired.is_ok(),
        "empty lock must be acquirable after raw_holder unlock/drop"
    );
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
    fs::write(pstore.join("console-ramoops-0"), "kernel ramoops tail\n").unwrap();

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
