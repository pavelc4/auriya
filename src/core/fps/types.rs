#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FpsSource {
    Ebpf,
    SurfaceFlinger,
    Sysfs,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct FpsReading {
    pub fps: f64,
    pub source: FpsSource,
}
