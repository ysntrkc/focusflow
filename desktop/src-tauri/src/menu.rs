//! macOS app menu: Tauri's default menu plus "Settings…" (Cmd+,), the usual
//! place for settings in Mac apps. Windows and Linux keep no menu bar; the
//! web view handles Ctrl+, there. `rebuild` runs again when the language
//! changes, to show the new label.

use tauri::menu::{Menu, MenuEvent, MenuItemBuilder, MenuItemKind, PredefinedMenuItem};
use tauri::{AppHandle, Emitter};

use crate::i18n::{self, Msg};
use crate::tray;

const SETTINGS_ID: &str = "app-settings";

#[cfg_attr(not(target_os = "macos"), allow(dead_code))]
pub fn setup(app: &AppHandle) -> tauri::Result<()> {
    rebuild(app)?;
    app.on_menu_event(handle_event);
    Ok(())
}

/// Builds the menu in the current language and installs it.
#[cfg_attr(not(target_os = "macos"), allow(dead_code))]
pub fn rebuild(app: &AppHandle) -> tauri::Result<()> {
    let menu = Menu::default(app)?;
    if let Some(MenuItemKind::Submenu(app_menu)) = menu.items()?.into_iter().next() {
        let settings = MenuItemBuilder::with_id(SETTINGS_ID, i18n::text(Msg::Settings))
            .accelerator("CmdOrCtrl+,")
            .build(app)?;
        let separator = PredefinedMenuItem::separator(app)?;
        // After "About": About, —, Settings…, —, Services, …
        app_menu.insert_items(&[&separator, &settings], 1)?;
    }
    app.set_menu(menu)?;
    Ok(())
}

fn handle_event(app: &AppHandle, event: MenuEvent) {
    if event.id().as_ref() == SETTINGS_ID {
        tray::show_main_window(app);
        let _ = app.emit_to("main", "menu-action", "settings");
    }
}
