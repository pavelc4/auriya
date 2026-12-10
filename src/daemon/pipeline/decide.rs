use super::{PipelineDecision, PipelineInput};
use crate::core::config::gamelist::GameList;
use crate::core::policy::{PolicyContext, PolicyEngine, SystemSnapshot};
use crate::daemon::engine::Daemon;

impl Daemon {
    pub fn decide<'a>(
        &self,
        input: &'a PipelineInput,
        _gamelist: &GameList,
    ) -> PipelineDecision<'a> {
        let snapshot = SystemSnapshot {
            power: input.power,
            foreground_pkg: input.foreground_pkg.as_deref(),
            focused_pid: input.focused_pid,
            package_pids: &input.package_pids,
            is_pid_valid: input.is_pid_valid,
            is_floating: input.is_floating,
        };

        let is_whitelisted = match input.foreground_pkg.as_deref() {
            Some(pkg) => self.cached_whitelist.contains(pkg),
            None => false,
        };

        let fas_enabled = self
            ._shared_settings
            .read()
            .map(|s| s.fas.enabled)
            .unwrap_or(true);

        let last_pkg = effective_last_pkg(
            self.last.pkg.as_deref(),
            self.last.screen_awake,
            snapshot.power.screen_awake,
        );
        let ctx = PolicyContext {
            last_pkg,
            is_whitelisted,
            fas_enabled,
            fas_available: self.fas_controller.is_some(),
        };

        let decision = PolicyEngine::evaluate(&snapshot, &ctx);
        tracing::debug!(
            target: "auriya::pipeline",
            "Pipeline decision: pkg={:?} pid={:?} whitelisted={} -> {:?}",
            input.foreground_pkg,
            input.focused_pid,
            is_whitelisted,
            decision
        );
        decision
    }
}

#[inline]
fn effective_last_pkg(
    last_pkg: Option<&str>,
    last_screen_awake: Option<bool>,
    current_screen_awake: bool,
) -> Option<&str> {
    if last_screen_awake == Some(false) && current_screen_awake {
        None
    } else {
        last_pkg
    }
}

#[cfg(test)]
mod tests {
    use super::effective_last_pkg;

    #[test]
    fn wake_from_sleep_resets_effective_last_pkg_to_retrigger_enter_game() {
        assert_eq!(
            effective_last_pkg(Some("com.game.a"), Some(false), true),
            None
        );
        assert_eq!(
            effective_last_pkg(Some("com.game.a"), Some(true), true),
            Some("com.game.a")
        );
        assert_eq!(
            effective_last_pkg(Some("com.game.a"), Some(true), false),
            Some("com.game.a")
        );
    }
}
