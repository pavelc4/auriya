use auriya::platform::binder::actuators::thermal_hal::{
    CoolingSample, TemperatureSample, TemperatureThreshold, ThermalHalState, ThrottlingSeverity,
    read_cooling_devices, read_temperatures, read_thresholds,
};
use rsbinder::Parcel;

fn sample(typ: i32, name: &str, value: f32, severity: i32) -> TemperatureSample {
    TemperatureSample {
        typ,
        name: name.into(),
        value,
        severity,
    }
}

#[test]
fn named_sensors_recover_without_hiding_other_throttling() {
    let mut readings = vec![
        sample(0, "CPU0", 85.0, 3),
        sample(0, "CPU1", 80.0, 2),
        sample(1, "GPU0", 70.0, 1),
        sample(3, "skin", 35.0, 0),
    ];
    let state = ThermalHalState::from_samples(&readings, None, &[]);
    assert_eq!(state.throttling, ThrottlingSeverity::Severe);
    readings[0] = sample(0, "CPU0", 45.0, 0);
    let state = ThermalHalState::from_samples(&readings, None, &[]);
    assert_eq!(state.cpu_temp_c, Some(80.0));
    assert_eq!(state.throttling_info.cpu_severity, Some(2));
    readings[1] = sample(0, "CPU1", 40.0, 0);
    let state = ThermalHalState::from_samples(&readings, None, &[]);
    assert_eq!(state.cpu_temp_c, Some(45.0));
    assert_eq!(state.throttling_info.cpu_throttled, Some(false));
    assert_eq!(state.throttling_info.gpu_throttled, Some(true));
    readings[2] = sample(1, "GPU0", 35.0, 0);
    let state = ThermalHalState::from_samples(&readings, None, &[]);
    assert_eq!(state.throttling, ThrottlingSeverity::None);
    assert_eq!(state.throttling_info.gpu_throttled, Some(false));
}

#[test]
fn cooling_state_detects_mitigation_and_thresholds_are_only_context() {
    let temperatures = vec![sample(0, "CPU0", 100.0, 0)];
    let cooling = vec![
        CoolingSample { typ: 2, state: 0 },
        CoolingSample { typ: 3, state: 2 },
    ];
    let thresholds = vec![TemperatureThreshold {
        typ: 0,
        name: "CPU0".into(),
        hot: vec![f32::NAN, f32::NAN, 95.0, 110.0],
    }];
    let state = ThermalHalState::from_samples(&temperatures, Some(&cooling), &thresholds);
    assert_eq!(state.throttling_info.cpu_throttled, Some(false));
    assert_eq!(state.throttling_info.gpu_throttled, Some(true));
    assert_eq!(state.throttling_info.gpu_cooling_state, Some(2));
    assert_eq!(state.throttling_info.cpu_threshold_c, Some(95.0));
    let state = ThermalHalState::from_samples(&temperatures, None, &thresholds);
    assert_eq!(state.throttling_info.gpu_throttled, None);
    assert_eq!(state.throttling_info.cpu_throttled, Some(false));
}

#[test]
fn thermal_parcels_accept_new_fields_and_reject_malformed_data() {
    let mut p = Parcel::new();
    p.write(&1i32).unwrap();
    p.write(&1i32).unwrap();
    p.sized_write(|p| {
        p.write(&3i32)?;
        p.write(&"gpu".to_string())?;
        p.write(&2i64)?;
        p.write(&999i64)
    })
    .unwrap();
    p.set_data_position(0);
    let cooling = read_cooling_devices(&mut p).unwrap();
    assert_eq!((cooling[0].typ, cooling[0].state), (3, 2));
    assert_eq!(p.data_position(), p.data_size());

    let mut p = Parcel::new();
    for value in [1i32, 1, 1000] {
        p.write(&value).unwrap();
    }
    p.set_data_position(0);
    assert!(read_temperatures(&mut p).is_err());

    let mut p = Parcel::new();
    p.write(&1i32).unwrap();
    p.write(&1i32).unwrap();
    p.sized_write(|p| {
        p.write(&0i32)?;
        p.write(&"CPU0".to_string())?;
        p.write(&i32::MAX)
    })
    .unwrap();
    p.set_data_position(0);
    assert!(read_thresholds(&mut p).is_err());
}
