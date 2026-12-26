use serde_json::Value;

#[test]
fn should_keep_app_versions_in_sync() {
    let cargo: toml::Value = toml::from_str(include_str!("../Cargo.toml")).unwrap();
    let version = cargo["package"]["version"].as_str().unwrap();
    for (filename, config) in [
        ("package.json", include_str!("../../package.json")),
        ("tauri.conf.json", include_str!("../tauri.conf.json")),
    ] {
        let json: Value = serde_json::from_str(config).unwrap();
        assert_eq!(json["version"], version, "{filename} must match Cargo.toml");
    }
    // Desktop and Android ship in one GitHub Release.
    let android = include_str!("../../../mobile/gradle.properties")
        .lines()
        .find_map(|line| line.strip_prefix("appVersion="));
    assert_eq!(
        android,
        Some(version),
        "mobile/gradle.properties must match Cargo.toml"
    );
}

#[test]
fn should_grant_mini_only_its_own_commands() {
    let main: Value = serde_json::from_str(include_str!("../capabilities/default.json")).unwrap();
    let mini: Value = serde_json::from_str(include_str!("../capabilities/mini.json")).unwrap();
    assert_eq!(main["windows"], serde_json::json!(["main"]));
    assert_eq!(mini["windows"], serde_json::json!(["mini"]));
    assert_eq!(
        mini["permissions"],
        serde_json::json!([
            "allow-mini-snapshot",
            "allow-mini-action",
            "allow-mini-open-main",
            "allow-mini-close",
            "core:event:allow-listen",
            "core:event:allow-unlisten",
            "core:window:allow-start-dragging"
        ])
    );
}
