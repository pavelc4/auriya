use auriya::core::config::settings::{
    CeilingConfig, Settings, ThermalConfig, WaltConfig, WindowConfig,
};

#[test]
fn settings_load_strips_nul_bytes_and_preserves_values() {
    let tmp = tempfile::NamedTempFile::new().unwrap();
    let payload = format!(
        "{}[daemon]\nlog_level = \"debug\"\ncheck_interval_ms = 1500\ndefault_mode = \"fast\"\n",
        "\0".repeat(683),
    );
    std::fs::write(tmp.path(), payload.as_bytes()).unwrap();

    let loaded = Settings::load(tmp.path()).unwrap();
    assert_eq!(loaded.daemon.log_level, "debug");
    assert_eq!(loaded.daemon.check_interval_ms, 1500);
    assert_eq!(loaded.daemon.default_mode, "fast");
}

#[test]
fn thermal_defaults_to_enabled() {
    assert!(ThermalConfig::default().enabled);
    let parsed: ThermalConfig = toml::from_str("").unwrap();
    assert!(parsed.enabled);
    assert_eq!(parsed.default, None);
}

#[test]
fn thermal_parses_explicit_default() {
    let parsed: ThermalConfig = toml::from_str("default = 20").unwrap();
    assert_eq!(parsed.default, Some(20));
}

#[test]
fn window_defaults_to_disabled_auto_rotation() {
    assert!(!WindowConfig::default().auto_rotation);
    let parsed: WindowConfig = toml::from_str("").unwrap();
    assert!(!parsed.auto_rotation);
    let parsed_enabled: WindowConfig = toml::from_str("auto_rotation = true").unwrap();
    assert!(parsed_enabled.auto_rotation);
}

#[test]
fn walt_and_ceiling_configs_parse_defaults_and_overrides() {
    let walt_default: WaltConfig = toml::from_str("").unwrap();
    assert!(walt_default.enabled);
    assert!(walt_default.auto_tune);

    let walt_custom: WaltConfig = toml::from_str("enabled = false\nauto_tune = false\n").unwrap();
    assert!(!walt_custom.enabled);
    assert!(!walt_custom.auto_tune);

    let ceiling_default: CeilingConfig = toml::from_str("").unwrap();
    assert_eq!(ceiling_default.default, "balance");
    assert_eq!(ceiling_default.low_freq_little_khz, None);
    assert_eq!(ceiling_default.low_freq_big_khz, None);

    let ceiling_custom: CeilingConfig =
        toml::from_str("default = \"low\"\nlow_freq_little_khz = 1200000\n").unwrap();
    assert_eq!(ceiling_custom.default, "low");
    assert_eq!(ceiling_custom.low_freq_little_khz, Some(1_200_000));
    assert_eq!(ceiling_custom.low_freq_big_khz, None);
}
