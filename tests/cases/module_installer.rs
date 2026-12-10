use std::io::Write as _;
use std::process::{Command, Output};

const CUSTOMIZE_SH: &str = include_str!("../../module/customize.sh");
const MODULE_YAML: &str = include_str!("../../module.yaml");

fn shell_bin() -> &'static str {
    if cfg!(target_os = "android") {
        "/system/bin/sh"
    } else {
        "sh"
    }
}

fn customize_functions() -> &'static str {
    CUSTOMIZE_SH
        .split("# Main Installer Entry Point")
        .next()
        .expect("customize.sh must have Main Installer Entry Point marker")
}

fn run_guards(arch: &str, sdk: &str) -> Output {
    let funcs = customize_functions();
    let script = format!(
        "ARCH='{arch}'\n\
         ui_print() {{ printf '%s\\n' \"$1\"; }}\n\
         abort() {{ exit 42; }}\n\
         getprop() {{ printf '%s\\n' '{sdk}'; }}\n\
         {funcs}\n\
         validate_arch\n\
         validate_android_sdk\n\
         printf 'OK:%s\\n' \"$SOURCE_ARCH\"\n"
    );
    Command::new(shell_bin())
        .arg("-c")
        .arg(script)
        .output()
        .expect("failed to invoke shell for customize.sh")
}

#[test]
fn customize_sh_syntax_is_valid() {
    let mut tmp = tempfile::NamedTempFile::new().expect("create temp customize.sh");
    tmp.write_all(CUSTOMIZE_SH.as_bytes())
        .expect("write customize.sh");
    let out = Command::new(shell_bin())
        .arg("-n")
        .arg(tmp.path())
        .output()
        .expect("run sh -n on customize.sh");
    assert!(
        out.status.success(),
        "sh -n failed: {}",
        String::from_utf8_lossy(&out.stderr)
    );
}

#[test]
fn module_yaml_specifies_api_33_and_arm64_v8a() {
    assert!(MODULE_YAML.contains("androidMinApi: 33"));
    assert!(MODULE_YAML.contains("- arm64-v8a"));
    assert!(!MODULE_YAML.contains("armeabi-v7a"));
    assert!(!MODULE_YAML.contains("x86"));
}

#[test]
fn customize_sh_accepts_arm64_and_api_33_plus() {
    for sdk in ["33", "34", "35", "37"] {
        let out = run_guards("arm64", sdk);
        let stdout = String::from_utf8_lossy(&out.stdout);
        assert!(
            out.status.success(),
            "expected SDK {sdk} to pass, got code {:?}, stdout={stdout}",
            out.status.code()
        );
        assert!(
            stdout.contains("OK:aarch64"),
            "missing SOURCE_ARCH output for SDK {sdk}: {stdout}"
        );
    }
}

#[test]
fn customize_sh_rejects_old_or_malformed_sdk() {
    for bad_sdk in ["26", "30", "32", "", "unknown"] {
        let out = run_guards("arm64", bad_sdk);
        assert_eq!(
            out.status.code(),
            Some(42),
            "expected SDK {bad_sdk:?} to abort, got {:?}: {}",
            out.status.code(),
            String::from_utf8_lossy(&out.stdout)
        );
    }
}

#[test]
fn customize_sh_rejects_non_arm64_abis() {
    for bad_arch in ["arm", "armeabi-v7a", "x86", "x86_64", ""] {
        let out = run_guards(bad_arch, "33");
        let stdout = String::from_utf8_lossy(&out.stdout);
        assert_eq!(
            out.status.code(),
            Some(42),
            "expected ARCH {bad_arch:?} to abort, got {:?}: {stdout}",
            out.status.code()
        );
        assert!(
            stdout.contains("Unsupported architecture"),
            "expected architecture error for {bad_arch:?}, got: {stdout}"
        );
    }
}
