#[cfg(test)]
mod config_tests;
mod i18n;
mod idle;
mod menu;
mod mini;
mod secrets;
mod shortcuts;
mod tray;

use tauri::{Manager, WindowEvent};
use tauri_plugin_autostart::MacosLauncher;
use tauri_plugin_window_state::StateFlags;

const AUTOSTART_ARG: &str = "--autostart";

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, args, _cwd| {
            if !args.iter().any(|arg| arg == AUTOSTART_ARG) {
                tray::show_main_window(app);
            }
        }))
        .plugin(
            tauri_plugin_window_state::Builder::default()
                .with_state_flags(StateFlags::all() & !StateFlags::VISIBLE)
                .build(),
        )
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_clipboard_manager::init())
        .plugin(tauri_plugin_autostart::init(
            MacosLauncher::LaunchAgent,
            Some(vec![AUTOSTART_ARG]),
        ))
        .plugin(tauri_plugin_updater::Builder::new().build())
        .plugin(tauri_plugin_process::init())
        .plugin(mini::panel_plugin())
        .manage(tray::TrayController::new())
        .manage(mini::MiniController::default())
        .manage(secrets::SecretLock::default())
        .manage(shortcuts::ShortcutController::default())
        .setup(|app| {
            let controller = app.state::<tray::TrayController>();
            tray::setup_tray(app.handle(), &controller)?;
            shortcuts::setup(app.handle());
            #[cfg(target_os = "macos")]
            menu::setup(app.handle())?;
            if !std::env::args_os().any(|arg| arg == AUTOSTART_ARG) {
                tray::show_main_window(app.handle());
            }
            Ok(())
        })
        .on_window_event(|window, event| {
            if let WindowEvent::CloseRequested { api, .. } = event {
                api.prevent_close();
                let _ = window.hide();
            }
        })
        .invoke_handler(tauri::generate_handler![
            i18n::locale_set,
            secrets::secret_get,
            secrets::secret_set,
            secrets::secret_delete,
            shortcuts::shortcut_error_get,
            shortcuts::shortcuts_get,
            shortcuts::shortcuts_set,
            tray::tray_state,
            tray::idle_config,
            tray::idle_reset,
            mini::mini_toggle,
            mini::mini_snapshot,
            mini::mini_action,
            mini::mini_open_main,
            mini::mini_close,
        ])
        .run(tauri::generate_context!())
        .expect("error while running FocusFlow desktop");
}
