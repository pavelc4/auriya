#[global_allocator]
static ALLOC: dhat::Alloc = dhat::Alloc;

use auriya::core::alloc::StackAllocator;
use auriya::core::fas::buffer::{FrameBuffer, TargetFps};
use auriya::core::fps::sysfs::parse_sysfs_fps;
use auriya::core::logger::{DiagContext, StackWriter};
use auriya::core::telemetry::cpu::CpuCollector;
use std::time::Duration;

const SAMPLE_PROC_STAT_A: &str = "\
cpu  1000 100 500 8000 200 0 10 0 0 0
cpu0 120 10 60 1000 20 0 1 0 0 0
cpu1 120 10 60 1000 20 0 1 0 0 0
cpu2 120 10 60 1000 20 0 1 0 0 0
cpu3 120 10 60 1000 20 0 1 0 0 0
cpu4 130 15 65 1000 30 0 2 0 0 0
cpu5 130 15 65 1000 30 0 2 0 0 0
cpu6 130 15 65 1000 30 0 2 0 0 0
cpu7 130 15 65 1000 30 0 2 0 0 0
intr 12345
";

const SAMPLE_PROC_STAT_B: &str = "\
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

#[test]
fn test_frame_buffer_hot_path_zero_heap_allocations() {
    let _profiler = dhat::Profiler::builder().testing().build();

    let mut buf = FrameBuffer::new(TargetFps::Single(60));
    for _ in 0..300 {
        buf.push(Duration::from_micros(16666));
    }

    let mut collector = CpuCollector::default();
    {
        let scratch = StackAllocator::<1024>::new();
        let mut core_loads = Vec::with_capacity_in(16, &scratch);
        collector.compute_loads_from_str(SAMPLE_PROC_STAT_A, &mut core_loads);
    }

    let diag_ctx = DiagContext::new();
    let _sess = diag_ctx.start_session(0);

    let baseline = dhat::HeapStats::get();

    for i in 0..1000u64 {
        buf.push(Duration::from_micros(16666));
        let mut id_buf = StackWriter::<64>::new();
        let _ = diag_ctx.write_prefix(&mut id_buf, i + 1);
    }

    let mut last_total = 0.0f32;
    let mut last_cores = 0usize;
    let mut last_fps = None;
    for i in 0..1000 {
        let scratch = StackAllocator::<1024>::new();
        let mut core_loads = Vec::with_capacity_in(16, &scratch);
        let sample = if i % 2 == 0 {
            SAMPLE_PROC_STAT_A
        } else {
            SAMPLE_PROC_STAT_B
        };
        last_total = collector.compute_loads_from_str(sample, &mut core_loads);
        last_cores = core_loads.len();
        let fps_line = match i % 3 {
            0 => "120.0\n",
            1 => "fps: 117.7 duration:1000000 frame_count:118",
            _ => "FPS: 59.8",
        };
        last_fps = parse_sysfs_fps(fps_line);
    }

    let stats = dhat::HeapStats::get();
    let total_blocks_delta = stats.total_blocks - baseline.total_blocks;
    println!(
        "\nDHAT Zero-Allocation Report\nBaseline total_blocks: {} (curr_bytes: {})\nAfter 1000 frames + 1000 /proc/stat + 1000 sysfs FPS ticks total_blocks: {} (curr_bytes: {})\nDelta: {} blocks, {} bytes",
        baseline.total_blocks,
        baseline.curr_bytes,
        stats.total_blocks,
        stats.curr_bytes,
        total_blocks_delta,
        stats.curr_bytes as i64 - baseline.curr_bytes as i64
    );
    assert_eq!(last_cores, 8);
    assert!((last_total - 70.0).abs() < 0.01);
    assert_eq!(last_fps, Some(120.0));
    assert_eq!(
        total_blocks_delta, 0,
        "Steady-state FrameBuffer::push and StackAllocator /proc/stat parsing must perform zero heap allocations"
    );
    assert_eq!(
        stats.curr_bytes, baseline.curr_bytes,
        "Steady-state hot paths must perform zero heap growth"
    );
}
