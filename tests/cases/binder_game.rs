use auriya::platform::binder::actuators::game::{
    GameMode, GameModeConfiguration, get_game_mode_info, read_game_mode_info,
    update_custom_game_mode_configuration, write_game_mode_configuration,
};
use rsbinder::Parcel;

fn info_parcel() -> Parcel {
    let mut p = Parcel::new();
    for value in [1, 2, 2, 1, 4, 0, 1, 1, 1, 1, 4, 4] {
        p.write(&value).unwrap();
    }
    let length_pos = p.data_position();
    p.write(&0i32).unwrap();
    let start = p.data_position();
    p.write(&"android.app.GameModeConfiguration".to_owned())
        .unwrap();
    p.write(&0.75f32).unwrap();
    p.write(&45i32).unwrap();
    let end = p.data_position();
    p.set_data_position(length_pos);
    p.write(&((end - start) as i32)).unwrap();
    p.set_data_position(0);
    p
}

#[test]
fn game_mode_info_reads_java_map_and_custom_settings() {
    let info = read_game_mode_info(&mut info_parcel()).unwrap().unwrap();
    assert_eq!(info.active_mode, GameMode::Performance);
    assert!(info.fps_override_allowed);
    assert_eq!(
        info.custom,
        Some(GameModeConfiguration {
            scaling_factor: 0.75,
            fps_override: 45
        })
    );
}

#[test]
fn custom_configuration_writes_java_field_order() {
    let mut p = Parcel::new();
    write_game_mode_configuration(
        &mut p,
        GameModeConfiguration {
            scaling_factor: 0.75,
            fps_override: 60,
        },
    )
    .unwrap();
    assert_eq!(p.data_size(), 12);
    p.set_data_position(0);
    assert_eq!(p.read_i32().unwrap(), 1);
    assert_eq!(p.read_f32().unwrap(), 0.75);
    assert_eq!(p.read_i32().unwrap(), 60);
}

#[test]
fn game_mode_info_rejects_truncated_or_oversized_maps() {
    let mut p = info_parcel();
    p.set_data_position(48);
    p.write(&i32::MAX).unwrap();
    p.set_data_position(0);
    assert!(read_game_mode_info(&mut p).is_err());
    let mut p = Parcel::new();
    for value in [1i32, 2, i32::MAX] {
        p.write(&value).unwrap();
    }
    p.set_data_position(0);
    assert!(read_game_mode_info(&mut p).is_err());
}

#[test]
fn custom_configuration_rejects_invalid_values_before_binder() {
    for config in [
        GameModeConfiguration {
            scaling_factor: f32::NAN,
            fps_override: 60,
        },
        GameModeConfiguration {
            scaling_factor: 0.0,
            fps_override: 60,
        },
        GameModeConfiguration {
            scaling_factor: 1.0,
            fps_override: u32::MAX,
        },
    ] {
        assert!(update_custom_game_mode_configuration("com.example.game", config, 0).is_err());
    }
    assert!(get_game_mode_info("", 0).is_err());
}
