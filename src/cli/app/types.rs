use clap::ValueEnum;

#[derive(Clone, Copy, Debug, PartialEq, Eq, ValueEnum)]
pub enum ProfileMode {
    Performance,
    Balance,
    Powersave,
    #[value(alias = "fas")]
    Fast,
}

impl ProfileMode {
    pub fn to_upper_str(&self) -> &'static str {
        match self {
            Self::Performance => "PERFORMANCE",
            Self::Balance => "BALANCE",
            Self::Powersave => "POWERSAVE",
            Self::Fast => "FAST",
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, ValueEnum)]
pub enum LogLevel {
    Trace,
    Debug,
    Info,
    Warn,
    Error,
}

impl LogLevel {
    pub fn to_upper_str(&self) -> &'static str {
        match self {
            Self::Trace => "TRACE",
            Self::Debug => "DEBUG",
            Self::Info => "INFO",
            Self::Warn => "WARN",
            Self::Error => "ERROR",
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, ValueEnum)]
pub enum CliDndMode {
    All,
    Priority,
}

impl From<CliDndMode> for crate::platform::binder::DndMode {
    fn from(mode: CliDndMode) -> Self {
        match mode {
            CliDndMode::All => Self::All,
            CliDndMode::Priority => Self::Priority,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, ValueEnum)]
pub enum CliGameMode {
    Standard,
    Performance,
    Battery,
    Custom,
}

impl From<CliGameMode> for crate::platform::binder::GameMode {
    fn from(mode: CliGameMode) -> Self {
        match mode {
            CliGameMode::Standard => Self::Standard,
            CliGameMode::Performance => Self::Performance,
            CliGameMode::Battery => Self::Battery,
            CliGameMode::Custom => Self::Custom,
        }
    }
}
