//! macOS app menu: Tauri's default menu plus "Ayarlar…" (Cmd+,), the usual
//! place for settings in Mac apps. Windows and Linux keep no menu bar; the
//! web view handles Ctrl+, there.

use tauri::menu::{Menu, MenuEvent, MenuItemBuilder, MenuItemKind, PredefinedMenuItem};
use tauri::{AppHandle, Emitter};

use crate::tray;

const SETTINGS_ID: &str = "app-settings";

#[cfg_attr(not(target_os = "macos"), allow(dead_code))]
pub fn setup(app: &AppHandle) -> tauri::Result<()> {
    let menu = Menu::default(app)?;
    if let Some(MenuItemKind::Submenu(app_menu)) = menu.items()?.into_iter().next() {
        let settings = MenuItemBuilder::with_id(SETTINGS_ID, "Ayarlar…")
            .accelerator("CmdOrCtrl+,")
            .build(app)?;
        let separator = PredefinedMenuItem::separator(app)?;
        // After "About": About, —, Ayarlar…, —, Services, …
        app_menu.insert_items(&[&separator, &settings], 1)?;
    }
    app.set_menu(menu)?;
    app.on_menu_event(handle_event);
    Ok(())
}

fn handle_event(app: &AppHandle, event: MenuEvent) {
    if event.id().as_ref() == SETTINGS_ID {
        tray::show_main_window(app);
        let _ = app.emit_to("main", "menu-action", "settings");
    }
}
