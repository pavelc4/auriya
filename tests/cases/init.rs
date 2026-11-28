use auriya::platform::common::init::{optimize_io_paths, optimize_vm_in};
use auriya::platform::cpu::topology::GAME_PROCESS_NICE;
use auriya::platform::gpu::set_adreno_performance_in;
use auriya::platform::vendor::snapdragon::apply_gpu_performance_in;
use std::fs;
use tempfile::tempdir;

#[test]
fn test_optimize_io_paths_writes_tunings_and_preserves_thermal_policy() {
    let block_dir = tempdir().unwrap();
    let thermal_dir = tempdir().unwrap();

    let dev_queue = block_dir.path().join("sda/queue");
    fs::create_dir_all(&dev_queue).unwrap();
    fs::write(dev_queue.join("iostats"), "1").unwrap();
    fs::write(dev_queue.join("add_random"), "1").unwrap();
    fs::write(dev_queue.join("read_ahead_kb"), "128").unwrap();
    fs::write(dev_queue.join("nr_requests"), "128").unwrap();

    let tz = thermal_dir.path().join("thermal_zone0");
    fs::create_dir_all(&tz).unwrap();
    fs::write(tz.join("policy"), "user_space").unwrap();

    optimize_io_paths(block_dir.path(), thermal_dir.path()).unwrap();

    assert_eq!(fs::read_to_string(dev_queue.join("iostats")).unwrap(), "0");
    assert_eq!(
        fs::read_to_string(dev_queue.join("add_random")).unwrap(),
        "0"
    );
    assert_eq!(
        fs::read_to_string(dev_queue.join("read_ahead_kb")).unwrap(),
        "32"
    );
    assert_eq!(
        fs::read_to_string(dev_queue.join("nr_requests")).unwrap(),
        "32"
    );
    assert_eq!(
        fs::read_to_string(tz.join("policy")).unwrap(),
        "user_space",
        "vendor thermal zone policy must not be overwritten"
    );
}

#[test]
fn test_optimize_io_paths_handles_empty_or_missing_gracefully() {
    let block_dir = tempdir().unwrap();
    let thermal_dir = tempdir().unwrap();

    // Empty directories shouldn't fail
    assert!(optimize_io_paths(block_dir.path(), thermal_dir.path()).is_ok());
}

#[test]
fn test_optimize_vm_in_preserves_compaction_proactiveness() {
    let vm_dir = tempdir().unwrap();
    fs::write(vm_dir.path().join("stat_interval"), "1").unwrap();
    fs::write(vm_dir.path().join("page-cluster"), "3").unwrap();
    fs::write(vm_dir.path().join("compaction_proactiveness"), "20").unwrap();

    optimize_vm_in(vm_dir.path()).unwrap();

    assert_eq!(
        fs::read_to_string(vm_dir.path().join("stat_interval")).unwrap(),
        "15"
    );
    assert_eq!(
        fs::read_to_string(vm_dir.path().join("page-cluster")).unwrap(),
        "0"
    );
    assert_eq!(
        fs::read_to_string(vm_dir.path().join("compaction_proactiveness")).unwrap(),
        "20",
        "compaction_proactiveness must not be disabled"
    );
}

#[test]
fn test_adreno_performance_preserves_kgsl_clock_and_bus_gating() {
    let kgsl = tempdir().unwrap();
    let devfreq = kgsl.path().join("devfreq");
    fs::create_dir_all(&devfreq).unwrap();

    fs::write(
        devfreq.join("available_frequencies"),
        "580000000 500000000 420000000 315000000 220000000",
    )
    .unwrap();
    fs::write(devfreq.join("min_freq"), "220000000").unwrap();
    fs::write(devfreq.join("max_freq"), "580000000").unwrap();
    fs::write(kgsl.path().join("max_pwrlevel"), "2").unwrap();
    fs::write(kgsl.path().join("idle_timer"), "80").unwrap();
    fs::write(kgsl.path().join("force_clk_on"), "0").unwrap();
    fs::write(kgsl.path().join("force_bus_on"), "0").unwrap();
    fs::write(kgsl.path().join("bus_split"), "1").unwrap();

    set_adreno_performance_in(kgsl.path()).unwrap();

    assert_eq!(
        fs::read_to_string(devfreq.join("min_freq")).unwrap(),
        "420000000"
    );
    assert_eq!(
        fs::read_to_string(devfreq.join("max_freq")).unwrap(),
        "580000000"
    );
    assert_eq!(
        fs::read_to_string(kgsl.path().join("max_pwrlevel")).unwrap(),
        "0"
    );
    assert_eq!(
        fs::read_to_string(kgsl.path().join("idle_timer")).unwrap(),
        "200"
    );
    assert_eq!(
        fs::read_to_string(kgsl.path().join("force_clk_on")).unwrap(),
        "0"
    );
    assert_eq!(
        fs::read_to_string(kgsl.path().join("force_bus_on")).unwrap(),
        "0"
    );
    assert_eq!(
        fs::read_to_string(kgsl.path().join("bus_split")).unwrap(),
        "1"
    );
}

#[test]
fn test_snapdragon_gpu_performance_preserves_gating_and_dynamic_floor() {
    let kgsl = tempdir().unwrap();
    fs::write(kgsl.path().join("num_pwrlevels"), "7").unwrap();
    fs::write(kgsl.path().join("min_pwrlevel"), "6").unwrap();
    fs::write(kgsl.path().join("max_pwrlevel"), "2").unwrap();
    fs::write(kgsl.path().join("idle_timer"), "80").unwrap();
    fs::write(kgsl.path().join("force_clk_on"), "0").unwrap();
    fs::write(kgsl.path().join("force_bus_on"), "0").unwrap();
    fs::write(kgsl.path().join("bus_split"), "1").unwrap();

    apply_gpu_performance_in(kgsl.path());

    assert_eq!(
        fs::read_to_string(kgsl.path().join("max_pwrlevel")).unwrap(),
        "0"
    );
    assert_eq!(
        fs::read_to_string(kgsl.path().join("min_pwrlevel")).unwrap(),
        "3"
    );
    assert_eq!(
        fs::read_to_string(kgsl.path().join("idle_timer")).unwrap(),
        "200"
    );
    assert_eq!(
        fs::read_to_string(kgsl.path().join("force_clk_on")).unwrap(),
        "0"
    );
    assert_eq!(
        fs::read_to_string(kgsl.path().join("force_bus_on")).unwrap(),
        "0"
    );
    assert_eq!(
        fs::read_to_string(kgsl.path().join("bus_split")).unwrap(),
        "1"
    );
}

#[test]
fn test_game_process_nice_does_not_starve_system_threads() {
    assert_eq!(GAME_PROCESS_NICE, -5);
}
