use auriya::core::config::gamelist::{GameList, GameProfile, GameProfileUpdate, TargetFpsConfig};

#[test]
fn test_native_fps_cap_survives_config_roundtrip() {
    let input = "[[game]]\npackage = \"com.example.game\"\ncpu_governor = \"performance\"\nenable_dnd = false\nfps_cap = 60\n";
    let parsed: GameList = toml::from_str(input).unwrap();
    let json = serde_json::to_value(&parsed.game[0]).unwrap();
    assert_eq!(json["fps_cap"], 60);
    assert!(toml::to_string(&parsed).unwrap().contains("fps_cap = 60"));
}

#[test]
fn test_native_fps_cap_validation_and_disabling() {
    let base = "[[game]]\npackage = \"com.example.game\"\ncpu_governor = \"performance\"\nenable_dnd = false\n";
    for value in ["-1", "2147483648", "60.5", "[60]"] {
        assert!(toml::from_str::<GameList>(&format!("{base}fps_cap = {value}\n")).is_err());
    }
    let mut list: GameList = toml::from_str(&format!("{base}fps_cap = 0\n")).unwrap();
    assert_eq!(list.game[0].fps_cap, None);
    list.update(
        "com.example.game",
        GameProfileUpdate {
            fps_cap: Some(60),
            ..Default::default()
        },
    )
    .unwrap();
    assert_eq!(list.game[0].fps_cap, Some(60));
    assert!(
        list.update(
            "com.example.game",
            GameProfileUpdate {
                fps_cap: Some(u32::MAX),
                ..Default::default()
            }
        )
        .is_err()
    );
    assert_eq!(list.game[0].fps_cap, Some(60));
    list.update(
        "com.example.game",
        GameProfileUpdate {
            fps_cap: Some(0),
            ..Default::default()
        },
    )
    .unwrap();
    assert_eq!(list.game[0].fps_cap, None);
}

#[test]
fn test_gamelist_add_find_and_update() {
    let mut gl = GameList { game: Vec::new() };

    let p = GameProfile {
        package: "com.mobile.legends".to_string(),
        cpu_governor: "schedutil".to_string(),
        enable_dnd: false,
        target_fps: None,
        fps_cap: None,
        refresh_rate: None,
        mode: None,
        thermal_preset: None,
        wifi_lock: true,
        statusbar_lock: true,
        touch_boost: true,
        power_hal: true,
        silence_vibrator: false,
        freeze_rotation: false,
    };

    assert!(gl.add(p).is_ok());
    assert_eq!(gl.game.len(), 1);

    // Duplicate add should fail
    let p_dup = GameProfile {
        package: "com.mobile.legends".to_string(),
        cpu_governor: "performance".to_string(),
        enable_dnd: true,
        target_fps: None,
        fps_cap: None,
        refresh_rate: None,
        mode: None,
        thermal_preset: None,
        wifi_lock: true,
        statusbar_lock: true,
        touch_boost: true,
        power_hal: true,
        silence_vibrator: false,
        freeze_rotation: false,
    };
    assert!(gl.add(p_dup).is_err());

    // Update existing game
    let upd = GameProfileUpdate {
        governor: Some("performance".to_string()),
        dnd: Some(true),
        target_fps: Some(90),
        fps_cap: Some(60),
        refresh_rate: Some(120),
        mode: Some("fast".to_string()),
        fps_array: None,
        thermal_preset: None,
        wifi_lock: Some(false),
        statusbar_lock: Some(true),
        touch_boost: Some(true),
        power_hal: Some(false),
        silence_vibrator: Some(true),
        freeze_rotation: Some(true),
    };
    assert!(gl.update("com.mobile.legends", upd).is_ok());

    let found = gl.find("com.mobile.legends").unwrap();
    assert_eq!(found.cpu_governor, "performance");
    assert!(found.enable_dnd);
    assert_eq!(found.refresh_rate, Some(120));
    assert_eq!(found.mode.as_deref(), Some("fast"));
    assert!(!found.wifi_lock);
    assert!(found.silence_vibrator);
    assert!(found.freeze_rotation);
    assert_eq!(found.fps_cap, Some(60));
    match found.target_fps {
        Some(TargetFpsConfig::Single(fps)) => assert_eq!(fps, 90),
        _ => panic!("expected Single(90)"),
    }
}

#[test]
fn test_gamelist_update_nonexistent_returns_err() {
    let mut gl = GameList { game: Vec::new() };
    let upd = GameProfileUpdate::default();
    assert!(gl.update("com.nonexistent.app", upd).is_err());
}

#[test]
fn test_gamelist_remove() {
    let mut gl = GameList {
        game: vec![GameProfile {
            package: "com.tencent.ig".to_string(),
            cpu_governor: "performance".to_string(),
            enable_dnd: true,
            target_fps: None,
            fps_cap: None,
            refresh_rate: None,
            mode: None,
            thermal_preset: None,
            wifi_lock: true,
            statusbar_lock: true,
            touch_boost: true,
            power_hal: true,
            silence_vibrator: false,
            freeze_rotation: false,
        }],
    };

    assert!(gl.remove("com.tencent.ig").is_ok());
    assert!(gl.game.is_empty());
    assert!(gl.remove("com.tencent.ig").is_err());
}

#[test]
fn test_gamelist_load_strips_leading_nul_bytes_and_bom() {
    let tmp = tempfile::NamedTempFile::new().unwrap();
    let payload = format!(
        "{}\u{FEFF}[[game]]\npackage = \"com.mobile.legends\"\ncpu_governor = \"performance\"\nenable_dnd = true\ntarget_fps = 120\n",
        "\0".repeat(10),
    );
    std::fs::write(tmp.path(), payload.as_bytes()).unwrap();

    let loaded = GameList::load(tmp.path()).expect("NUL-padded gamelist.toml should recover");
    assert_eq!(loaded.game.len(), 1);
    assert_eq!(loaded.game[0].package, "com.mobile.legends");
    assert_eq!(loaded.game[0].cpu_governor, "performance");
}

#[test]
fn test_load_all_from_recovers_on_corrupted_gamelist() {
    let dir = tempfile::tempdir().unwrap();
    let settings_path = dir.path().join("settings.toml");
    let gamelist_path = dir.path().join("gamelist.toml");
    let blacklist_path = dir.path().join("blacklist.toml");

    std::fs::write(&settings_path, "[daemon]\ndefault_mode = \"fast\"\n").unwrap();
    std::fs::write(
        &gamelist_path,
        "[[game\nbroken syntax without closing bracket",
    )
    .unwrap();

    let (settings, gamelist) =
        auriya::core::config::load_all_from(&settings_path, &gamelist_path, &blacklist_path)
            .expect("daemon boot must recover with empty gamelist on broken gamelist.toml");
    assert_eq!(settings.daemon.default_mode, "fast");
    assert!(gamelist.game.is_empty());
}

#[derive(Debug, serde::Serialize, serde::Deserialize, PartialEq, Eq)]
struct TargetFpsWrapper {
    #[serde(default)]
    target_fps: Option<TargetFpsConfig>,
}

#[test]
fn test_target_fps_config_toml_json_roundtrip_and_default() {
    assert_eq!(TargetFpsConfig::default(), TargetFpsConfig::Single(60));

    let omitted: TargetFpsWrapper = toml::from_str("").unwrap();
    assert_eq!(omitted.target_fps, None);

    let single_toml = "target_fps = 90\n";
    let parsed_single: TargetFpsWrapper = toml::from_str(single_toml).unwrap();
    assert_eq!(parsed_single.target_fps, Some(TargetFpsConfig::Single(90)));
    assert_eq!(toml::to_string(&parsed_single).unwrap(), single_toml);

    let array_toml = "target_fps = [60, 90, 120]\n";
    let parsed_array: TargetFpsWrapper = toml::from_str(array_toml).unwrap();
    assert_eq!(
        parsed_array.target_fps,
        Some(TargetFpsConfig::Array(vec![60, 90, 120]))
    );
    assert_eq!(toml::to_string(&parsed_array).unwrap(), array_toml);

    let json_single: TargetFpsConfig = serde_json::from_str("120").unwrap();
    assert_eq!(json_single, TargetFpsConfig::Single(120));
    assert_eq!(serde_json::to_string(&json_single).unwrap(), "120");

    let json_array: TargetFpsConfig = serde_json::from_str("[45,60]").unwrap();
    assert_eq!(json_array, TargetFpsConfig::Array(vec![45, 60]));
    assert_eq!(serde_json::to_string(&json_array).unwrap(), "[45,60]");

    assert_eq!(
        parsed_single
            .target_fps
            .as_ref()
            .unwrap()
            .to_buffer_config()
            .as_slice(),
        &[90]
    );
    assert_eq!(
        parsed_array
            .target_fps
            .unwrap()
            .into_buffer_config()
            .as_slice(),
        &[60, 90, 120]
    );
}

#[test]
fn test_target_fps_config_bounds_and_rejects_negative_or_overflow() {
    let min_val: TargetFpsWrapper = toml::from_str("target_fps = 0").unwrap();
    assert_eq!(min_val.target_fps, Some(TargetFpsConfig::Single(0)));

    let max_toml = format!("target_fps = {}", u32::MAX);
    let max_val: TargetFpsWrapper = toml::from_str(&max_toml).unwrap();
    assert_eq!(max_val.target_fps, Some(TargetFpsConfig::Single(u32::MAX)));

    let max_json: TargetFpsConfig = serde_json::from_str(&u32::MAX.to_string()).unwrap();
    assert_eq!(max_json, TargetFpsConfig::Single(u32::MAX));

    assert!(toml::from_str::<TargetFpsWrapper>("target_fps = -1").is_err());
    assert!(toml::from_str::<TargetFpsWrapper>("target_fps = [-1]").is_err());
    assert!(serde_json::from_str::<TargetFpsConfig>("-1").is_err());

    let overflow = (u64::from(u32::MAX) + 1).to_string();
    assert!(toml::from_str::<TargetFpsWrapper>(&format!("target_fps = {overflow}")).is_err());
    assert!(toml::from_str::<TargetFpsWrapper>(&format!("target_fps = [{overflow}]")).is_err());
    assert!(serde_json::from_str::<TargetFpsConfig>(&overflow).is_err());
}
