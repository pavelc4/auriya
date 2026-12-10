use auriya::platform::info::ebpf::kala_support_detail;
use auriya::platform::info::{collect_bringup_from_roots, collect_report, find_daemon_pid};
use kala_ebpf::SupportReport;
use std::fs;

#[test]
fn test_collect_report_sanity() {
    let report = collect_report(
        None,
        Some("120Hz (Supported: 60Hz, 120Hz)".to_string()),
        Some("ebpf"),
    );

    // Verify non-empty basic hardware & platform fields
    assert!(!report.hw.brand.is_empty());
    assert!(!report.hw.codename.is_empty());
    assert!(!report.hw.kernel.is_empty());
    assert!(!report.hw.selinux.is_empty());
    assert!(!report.hw.root_manager.is_empty());

    // Verify eBPF fields are populated
    assert!(!report.ebpf.bpf_mount.is_empty());
    assert!(!report.ebpf.bpf_syscall.is_empty());
    assert!(!report.ebpf.jit_compiler.is_empty());
    assert!(!report.ebpf.kala_probe.is_empty());
    assert_eq!(
        report.ebpf.active_engine,
        "eBPF Broadcast (Low-overhead hook)"
    );

    // Display rates preserved
    assert_eq!(
        report.hw.display_rates.as_deref(),
        Some("120Hz (Supported: 60Hz, 120Hz)")
    );
}

#[test]
fn test_find_daemon_pid_or_none() {
    // Should not panic, either returns Some(pid) or None
    let _ = find_daemon_pid();
}

fn report(kernel_ok: bool, uprobe_ok: bool) -> SupportReport {
    SupportReport {
        kernel_bpf_ok: kernel_ok,
        kernel_error: (!kernel_ok).then(|| "EPERM".to_string()),
        uprobe_attach_ok: uprobe_ok,
        attach_error: (!uprobe_ok).then(|| "no uprobe events".to_string()),
        libgui_dynamic_ok: true,
        dynamic_symbol_count: 3,
        top_symbol: Some("_ZN7android7Surface11queueBufferE".to_string()),
        top_file_offset: Some(0x1000),
    }
}

#[test]
fn test_kala_support_detail_when_supported() {
    let detail = kala_support_detail(&report(true, true));
    assert_eq!(
        detail,
        "kernel_bpf=ok uprobe=ok libgui_symbols=3 top=_ZN7android7Surface11queueBufferE"
    );
}

#[test]
fn test_kala_support_detail_names_each_failed_stage() {
    let detail = kala_support_detail(&report(false, false));
    assert!(detail.contains("kernel_bpf=fail (EPERM)"));
    assert!(detail.contains("uprobe=fail (no uprobe events)"));
}

#[test]
fn test_kala_support_detail_omits_top_symbol_when_unresolved() {
    let mut r = report(true, false);
    r.top_symbol = None;
    let detail = kala_support_detail(&r);
    assert!(!detail.contains("top="));
}

#[test]
fn test_collect_bringup_from_roots_captures_policies_gpu_thermal_and_walt() {
    let dir = tempfile::tempdir().unwrap();
    let sys = dir.path().join("sys");
    let proc = dir.path().join("proc");
    let db = dir.path().join("dropbox");

    let pol0 = sys.join("devices/system/cpu/cpufreq/policy0");
    fs::create_dir_all(&pol0).unwrap();
    fs::write(pol0.join("related_cpus"), "0 1 2 3\n").unwrap();
    fs::write(pol0.join("scaling_driver"), "exynos-acme\n").unwrap();
    fs::write(pol0.join("scaling_governor"), "schedutil\n").unwrap();
    fs::write(
        pol0.join("scaling_available_governors"),
        "schedutil performance\n",
    )
    .unwrap();
    fs::write(
        pol0.join("scaling_available_frequencies"),
        "400000 1824000\n",
    )
    .unwrap();
    fs::write(pol0.join("cpuinfo_min_freq"), "400000\n").unwrap();
    fs::write(pol0.join("cpuinfo_max_freq"), "1824000\n").unwrap();

    let kgpu = sys.join("kernel/gpu");
    fs::create_dir_all(&kgpu).unwrap();
    fs::write(kgpu.join("gpu_min_clock"), "303000\n").unwrap();
    fs::write(kgpu.join("gpu_max_clock"), "1306000\n").unwrap();

    let tz0 = sys.join("class/thermal/thermal_zone0");
    fs::create_dir_all(&tz0).unwrap();
    fs::write(tz0.join("type"), "BIG\n").unwrap();
    fs::write(tz0.join("temp"), "45000\n").unwrap();
    fs::write(tz0.join("policy"), "step_wise\n").unwrap();

    let walt = proc.join("sys/walt");
    fs::create_dir_all(&walt).unwrap();
    fs::write(walt.join("sched_upmigrate"), "95 85\n").unwrap();
    fs::create_dir_all(proc.join("device-tree")).unwrap();
    fs::write(
        proc.join("device-tree/model"),
        b"Samsung Galaxy S22 Ultra\0",
    )
    .unwrap();
    fs::create_dir_all(&db).unwrap();
    fs::write(db.join("20261210_000001_000_APPLY_ERR.txt"), "err").unwrap();

    let report = collect_bringup_from_roots(&sys, &proc, &db);
    assert!(report.contains("policy0: cpus=[0 1 2 3] driver=exynos-acme"));
    assert!(report.contains("kernel/gpu:"));
    assert!(report.contains("1306000"));
    assert!(report.contains("thermal_zone0: type=BIG temp=45000 policy=step_wise"));
    assert!(report.contains("sched_upmigrate=95 85"));
    assert!(report.contains("20261210_000001_000_APPLY_ERR.txt"));
}
