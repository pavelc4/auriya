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
