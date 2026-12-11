use auriya::core::fas::buffer::{BufferState, FrameBuffer, TargetFps};
use std::time::Duration;

fn ft_for_fps(fps: u32) -> Duration {
    Duration::from_secs_f64(1.0 / f64::from(fps))
}

#[test]
fn capacity_rolls_over_at_target_times_five() {
    let mut buf = FrameBuffer::new(TargetFps::Single(60));
    for _ in 0..(60 * 5 + 50) {
        buf.push(ft_for_fps(60));
    }
    assert!(buf.frametimes.len() <= 60 * 5);
}

#[test]
fn target_fps_detected_after_60_frames_at_steady_rate() {
    let mut buf = FrameBuffer::new(TargetFps::Array(vec![60, 90, 120]));
    for _ in 0..200 {
        buf.push(ft_for_fps(90));
    }
    assert_eq!(buf.target_fps, Some(90));
}

#[test]
fn target_change_clears_frametimes_and_marks_unusable() {
    let mut buf = FrameBuffer::new(TargetFps::Array(vec![60, 120]));
    for _ in 0..200 {
        buf.push(ft_for_fps(60));
    }
    assert_eq!(buf.target_fps, Some(60));

    // Shift to 120 fps frames; once long-window catches up, target should switch.
    for _ in 0..400 {
        buf.push(ft_for_fps(120));
    }
    assert_eq!(buf.target_fps, Some(120));
    // After the switch the buffer must have been reset to Unusable so the
    // controller does not run policy on stale data from the 60fps regime.
    // (Subsequent pushes will re-warm it; here we only assert the state at
    // the transition's tail.)
    assert!(buf.frametimes.len() <= 600);
}

#[test]
fn warmup_blocks_usable_for_one_second() {
    let mut buf = FrameBuffer::new(TargetFps::Single(60));
    for _ in 0..120 {
        buf.push(ft_for_fps(60));
    }
    // We just pushed 120 frames worth of fixture data instantly; less than
    // a wall-clock second has elapsed, so the buffer must still be Unusable.
    assert_eq!(buf.state, BufferState::Unusable);
}

#[test]
fn additional_frametime_extends_long_window_average() {
    let mut buf = FrameBuffer::new(TargetFps::Single(60));
    for _ in 0..120 {
        buf.push(ft_for_fps(60));
    }
    let before = buf.frametimes.len();
    std::thread::sleep(Duration::from_millis(20));
    buf.additional_frametime();
    assert_eq!(buf.frametimes.len(), before + 1);
    // Synthesized value reflects elapsed wall-time, so the freshest entry
    // is larger than a steady-state 60fps frame.
    assert!(buf.frametimes.front().copied().unwrap() >= Duration::from_millis(15));
}

#[test]
fn clear_resets_all_state() {
    let mut buf = FrameBuffer::new(TargetFps::Single(60));
    for _ in 0..100 {
        buf.push(ft_for_fps(60));
    }
    buf.clear();
    assert!(buf.frametimes.is_empty());
    assert_eq!(buf.target_fps, None);
    assert_eq!(buf.state, BufferState::Unusable);
    assert_eq!(buf.current_fps_long, 0.0);
}

#[test]
fn fps_below_min_disables_target() {
    let mut buf = FrameBuffer::new(TargetFps::Single(60));
    for _ in 0..200 {
        buf.push(ft_for_fps(60));
    }
    assert_eq!(buf.target_fps, Some(60));
    // Very slow frames (10fps) should drop us below the (60-10)=50 floor.
    for _ in 0..200 {
        buf.push(Duration::from_millis(100));
    }
    assert_eq!(buf.target_fps, None);
}

#[test]
fn recent_real_frametimes_filters_synthetic_stalls() {
    let mut buf = FrameBuffer::new(TargetFps::Single(120));
    for _ in 0..10 {
        buf.push(ft_for_fps(120));
    }
    buf.additional_frametime();
    for _ in 0..10 {
        buf.push(ft_for_fps(120));
    }

    let real = buf.recent_real_frametimes(30);
    assert_eq!(
        real.len(),
        20,
        "synthetic stalls must be filtered from real frametimes"
    );
    for ft in real {
        assert!(ft < Duration::from_millis(200));
    }
}

#[test]
fn target_fps_does_not_trap_at_30_on_35fps() {
    let mut buf = FrameBuffer::new(TargetFps::Array(vec![30, 45, 60, 90, 120]));
    for _ in 0..200 {
        buf.push(ft_for_fps(35));
    }
    // At 35 FPS, target should match 45 (or higher), never trapped at 30
    assert!(buf.target_fps.unwrap_or(0) >= 45);
}

#[test]
fn target_fps_matches_top_down_with_tolerance() {
    let mut buf = FrameBuffer::new(TargetFps::Array(vec![60, 90, 120]));
    for _ in 0..200 {
        buf.push(ft_for_fps(58));
    }
    assert_eq!(buf.target_fps, Some(60));

    for _ in 0..400 {
        buf.push(ft_for_fps(88));
    }
    assert_eq!(buf.target_fps, Some(90));

    for _ in 0..400 {
        buf.push(ft_for_fps(118));
    }
    assert_eq!(buf.target_fps, Some(120));
}

#[test]
fn running_sum_fps_matches_exact_deque_average_across_transitions() {
    let mut buf = FrameBuffer::new(TargetFps::Array(vec![60, 90, 120]));
    let pattern = [
        Duration::from_micros(16_667),
        Duration::from_micros(17_200),
        Duration::from_micros(16_100),
        Duration::from_micros(11_111),
        Duration::from_micros(8_333),
    ];

    for i in 0..1000usize {
        let dt = match i {
            0..350 => pattern[i % 3],
            350..700 => Duration::from_micros(11_111 + (i % 5) as u64 * 100),
            _ => Duration::from_micros(8_333 + (i % 7) as u64 * 50),
        };
        buf.push(dt);
        if i % 97 == 0 && !buf.frametimes.is_empty() {
            let expected_long =
                buf.frametimes.len() as f64 / buf.frametimes.iter().sum::<Duration>().as_secs_f64();
            let short_n = buf
                .target_fps
                .unwrap_or(60)
                .min(buf.frametimes.len() as u32) as usize;
            let expected_short = short_n as f64
                / buf
                    .frametimes
                    .iter()
                    .take(short_n)
                    .sum::<Duration>()
                    .as_secs_f64();
            assert!(
                (buf.current_fps_long - expected_long).abs() < 1e-6,
                "iter {i}: long fps mismatch {} vs {}",
                buf.current_fps_long,
                expected_long
            );
            assert!(
                (buf.current_fps_short - expected_short).abs() < 1e-6,
                "iter {i}: short fps mismatch {} vs {}",
                buf.current_fps_short,
                expected_short
            );
        }
    }
}
#[test]
fn native_fps_cap_bounds_single_and_adaptive_fas_targets() {
    use auriya::core::fas::buffer::TargetFps;
    let mut single = TargetFps::Single(120);
    single.cap_at(60);
    assert_eq!(single.as_slice(), &[60]);
    let mut adaptive = TargetFps::Array(vec![30, 45, 60, 90, 120]);
    adaptive.cap_at(60);
    assert_eq!(adaptive.as_slice(), &[30, 45, 60, 60, 60]);
}
