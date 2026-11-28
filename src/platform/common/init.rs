use anyhow::Result;
use std::fs;
use std::path::Path;
use tracing::debug;

pub fn apply_general_tweaks() -> Result<()> {
    optimize_io()?;
    optimize_network()?;
    optimize_vm()?;
    optimize_scheduler()?;
    disable_bloat()?;
    disable_battery_saver();
    Ok(())
}

const QUEUE_TUNINGS: &[(&str, &str)] = &[
    ("iostats", "0"),
    ("add_random", "0"),
    ("read_ahead_kb", "32"),
    ("nr_requests", "32"),
];

pub fn optimize_io_paths(block_dir: &Path, _thermal_dir: &Path) -> Result<()> {
    if let Ok(entries) = fs::read_dir(block_dir) {
        for entry in entries.flatten() {
            let queue_path = entry.path().join("queue");
            if queue_path.exists() {
                for &(node, val) in QUEUE_TUNINGS {
                    let target = queue_path.join(node);
                    if target.exists() {
                        let _ = fs::write(target, val);
                    }
                }
            }
        }
    }

    // Leave thermal_zone policies untouched so vendor thermal daemons keep their
    // configured governors (e.g. user_space / power_allocator).
    debug!("I/O optimized (iostats, add_random, read_ahead, nr_requests)");
    Ok(())
}

fn optimize_io() -> Result<()> {
    optimize_io_paths(Path::new("/sys/block"), Path::new("/sys/class/thermal"))
}

fn optimize_network() -> Result<()> {
    // TCP Congestion Control
    let available_cc_path = "/proc/sys/net/ipv4/tcp_available_congestion_control";
    if Path::new(available_cc_path).exists() {
        let content = fs::read_to_string(available_cc_path).unwrap_or_default();
        let preferred = ["bbr3", "bbr2", "bbrplus", "bbr", "westwood", "cubic"];

        for algo in preferred {
            if content.contains(algo) {
                let _ = fs::write("/proc/sys/net/ipv4/tcp_congestion_control", algo);
                debug!("TCP congestion control set to {}", algo);
                break;
            }
        }
    }

    let params = [
        ("/proc/sys/net/ipv4/tcp_low_latency", "1"),
        ("/proc/sys/net/ipv4/tcp_ecn", "1"),
        ("/proc/sys/net/ipv4/tcp_fastopen", "3"),
        ("/proc/sys/net/ipv4/tcp_sack", "1"),
        ("/proc/sys/net/ipv4/tcp_timestamps", "0"),
    ];

    for (path, value) in params {
        if Path::new(path).exists() {
            let _ = fs::write(path, value);
        }
    }

    Ok(())
}

const VM_TUNINGS: &[(&str, &str)] = &[("stat_interval", "15"), ("page-cluster", "0")];

/// Apply safe VM sysctl tunings under `vm_dir` without disabling memory compaction.
pub fn optimize_vm_in(vm_dir: &Path) -> Result<()> {
    for &(node, value) in VM_TUNINGS {
        let path = vm_dir.join(node);
        if path.exists() {
            let _ = fs::write(path, value);
        }
    }
    debug!("VM tweaks applied");
    Ok(())
}

fn optimize_vm() -> Result<()> {
    optimize_vm_in(Path::new("/proc/sys/vm"))
}

fn optimize_scheduler() -> Result<()> {
    let params = [
        ("/proc/sys/kernel/perf_cpu_time_max_percent", "3"),
        ("/proc/sys/kernel/sched_schedstats", "0"),
        ("/proc/sys/kernel/task_cpustats_enable", "0"),
        ("/proc/sys/kernel/sched_autogroup_enabled", "0"),
        ("/proc/sys/kernel/sched_child_runs_first", "1"),
        ("/proc/sys/kernel/sched_nr_migrate", "32"),
        ("/proc/sys/kernel/sched_migration_cost_ns", "50000"),
        ("/proc/sys/kernel/sched_min_granularity_ns", "1000000"),
        ("/proc/sys/kernel/sched_wakeup_granularity_ns", "1500000"),
    ];

    for (path, value) in params {
        if Path::new(path).exists() {
            let _ = fs::write(path, value);
        }
    }

    let spi_crc = "/sys/module/mmc_core/parameters/use_spi_crc";
    if Path::new(spi_crc).exists() {
        let _ = fs::write(spi_crc, "0");
    }

    debug!("Scheduler tweaks applied");
    Ok(())
}

fn disable_bloat() -> Result<()> {
    let params = [
        ("/sys/module/opchain/parameters/chain_on", "0"),
        ("/sys/module/cpufreq_bouncing/parameters/enable", "0"),
        (
            "/proc/task_info/task_sched_info/task_sched_info_enable",
            "0",
        ),
        (
            "/proc/oplus_scheduler/sched_assist/sched_assist_enabled",
            "0",
        ),
    ];

    for (path, value) in params {
        if Path::new(path).exists() {
            let _ = fs::write(path, value);
        }
    }
    Ok(())
}

fn disable_battery_saver() {
    let path = "/sys/module/battery_saver/parameters/enabled";
    if Path::new(path).exists() {
        let _ = fs::write(path, "0");
        debug!("OEM battery saver module disabled");
    }
}
