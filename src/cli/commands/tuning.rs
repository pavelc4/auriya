use crate::Result;
use crate::cli::app::ProfileMode;
use crate::cli::app::commands::WaltAction;
use crate::cli::client::IpcClient;
use crate::cli::output;

pub async fn handle_set_profile(client: &IpcClient, mode: ProfileMode) -> Result<()> {
    let resp = client
        .send(&format!("SET_PROFILE {}", mode.to_upper_str()))
        .await?;
    output::print_success(&format!("Profile set: {resp}"));
    Ok(())
}

pub async fn handle_set_governor(client: &IpcClient, governor: &str) -> Result<()> {
    let gov = governor.trim();
    if gov.is_empty() {
        anyhow::bail!("governor name cannot be empty");
    }
    let resp = client.send(&format!("SET_GOVERNOR {gov}")).await?;
    output::print_success(&format!("Governor set: {resp}"));
    Ok(())
}

pub struct GameUpdateArgs<'a> {
    pub package: &'a str,
    pub mode: Option<ProfileMode>,
    pub fps: Option<u32>,
    pub fps_cap: Option<u32>,
    pub fps_array: Option<&'a str>,
    pub refresh_rate: Option<u32>,
    pub governor: Option<&'a str>,
    pub dnd: Option<bool>,
}

pub async fn handle_update_game(client: &IpcClient, args: GameUpdateArgs<'_>) -> Result<()> {
    let mut cmd = format!("UPDATE_GAME {}", args.package);
    let mut changed = false;

    if let Some(mode) = args.mode {
        cmd.push_str(" mode=");
        cmd.push_str(mode.to_upper_str());
        changed = true;
    }
    if let Some(fps) = args.fps {
        cmd.push_str(&format!(" fps={fps}"));
        changed = true;
    }
    if let Some(fps) = args.fps_cap {
        cmd.push_str(&format!(" fps_cap={fps}"));
        changed = true;
    }
    if let Some(arr) = args.fps_array {
        cmd.push_str(" fps_array=");
        cmd.push_str(arr);
        changed = true;
    }
    if let Some(rate) = args.refresh_rate {
        cmd.push_str(&format!(" rate={rate}"));
        changed = true;
    }
    if let Some(gov) = args.governor {
        cmd.push_str(" gov=");
        cmd.push_str(gov);
        changed = true;
    }
    if let Some(dnd) = args.dnd {
        cmd.push_str(&format!(" dnd={dnd}"));
        changed = true;
    }

    if !changed {
        anyhow::bail!(
            "no fields specified; pass at least one of --mode, --fps, --fps-cap, --fps-array, --refresh-rate, --governor, --dnd"
        );
    }

    let resp = client.send(&cmd).await?;
    output::print_success(&format!("Game updated: {resp}"));
    Ok(())
}

pub async fn handle_set_fps(client: &IpcClient, fps: u32) -> Result<()> {
    let resp = client.send(&format!("SET_FPS {fps}")).await?;
    output::print_success(&format!("FPS set: {resp}"));
    Ok(())
}

pub async fn handle_get_fps(client: &IpcClient) -> Result<()> {
    let resp = client.send("GET_FPS").await?;
    println!("Current FPS: {resp}");
    Ok(())
}

pub async fn handle_add_game(client: &IpcClient, package: &str) -> Result<()> {
    let resp = client.send(&format!("ADD_GAME {package}")).await?;
    output::print_success(&format!("Game added: {resp}"));
    Ok(())
}

pub async fn handle_remove_game(client: &IpcClient, package: &str) -> Result<()> {
    let resp = client.send(&format!("REMOVE_GAME {package}")).await?;
    output::print_success(&format!("Game removed: {resp}"));
    Ok(())
}

pub async fn handle_list_games(client: &IpcClient) -> Result<()> {
    let resp = client.send("GET_GAMELIST").await?;
    println!("Configured games:\n{resp}");
    Ok(())
}

pub async fn handle_walt(client: &IpcClient, action: WaltAction) -> Result<()> {
    match action {
        WaltAction::Status => {
            let resp = client.send("WALT STATUS").await?;
            println!("{resp}");
        }
        WaltAction::On => {
            let resp = client.send("WALT ON").await?;
            output::print_success(&format!("WALT enabled: {resp}"));
        }
        WaltAction::Off => {
            let resp = client.send("WALT OFF").await?;
            output::print_success(&format!("WALT disabled: {resp}"));
        }
        WaltAction::Auto => {
            let resp = client.send("WALT AUTO").await?;
            output::print_success(&format!("WALT auto-tune enabled: {resp}"));
        }
    }
    Ok(())
}
