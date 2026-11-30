use anyhow::{Result, anyhow};
use kala_ebpf::FrameProbe;
use std::collections::HashSet;
use std::sync::mpsc as std_mpsc;
use std::thread;
use std::time::Duration;
use tokio::sync::{broadcast, oneshot};

enum Cmd {
    Attach(i32, oneshot::Sender<Result<()>>),
    Detach(i32, oneshot::Sender<Result<bool>>),
}

pub struct EbpfFrameStream {
    cmd_tx: std_mpsc::Sender<Cmd>,
    rx: broadcast::Receiver<Duration>,
}

impl EbpfFrameStream {
    /// Load the eBPF probe and spawn the worker thread.
    /// Failures (old kernel, no BTF, SELinux deny) propagate to the caller.
    ///
    /// `poll_interval_ms` (from `settings.fas.poll_interval_ms`) is the
    /// deadline the worker waits for the next frame each loop. It is clamped
    /// to `[1, 500]` ms: `0` would busy-spin, and anything above ~half a
    /// second would starve FAS of timely frame deltas.
    pub fn new(poll_interval_ms: u64) -> Result<Self> {
        let poll = Duration::from_millis(poll_interval_ms.clamp(1, 500));
        let mut probe = FrameProbe::new().map_err(|e| anyhow!("kala init: {e}"))?;
        tracing::debug!(
            target: "auriya::ebpf",
            "eBPF FrameProbe initialized (poll_interval={}ms)",
            poll.as_millis()
        );

        let (cmd_tx, cmd_rx) = std_mpsc::channel::<Cmd>();
        let (frame_tx, rx) = broadcast::channel(4096);

        thread::Builder::new()
            .name("auriya-ebpf".into())
            .spawn(move || {
                let mut seen_pids: HashSet<i32> = HashSet::new();
                let mut total_frames: u64 = 0;
                loop {
                    if probe.attached() == 0 {
                        match cmd_rx.recv() {
                            Ok(cmd) => handle_cmd(&mut probe, &mut seen_pids, cmd),
                            Err(_) => return,
                        }
                        continue;
                    }

                    loop {
                        match cmd_rx.try_recv() {
                            Ok(cmd) => handle_cmd(&mut probe, &mut seen_pids, cmd),
                            Err(std_mpsc::TryRecvError::Empty) => break,
                            Err(std_mpsc::TryRecvError::Disconnected) => return,
                        }
                    }

                    if let Some((pid, frametime)) = probe.recv_with_deadline(poll) {
                        total_frames = total_frames.wrapping_add(1);
                        match (seen_pids.insert(pid), total_frames.is_multiple_of(300)) {
                            (true, _) => tracing::debug!(
                                target: "auriya::ebpf",
                                "eBPF first frame received: pid={} frametime={:.2}ms",
                                pid,
                                frametime.as_secs_f64() * 1000.0
                            ),
                            (false, true) => tracing::trace!(
                                target: "auriya::ebpf",
                                "eBPF stream active: pid={} total_frames={} last_dt={:.2}ms",
                                pid,
                                total_frames,
                                frametime.as_secs_f64() * 1000.0
                            ),
                            (false, false) => {}
                        }
                        let _ = frame_tx.send(frametime);
                    }
                }
            })
            .map_err(|e| anyhow!("spawn ebpf worker: {e}"))?;

        Ok(Self { cmd_tx, rx })
    }

    /// Subscribe to the frame broadcast stream.
    /// Each subscriber receives every frame delta independently.
    pub fn subscribe(&self) -> broadcast::Receiver<Duration> {
        self.rx.resubscribe()
    }

    /// Attach the BPF program to a target process asynchronously.
    /// Non-blocking with a 1s timeout.
    pub async fn attach(&self, pid: i32) -> Result<()> {
        let (reply_tx, reply_rx) = oneshot::channel();
        self.cmd_tx
            .send(Cmd::Attach(pid, reply_tx))
            .map_err(|_| anyhow!("eBPF worker died"))?;
        match tokio::time::timeout(Duration::from_secs(1), reply_rx).await {
            Ok(Ok(res)) => res,
            Ok(Err(_)) => Err(anyhow!("eBPF worker dropped reply channel")),
            Err(_) => Err(anyhow!("attach({pid}) timed out after 1s")),
        }
    }

    /// Detach the BPF program from a target process asynchronously.
    /// Non-blocking with a 1s timeout.
    pub async fn detach(&self, pid: i32) -> Result<bool> {
        let (reply_tx, reply_rx) = oneshot::channel();
        self.cmd_tx
            .send(Cmd::Detach(pid, reply_tx))
            .map_err(|_| anyhow!("eBPF worker died"))?;
        match tokio::time::timeout(Duration::from_secs(1), reply_rx).await {
            Ok(Ok(res)) => res,
            Ok(Err(_)) => Err(anyhow!("eBPF worker dropped reply channel")),
            Err(_) => Err(anyhow!("detach({pid}) timed out after 1s")),
        }
    }
}

fn handle_cmd(probe: &mut FrameProbe, seen_pids: &mut HashSet<i32>, cmd: Cmd) {
    match cmd {
        Cmd::Attach(pid, reply) => {
            let res = probe.attach(pid).map_err(|e| anyhow!("attach({pid}): {e}"));
            match &res {
                Ok(()) => tracing::debug!(
                    target: "auriya::ebpf",
                    "eBPF attach to pid {pid} succeeded (symbol: {}, currently attached: {})",
                    probe.attached_symbol(pid).unwrap_or("unknown"),
                    probe.attached()
                ),
                Err(e) => tracing::warn!(
                    target: "auriya::ebpf",
                    "eBPF attach to pid {pid} failed: {e:#} (currently attached: {})",
                    probe.attached()
                ),
            }
            let _ = reply.send(res);
        }
        Cmd::Detach(pid, reply) => {
            seen_pids.remove(&pid);
            // Counters vanish with the program, so read them before detaching.
            let stats = probe.kernel_stats(pid).ok().flatten();
            if let Some(s) = stats.filter(|s| s.has_anomalies()) {
                tracing::warn!(
                    target: "auriya::ebpf",
                    "eBPF kernel anomalies for pid {pid}: submitted={} ring_drops={} arg_read_fails={}",
                    s.submitted,
                    s.ring_drops,
                    s.arg_read_fails
                );
            }
            let res = probe.detach(pid).map_err(|e| anyhow!("detach({pid}): {e}"));
            tracing::debug!(
                target: "auriya::ebpf",
                "eBPF detach from pid {pid}: res={:?} submitted={} (currently attached: {})",
                res.as_ref().ok(),
                stats.map_or(0, |s| s.submitted),
                probe.attached()
            );
            let _ = reply.send(res);
        }
    }
}
