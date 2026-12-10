#[cfg(not(target_os = "android"))]
use auriya::core::alloc::StackAllocator;
#[cfg(not(target_os = "android"))]
use auriya::core::fas::buffer::{FrameBuffer, TargetFps};
#[cfg(not(target_os = "android"))]
use auriya::core::fps::sysfs::parse_sysfs_fps;
#[cfg(not(target_os = "android"))]
use auriya::core::logger::{DiagContext, StackWriter, filter_renderer_maps_str};
#[cfg(not(target_os = "android"))]
use auriya::core::scaling::walt::{ClusterSpec, WaltCalculator, WaltProfileMode, join_u32_space};
#[cfg(not(target_os = "android"))]
use auriya::core::stats::fps::fps_stats_compute_in_place;
#[cfg(not(target_os = "android"))]
use auriya::core::status::SystemStatus;
#[cfg(not(target_os = "android"))]
use auriya::core::telemetry::cpu::CpuCollector;
#[cfg(not(target_os = "android"))]
use criterion::{BenchmarkId, Criterion, criterion_group, criterion_main};
#[cfg(not(target_os = "android"))]
use std::hint::black_box;
#[cfg(not(target_os = "android"))]
use std::time::Duration;

#[cfg(not(target_os = "android"))]
const SAMPLE_PROC_STAT: &str = "\
cpu  1500 100 700 8300 200 0 10 0 0 0
cpu0 180 10 85 1040 20 0 1 0 0 0
cpu1 180 10 85 1040 20 0 1 0 0 0
cpu2 180 10 85 1040 20 0 1 0 0 0
cpu3 180 10 85 1040 20 0 1 0 0 0
cpu4 195 15 90 1035 30 0 2 0 0 0
cpu5 195 15 90 1035 30 0 2 0 0 0
cpu6 195 15 90 1035 30 0 2 0 0 0
cpu7 195 15 90 1035 30 0 2 0 0 0
intr 12999
";

#[cfg(not(target_os = "android"))]
const SAMPLE_STATUS_FILE: &[u8] = b"\
focused_app com.mobile.legends 12345 10265\n\
screen_awake true\n\
battery_saver false\n\
zen_mode 0\n\
is_floating false\n";

#[cfg(not(target_os = "android"))]
const SAMPLE_MAPS: &str = "\
70001000-70005000 r-xp 00000000 fc:00 123 /vendor/lib64/egl/libGLESv2_adreno.so\n\
70010000-70020000 r-xp 00000000 fc:00 124 /system/lib64/libc.so\n\
70030000-70040000 r-xp 00000000 fc:00 125 /vendor/lib64/hw/vulkan.taro.so\n\
70050000-70060000 r-xp 00000000 fc:00 126 /data/app/libunity.so\n\
70070000-70080000 r-xp 00000000 fc:00 127 /system/framework/arm64/boot.oat\n";

#[cfg(not(target_os = "android"))]
fn bench_frame_buffer(c: &mut Criterion) {
    let mut group = c.benchmark_group("fas_frame_buffer");
    let mut buf = FrameBuffer::new(TargetFps::Array(vec![60, 90, 120]));
    for _ in 0..600 {
        buf.push(Duration::from_micros(8333));
    }

    group.bench_function("push_steady_120fps", |b| {
        b.iter(|| {
            buf.push(black_box(Duration::from_micros(8333)));
            black_box(buf.current_fps_short)
        });
    });

    let template: Vec<f64> = (0..600)
        .map(|i| if i % 50 == 0 { 0.016 } else { 0.008333 })
        .collect();
    let mut scratch = vec![0.0; template.len()];
    group.bench_with_input(
        BenchmarkId::new("fps_stats_compute_in_place", template.len()),
        &template,
        |b, src| {
            b.iter(|| {
                scratch.copy_from_slice(src);
                black_box(fps_stats_compute_in_place(&mut scratch, 120, Some(120.0)))
            });
        },
    );
    group.finish();
}

#[cfg(not(target_os = "android"))]
fn bench_telemetry_and_parsing(c: &mut Criterion) {
    let mut group = c.benchmark_group("telemetry_and_parsing");
    let mut collector = CpuCollector::default();
    let init_scratch = StackAllocator::<1024>::new();
    let mut init_loads = Vec::with_capacity_in(16, &init_scratch);
    collector.compute_loads_from_str(SAMPLE_PROC_STAT, &mut init_loads);

    group.bench_function("cpu_compute_loads_8cores", |b| {
        b.iter(|| {
            let scratch = StackAllocator::<1024>::new();
            let mut core_loads = Vec::with_capacity_in(16, &scratch);
            black_box(
                collector.compute_loads_from_str(black_box(SAMPLE_PROC_STAT), &mut core_loads),
            )
        });
    });

    group.bench_function("parse_sysfs_fps_msm", |b| {
        let line = black_box("fps: 119.4 duration:1000000 frame_count:120");
        b.iter(|| black_box(parse_sysfs_fps(line)));
    });

    group.bench_function("system_status_parse", |b| {
        b.iter(|| black_box(SystemStatus::parse(black_box(SAMPLE_STATUS_FILE))));
    });
    group.finish();
}

#[cfg(not(target_os = "android"))]
fn bench_walt_and_diag(c: &mut Criterion) {
    let mut group = c.benchmark_group("walt_and_diag");
    let clusters = vec![
        ClusterSpec::new(0, vec![0, 1, 2, 3], 400),
        ClusterSpec::new(1, vec![4, 5, 6], 850),
        ClusterSpec::new(2, vec![7], 1024),
    ];

    group.bench_function("walt_calculate_tuning_tri_cluster", |b| {
        b.iter(|| {
            black_box(WaltCalculator::calculate_tuning(
                black_box(&clusters),
                black_box(WaltProfileMode::Performance),
            ))
        });
    });

    let thresholds = [62u32, 74];
    group.bench_function("walt_join_u32_space", |b| {
        b.iter(|| black_box(join_u32_space(black_box(&thresholds))));
    });

    let ctx = DiagContext::new();
    let _sess = ctx.start_session(10265);
    let mut buf = StackWriter::<64>::new();
    group.bench_function("diag_write_prefix", |b| {
        b.iter(|| {
            buf.clear();
            let _ = ctx.write_prefix(&mut buf, black_box(42));
            black_box(buf.as_bytes().len())
        });
    });

    group.bench_function("filter_renderer_maps_str", |b| {
        b.iter(|| black_box(filter_renderer_maps_str(black_box(SAMPLE_MAPS))));
    });
    group.finish();
}

#[cfg(not(target_os = "android"))]
criterion_group!(
    benches,
    bench_frame_buffer,
    bench_telemetry_and_parsing,
    bench_walt_and_diag
);
#[cfg(not(target_os = "android"))]
criterion_main!(benches);

#[cfg(target_os = "android")]
fn main() {}
