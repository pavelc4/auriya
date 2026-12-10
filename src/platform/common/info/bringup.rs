//! Single-shot hardware and kernel capability discovery report for new device bring-up.

use core::fmt::Write as _;
use std::fs;
use std::path::Path;

/// Collect a comprehensive device bring-up report from sysfs, procfs, device-tree, and kernel nodes.
pub fn collect_bringup_report() -> String {
    collect_bringup_from_roots(
        Path::new("/sys"),
        Path::new("/proc"),
        Path::new("/data/adb/auriya/dropbox"),
    )
}

/// Testable bring-up collector parameterized over custom `/sys`, `/proc`, and DropBox roots.
pub fn collect_bringup_from_roots(sys_root: &Path, proc_root: &Path, dropbox_dir: &Path) -> String {
    let mut out = String::with_capacity(4096);
    let _ = writeln!(out, "=== AURIYA HARDWARE BRING-UP SUMMARY ===");

    let soc = crate::platform::vendor::detect_soc();
    let gpu = crate::platform::gpu::detect_vendor();
    let dt_model = read_trimmed_nul(&proc_root.join("device-tree/model"));
    let dt_compat = read_trimmed_nul(&proc_root.join("device-tree/compatible"));
    let cpuinfo_hw = extract_cpuinfo_summary(&proc_root.join("cpuinfo"));
    let selinux = read_trimmed(&proc_root.join("self/attr/current"));

    let _ = writeln!(out, "soc_detected={soc}");
    let _ = writeln!(out, "gpu_detected={gpu:?}");
    if !dt_model.is_empty() {
        let _ = writeln!(out, "device_tree_model={dt_model}");
    }
    if !dt_compat.is_empty() {
        let _ = writeln!(out, "device_tree_compatible={dt_compat}");
    }
    if !cpuinfo_hw.is_empty() {
        let _ = writeln!(out, "cpuinfo_summary={cpuinfo_hw}");
    }
    if !selinux.is_empty() {
        let _ = writeln!(out, "selinux_context={selinux}");
    }

    let support = kala_ebpf::check_support();
    let btf_bytes = fs::metadata(sys_root.join("kernel/btf/vmlinux"))
        .map(|m| m.len())
        .unwrap_or(0);
    let _ = writeln!(
        out,
        "ebpf_support={} vmlinux_btf_bytes={btf_bytes}",
        crate::platform::info::ebpf::kala_support_detail(&support)
    );

    append_cpufreq_policies(&mut out, &sys_root.join("devices/system/cpu/cpufreq"));
    append_gpu_devfreq(&mut out, sys_root);
    append_thermal_zones(&mut out, &sys_root.join("class/thermal"));
    append_drm_and_backlight(
        &mut out,
        &sys_root.join("class/drm"),
        &sys_root.join("class/backlight"),
    );
    append_walt_nodes(&mut out, &proc_root.join("sys/walt"));
    append_dropbox_index(&mut out, dropbox_dir);

    out
}

fn append_cpufreq_policies(out: &mut String, cpufreq_dir: &Path) {
    let _ = writeln!(out, "\n=== CPUFREQ POLICIES ===");
    let Ok(entries) = fs::read_dir(cpufreq_dir) else {
        let _ = writeln!(out, "(unavailable)");
        return;
    };
    let mut policies: Vec<_> = entries
        .flatten()
        .map(|e| e.path())
        .filter(|p| {
            p.file_name()
                .and_then(|n| n.to_str())
                .is_some_and(|n| n.starts_with("policy"))
        })
        .collect();
    policies.sort();

    for pol in policies {
        let name = pol.file_name().and_then(|n| n.to_str()).unwrap_or("policy");
        let cpus = read_trimmed(&pol.join("related_cpus"));
        let driver = read_trimmed(&pol.join("scaling_driver"));
        let gov = read_trimmed(&pol.join("scaling_governor"));
        let govs = read_trimmed(&pol.join("scaling_available_governors"));
        let freqs = read_trimmed(&pol.join("scaling_available_frequencies"));
        let min_f = read_trimmed(&pol.join("cpuinfo_min_freq"));
        let max_f = read_trimmed(&pol.join("cpuinfo_max_freq"));
        let _ = writeln!(
            out,
            "{name}: cpus=[{cpus}] driver={driver} gov={gov} range={min_f}..{max_f} avail_gov=[{govs}] freqs=[{freqs}]"
        );
    }
}

fn append_gpu_devfreq(out: &mut String, sys_root: &Path) {
    let _ = writeln!(out, "\n=== GPU & DEVFREQ NODES ===");
    let kgsl = sys_root.join("class/kgsl/kgsl-3d0");
    if kgsl.exists() {
        let freqs = read_trimmed(&kgsl.join("gpu_available_frequencies"));
        let cur = read_trimmed(&kgsl.join("gpuclk"));
        let busy = read_trimmed(&kgsl.join("gpu_busy_percentage"));
        let _ = writeln!(out, "kgsl-3d0: cur={cur} busy={busy} avail=[{freqs}]");
    }

    let kernel_gpu = sys_root.join("kernel/gpu");
    if kernel_gpu.exists() {
        let min_c = read_trimmed(&kernel_gpu.join("gpu_min_clock"));
        let max_c = read_trimmed(&kernel_gpu.join("gpu_max_clock"));
        let cur_c = read_trimmed(&kernel_gpu.join("gpu_clock"));
        let avail = read_trimmed(&kernel_gpu.join("gpu_available_frequencies"));
        let ifpo = read_trimmed(&kernel_gpu.join("gpu_ifpo_runtime_control"));
        let _ = writeln!(
            out,
            "kernel/gpu: cur={cur_c} min={min_c} max={max_c} ifpo={ifpo} avail=[{avail}]"
        );
    }

    let devfreq_dir = sys_root.join("class/devfreq");
    if let Ok(entries) = fs::read_dir(&devfreq_dir) {
        let mut dirs: Vec<_> = entries.flatten().map(|e| e.path()).collect();
        dirs.sort();
        for dir in dirs {
            let name = dir.file_name().and_then(|n| n.to_str()).unwrap_or("");
            let lower = name.to_ascii_lowercase();
            if !(lower.contains("gpu")
                || lower.contains("mali")
                || lower.contains("sgpu")
                || lower.contains("kgsl")
                || lower.contains("pvr")
                || lower.contains("g3d"))
            {
                continue;
            }
            let cur = read_trimmed(&dir.join("cur_freq"));
            let min_f = read_trimmed(&dir.join("min_freq"));
            let max_f = read_trimmed(&dir.join("max_freq"));
            let gov = read_trimmed(&dir.join("governor"));
            let avail = read_trimmed(&dir.join("available_frequencies"));
            let compat = read_trimmed_nul(&dir.join("device/of_node/compatible"));
            let _ = writeln!(
                out,
                "devfreq/{name}: gov={gov} cur={cur} min={min_f} max={max_f} compat={compat} avail=[{avail}]"
            );
        }
    }

    for mtk_path in [
        "module/ged/parameters",
        "kernel/ged/hal",
        "kernel/fpsgo/common",
    ] {
        let full = sys_root.join(mtk_path);
        if full.exists()
            && let Ok(entries) = fs::read_dir(&full)
        {
            let mut names: Vec<String> = entries
                .flatten()
                .filter_map(|e| e.file_name().into_string().ok())
                .collect();
            names.sort();
            let _ = writeln!(out, "{mtk_path}: [{}]", names.join(", "));
        }
    }
}

fn append_thermal_zones(out: &mut String, thermal_dir: &Path) {
    let _ = writeln!(out, "\n=== THERMAL ZONES ===");
    let Ok(entries) = fs::read_dir(thermal_dir) else {
        let _ = writeln!(out, "(unavailable)");
        return;
    };
    let mut zones: Vec<_> = entries
        .flatten()
        .map(|e| e.path())
        .filter(|p| {
            p.file_name()
                .and_then(|n| n.to_str())
                .is_some_and(|n| n.starts_with("thermal_zone"))
        })
        .collect();
    zones.sort();

    for z in zones {
        let name = z.file_name().and_then(|n| n.to_str()).unwrap_or("");
        let kind = read_trimmed(&z.join("type"));
        let temp = read_trimmed(&z.join("temp"));
        let policy = read_trimmed(&z.join("policy"));
        let avail = read_trimmed(&z.join("available_policies"));
        if !kind.is_empty() {
            let _ = writeln!(
                out,
                "{name}: type={kind} temp={temp} policy={policy} avail=[{avail}]"
            );
        }
    }
}

fn append_drm_and_backlight(out: &mut String, drm_dir: &Path, bl_dir: &Path) {
    let _ = writeln!(out, "\n=== DRM & BACKLIGHT ===");
    if let Ok(entries) = fs::read_dir(drm_dir) {
        let mut items: Vec<_> = entries.flatten().map(|e| e.path()).collect();
        items.sort();
        for item in items {
            let name = item.file_name().and_then(|n| n.to_str()).unwrap_or("");
            let modes = read_trimmed(&item.join("modes"));
            let dpms = read_trimmed(&item.join("dpms"));
            let fps = read_trimmed(&item.join("measured_fps"));
            if !modes.is_empty() || !dpms.is_empty() || !fps.is_empty() {
                let first_line = modes.lines().next().unwrap_or("");
                let _ = writeln!(
                    out,
                    "drm/{name}: dpms={dpms} measured_fps={fps} top_mode={first_line}"
                );
            }
        }
    }
    if let Ok(entries) = fs::read_dir(bl_dir) {
        let mut items: Vec<_> = entries.flatten().map(|e| e.path()).collect();
        items.sort();
        for item in items {
            let name = item.file_name().and_then(|n| n.to_str()).unwrap_or("");
            let br = read_trimmed(&item.join("brightness"));
            let max_br = read_trimmed(&item.join("max_brightness"));
            let _ = writeln!(out, "backlight/{name}: brightness={br} max={max_br}");
        }
    }
}

fn append_walt_nodes(out: &mut String, walt_dir: &Path) {
    if !walt_dir.exists() {
        return;
    }
    let _ = writeln!(out, "\n=== WALT NODES ===");
    for key in [
        "sched_upmigrate",
        "sched_downmigrate",
        "sched_boost",
        "sched_busy_hyst_ns",
        "sched_group_upmigrate",
        "sched_group_downmigrate",
    ] {
        let val = read_trimmed(&walt_dir.join(key));
        if !val.is_empty() {
            let _ = writeln!(out, "{key}={val}");
        }
    }
}

fn append_dropbox_index(out: &mut String, dropbox_dir: &Path) {
    let _ = writeln!(out, "\n=== AURIYA DROPBOX ENTRIES ===");
    let Ok(entries) = fs::read_dir(dropbox_dir) else {
        let _ = writeln!(out, "(empty)");
        return;
    };
    let mut files: Vec<String> = entries
        .flatten()
        .filter_map(|e| e.file_name().into_string().ok())
        .collect();
    files.sort();
    if files.is_empty() {
        let _ = writeln!(out, "(empty)");
    } else {
        for f in files {
            let _ = writeln!(out, "  {f}");
        }
    }
}

fn extract_cpuinfo_summary(path: &Path) -> String {
    let Ok(raw) = fs::read_to_string(path) else {
        return String::new();
    };
    let mut parts = Vec::new();
    for line in raw.lines() {
        if line.starts_with("Hardware")
            || line.starts_with("CPU implementer")
            || line.starts_with("CPU part")
            || line.starts_with("model name")
        {
            parts.push(line.trim());
            if parts.len() >= 4 {
                break;
            }
        }
    }
    parts.join(" | ")
}

fn read_trimmed(path: &Path) -> String {
    fs::read_to_string(path)
        .map(|s| s.trim().to_string())
        .unwrap_or_default()
}

fn read_trimmed_nul(path: &Path) -> String {
    fs::read(path)
        .map(|bytes| {
            String::from_utf8_lossy(&bytes)
                .replace('\0', " ")
                .trim()
                .to_string()
        })
        .unwrap_or_default()
}
