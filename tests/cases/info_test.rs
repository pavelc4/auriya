use auriya::platform::info::ebpf::kala_support_detail;
use auriya::platform::info::{collect_report, find_daemon_pid};
use kala_ebpf::SupportReport;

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
