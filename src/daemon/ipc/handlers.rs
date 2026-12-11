use super::commands::HELP;
use super::types::{Command, DaemonContext};
use anyhow::Result;
use std::sync::Arc;
use std::sync::atomic::Ordering;
use tokio::io::{AsyncBufReadExt, AsyncRead, AsyncWrite, AsyncWriteExt, BufReader};
use tokio::net::UnixStream;
use tracing::{debug, error, info};

/// Handle a single IPC client connection.
pub async fn handle_client(stream: UnixStream, ctx: Arc<DaemonContext>) -> Result<()> {
    let (r, mut w) = stream.into_split();
    let mut reader = BufReader::new(r);
    let mut line = String::new();
    let mut sysfs_fps = None;
    w.write_all(b"OK AURIYA IPC\n").await?;

    while reader.read_line(&mut line).await? > 0 {
        let s = line.trim();
        if s.len() > 256 {
            w.write_all(b"ERR input too long\n").await?;
            line.clear();
            continue;
        }

        let cmd = match s.parse::<Command>() {
            Ok(c) => c,
            Err(e) => {
                w.write_all(format!("ERR {e}\n").as_bytes()).await?;
                line.clear();
                continue;
            }
        };

        match cmd {
            Command::Help => w.write_all(HELP.as_bytes()).await?,
            Command::Ping => w.write_all(b"PONG\n").await?,
            Command::Quit => {
                w.write_all(b"BYE\n").await?;
                break;
            }
            Command::GetPid => w.write_all(ctx.get_pid().as_bytes()).await?,
            Command::Status => w.write_all(ctx.status().as_bytes()).await?,
            Command::Enable => {
                ctx.enabled.store(true, Ordering::Release);
                w.write_all(b"OK ENABLED\n").await?;
            }
            Command::Disable => {
                ctx.enabled.store(false, Ordering::Release);
                w.write_all(b"OK DISABLED\n").await?;
            }
            Command::Reload => w.write_all(ctx.reload().as_bytes()).await?,
            Command::Restart => {
                if handle_restart()? {
                    return Ok(());
                }
                w.write_all(b"ERR RESTART_FAILED\n").await?;
            }
            Command::SetLog(lvl) => {
                ctx.set_log_level(lvl);
                w.write_all(b"OK SET_LOG\n").await?;
            }
            Command::Inject(pkg) => {
                if let Ok(mut g) = ctx.override_foreground.write() {
                    *g = Some(pkg);
                }
                w.write_all(b"OK INJECT\n").await?;
            }
            Command::ClearInject => {
                if let Ok(mut g) = ctx.override_foreground.write() {
                    *g = None;
                }
                w.write_all(b"OK CLEAR_INJECT\n").await?;
            }
            Command::SetProfile(mode) => {
                let resp = ctx.set_profile(mode)?;
                w.write_all(resp.as_bytes()).await?;
            }
            Command::SetGovernor(gov) => {
                crate::platform::cpu::governor::set_governor_cached(&gov);
                let resp = format!("OK SET_GOVERNOR {gov}\n");
                if let Ok(mut g) = ctx.balance_governor.write() {
                    *g = gov;
                }
                w.write_all(resp.as_bytes()).await?;
            }
            Command::AddGame(pkg) => w.write_all(ctx.add_game(&pkg).as_bytes()).await?,
            Command::RemoveGame(pkg) => w.write_all(ctx.remove_game(&pkg).as_bytes()).await?,
            Command::UpdateGame { pkg, update } => {
                w.write_all(ctx.update_game(&pkg, *update).as_bytes())
                    .await?;
            }
            Command::ListPackages => w.write_all(handle_list_packages().await.as_bytes()).await?,
            Command::GetGameList => w.write_all(ctx.get_gamelist().as_bytes()).await?,
            Command::SetFps(fps) => {
                ctx.set_fps(fps).await;
                w.write_all(format!("OK SET_FPS {fps}\n").as_bytes())
                    .await?;
            }
            Command::GetFps => w.write_all(ctx.get_fps_response().await.as_bytes()).await?,
            Command::GetSupportedRates => {
                w.write_all(ctx.get_supported_rates().as_bytes()).await?;
            }
            Command::GetStats => {
                let fps = sysfs_fps.get_or_insert_with(crate::core::fps::SysfsFpsReader::new);
                let json = ctx.build_stats_json_live(500, None, Some(fps)).await;
                w.write_all(json.as_bytes()).await?;
            }
            Command::StreamStats(interval_ms) => {
                handle_stream_stats(&mut reader, &mut w, &ctx, interval_ms).await?;
            }
            Command::WaltStatus => {
                let summary = crate::platform::vendor::walt::get_status_summary();
                w.write_all(format!("{summary}\n").as_bytes()).await?;
            }
            Command::WaltEnable => {
                let resp = crate::platform::vendor::walt::set_enabled(true);
                w.write_all(format!("{resp}\n").as_bytes()).await?;
            }
            Command::WaltDisable => {
                let resp = crate::platform::vendor::walt::set_enabled(false);
                w.write_all(format!("{resp}\n").as_bytes()).await?;
            }
            Command::WaltAuto => {
                let resp = crate::platform::vendor::walt::set_auto_tune(true);
                w.write_all(format!("{resp}\n").as_bytes()).await?;
            }
        }
        line.clear();
    }
    Ok(())
}

fn handle_restart() -> Result<bool> {
    info!(target: "auriya::ipc", "Restart requested via IPC - initiating self-restart");
    let _ = std::fs::write("/data/adb/auriya/daemon.log", "");

    use std::os::unix::process::CommandExt;
    let mut cmd = std::process::Command::new("sh");
    cmd.arg("-c")
        .arg("sleep 2 && sh /data/adb/modules/auriya/service.sh")
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null());

    unsafe {
        // SAFETY: setsid() is an async-signal-safe POSIX call safe between fork and exec.
        cmd.pre_exec(|| {
            libc::setsid();
            Ok(())
        });
    }

    if cmd.spawn().is_ok() {
        debug!(target: "auriya::ipc", "Restart spawned, daemon exiting");
        let _ = std::fs::remove_file(crate::common::ALIVE_MARKER_FILE);
        std::thread::spawn(|| {
            std::thread::sleep(std::time::Duration::from_millis(500));
            std::process::exit(0);
        });
        Ok(true)
    } else {
        Ok(false)
    }
}

async fn handle_list_packages() -> String {
    use std::time::Duration;
    debug!(target: "auriya::ipc", "Executing ListPackages via Binder/packages.list...");
    let task = tokio::task::spawn_blocking(list_installed_packages_blocking);
    match tokio::time::timeout(Duration::from_secs(4), task).await {
        Ok(Ok(Ok(pkgs))) => {
            let mut out = String::with_capacity(pkgs.len() * 32);
            for pkg in pkgs {
                out.push_str("package:");
                out.push_str(&pkg);
                out.push('\n');
            }
            out.push('\n');
            debug!(target: "auriya::ipc", "ListPackages success, len: {}", out.len());
            out
        }
        Ok(Ok(Err(e))) => {
            error!(target: "auriya::ipc", "ListPackages failed: {e:?}");
            format!("ERR LIST_PACKAGES {e:?}\n")
        }
        Ok(Err(e)) => {
            error!(target: "auriya::ipc", "ListPackages worker panicked: {e:?}");
            format!("ERR LIST_PACKAGES {e:?}\n")
        }
        Err(_) => {
            error!(target: "auriya::ipc", "ListPackages timed out after 4s");
            "ERR LIST_PACKAGES TIMEOUT\n".to_string()
        }
    }
}

fn list_installed_packages_blocking() -> Result<Vec<String>> {
    #[cfg(target_os = "android")]
    if let Ok(pkgs) = query_packages_via_binder()
        && !pkgs.is_empty()
    {
        return Ok(pkgs);
    }

    let raw = std::fs::read_to_string("/data/system/packages.list")
        .map_err(|e| anyhow::anyhow!("failed to read /data/system/packages.list: {e}"))?;
    let pkgs = parse_packages_list(&raw);
    if pkgs.is_empty() {
        anyhow::bail!("no packages found in /data/system/packages.list");
    }
    Ok(pkgs)
}

#[cfg(target_os = "android")]
fn query_packages_via_binder() -> Result<Vec<String>> {
    if !crate::platform::binder::ensure_initialized() {
        anyhow::bail!("Binder ProcessState not initialized");
    }
    let svc = rsbinder::hub::check_service("package")
        .ok_or_else(|| anyhow::anyhow!("package service not found"))?;
    let proxy = svc
        .as_proxy()
        .ok_or_else(|| anyhow::anyhow!("package service is not a proxy"))?;

    // IPackageManager.getAllPackages() -> List<String> (transaction 19 on Android 14-17)
    let data = proxy.prepare_transact(true)?;
    let mut rep = proxy
        .submit_transact(19, &data, 0)?
        .ok_or_else(|| anyhow::anyhow!("getAllPackages returned no reply"))?;
    let ex = rep.read_i32()?;
    if ex != 0 {
        anyhow::bail!("getAllPackages returned exception code: {ex}");
    }
    let count = rep.read_i32()?;
    if count <= 0 || count > 20_000 {
        anyhow::bail!("getAllPackages returned implausible count: {count}");
    }
    let mut pkgs = Vec::with_capacity(count as usize);
    for _ in 0..count {
        if let Ok(Some(name)) = rep.read::<Option<String>>()
            && !name.is_empty()
        {
            pkgs.push(name);
        }
    }
    Ok(pkgs)
}

/// Parse package names from Android `/data/system/packages.list` lines.
pub fn parse_packages_list(content: &str) -> Vec<String> {
    let mut pkgs = Vec::new();
    for line in content.lines() {
        if let Some(pkg) = line.split_whitespace().next()
            && !pkg.is_empty()
            && pkg.contains('.')
        {
            pkgs.push(pkg.to_string());
        }
    }
    pkgs
}

async fn handle_stream_stats<R, W>(
    reader: &mut BufReader<R>,
    w: &mut W,
    ctx: &DaemonContext,
    interval_ms: u64,
) -> Result<()>
where
    R: AsyncRead + Unpin,
    W: AsyncWrite + Unpin,
{
    tracing::debug!(target: "auriya::ipc", "Starting StreamStats (interval: {interval_ms}ms)");
    w.write_all(b"STREAM_START\n").await?;

    // Dedicated per-stream telemetry hub so CPU/GPU/thermal/FPS all sample fresh
    // at the client's exact interval without disturbing the daemon tick baseline.
    let layout = crate::platform::cpu::ceiling::CoreLayout::detect();
    let mut telemetry_hub = crate::core::telemetry::TelemetryHub::new(&layout);
    let _ = telemetry_hub.snapshot(&layout);
    let mut sysfs_fps = crate::core::fps::SysfsFpsReader::new();

    let mut ticker = tokio::time::interval(std::time::Duration::from_millis(interval_ms));
    ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
    ticker.tick().await;
    let mut line = String::new();
    let mut frame_count: u64 = 0;

    loop {
        tokio::select! {
            biased;
            res = reader.read_line(&mut line) => {
                match res {
                    Ok(n) if n > 0 => {
                        let cmd = line.trim();
                        if cmd == "STOP" || cmd == "QUIT" {
                            tracing::debug!(target: "auriya::ipc", "StreamStats client requested {cmd}");
                            let _ = w.write_all(b"STREAM_STOPPED\n").await;
                            break;
                        }
                        line.clear();
                    }
                    _ => {
                        tracing::debug!(target: "auriya::ipc", "StreamStats client reader reached EOF / closed");
                        break;
                    }
                }
            }
            _ = ticker.tick() => {
                let live = telemetry_hub.snapshot(&layout);
                let json = ctx
                    .build_stats_json_live(interval_ms, Some(&live), Some(&mut sysfs_fps))
                    .await;
                frame_count = frame_count.wrapping_add(1);
                tracing::trace!(target: "auriya::ipc", "StreamStats frame #{frame_count} ({} bytes)", json.len());
                if w.write_all(json.as_bytes()).await.is_err() || w.flush().await.is_err() {
                    tracing::debug!(target: "auriya::ipc", "StreamStats socket write/flush failed (client disconnected)");
                    break;
                }
            }
        }
    }
    tracing::debug!(target: "auriya::ipc", "StreamStats loop terminated (total frames sent: {frame_count})");
    Ok(())
}
