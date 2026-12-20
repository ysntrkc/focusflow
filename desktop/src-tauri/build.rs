fn main() {
    let manifest = tauri_build::AppManifest::new().commands(&[
        "secret_get",
        "secret_set",
        "secret_delete",
        "tray_state",
        "shortcut_error_get",
        "shortcuts_get",
        "shortcuts_set",
        "idle_config",
        "idle_reset",
        "mini_toggle",
        "mini_snapshot",
        "mini_action",
        "mini_open_main",
        "mini_close",
        "locale_set",
    ]);
    tauri_build::try_build(tauri_build::Attributes::new().app_manifest(manifest))
        .expect("failed to build the desktop app manifest");
}
