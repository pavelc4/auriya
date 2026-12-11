use super::app::commands::ThermalAction;
use super::app::{Cli, Commands};
use super::client::IpcClient;
use super::commands::{self, GameUpdateArgs};
use crate::Result;
use crate::common::SOCKET_PATH;
use anyhow::bail;

pub async fn execute(cli: Cli) -> Result<()> {
    let socket = cli.socket.as_deref().unwrap_or(SOCKET_PATH);
    let client = IpcClient::with_path(socket);

    if requires_daemon(&cli.command) && !client.is_alive().await {
        bail!("Daemon is not running");
    }

    dispatch(cli.command, &client).await?;

    let _ = std::io::Write::flush(&mut std::io::stdout());

    Ok(())
}

fn requires_daemon(cmd: &Commands) -> bool {
    !matches!(
        cmd,
        Commands::Restart
            | Commands::Status
            | Commands::Info
            | Commands::Doctor { .. }
            | Commands::Fg
            | Commands::Thermal { .. }
            | Commands::Config { .. }
            | Commands::Log { .. }
            | Commands::Binder { .. }
    )
}

async fn dispatch(command: Commands, client: &IpcClient) -> Result<()> {
    match command {
        // Lifecycle
        Commands::Status => commands::handle_status(client).await?,
        Commands::Enable => commands::handle_enable(client).await?,
        Commands::Disable => commands::handle_disable(client).await?,
        Commands::Reload => commands::handle_reload(client).await?,
        Commands::Restart => commands::handle_restart()?,
        Commands::Ping => commands::handle_ping(client).await?,
        Commands::GetPid => commands::handle_get_pid(client).await?,

        // Diagnostics & Telemetry
        Commands::Info => commands::handle_info(client).await?,
        Commands::Doctor { hw_dump } => commands::handle_doctor(client, hw_dump).await?,
        Commands::Fg => commands::handle_fg()?,
        Commands::Config { action } => commands::handle_config(action)?,
        Commands::Stats {
            json,
            stream,
            interval_ms,
        } => commands::handle_stats(client, json, stream, interval_ms).await?,
        Commands::Monitor {
            oneline,
            interval_ms,
        } => {
            commands::handle_monitor(client, oneline, interval_ms).await?;
        }
        Commands::Log {
            follow,
            lines,
            clear,
            crash,
            dropbox,
        } => {
            commands::handle_log(follow, lines, clear, crash, dropbox)?;
        }
        Commands::GetRates => commands::handle_get_rates(client).await?,
        Commands::ListPackages => commands::handle_list_packages(client).await?,

        // Tuning & Profiles
        Commands::SetProfile { mode } => commands::handle_set_profile(client, mode).await?,
        Commands::SetGovernor { governor } => {
            commands::handle_set_governor(client, &governor).await?;
        }
        Commands::SetFps { fps } => commands::handle_set_fps(client, fps).await?,
        Commands::GetFps => commands::handle_get_fps(client).await?,
        Commands::AddGame { package } => commands::handle_add_game(client, &package).await?,
        Commands::UpdateGame {
            package,
            mode,
            fps,
            fps_cap,
            fps_array,
            refresh_rate,
            governor,
            dnd,
        } => {
            commands::handle_update_game(
                client,
                GameUpdateArgs {
                    package: &package,
                    mode,
                    fps,
                    fps_cap,
                    fps_array: fps_array.as_deref(),
                    refresh_rate,
                    governor: governor.as_deref(),
                    dnd,
                },
            )
            .await?;
        }
        Commands::RemoveGame { package } => commands::handle_remove_game(client, &package).await?,
        Commands::ListGames => commands::handle_list_games(client).await?,
        Commands::Walt { action } => commands::handle_walt(client, action).await?,
        Commands::Thermal { action } => {
            commands::handle_thermal(action.unwrap_or(ThermalAction::Status))?;
        }

        // Developer & Debug
        Commands::SetLog { level } => commands::handle_set_log(client, level).await?,
        Commands::Inject { package } => commands::handle_inject(client, &package).await?,
        Commands::ClearInject => commands::handle_clear_inject(client).await?,
        Commands::Binder { command } => commands::handle_binder(command).await?,
    }
    Ok(())
}
