use std::sync::Mutex;

use tauri::{AppHandle, Emitter, Manager, State, WebviewUrl, WebviewWindow, WebviewWindowBuilder};

use crate::i18n::{self, Msg};
use crate::tray::{self, MiniStatePayload, TrayController};

const MINI_LABEL: &str = "mini";
const MINI_WIDTH: f64 = 264.0;
const MINI_HEIGHT: f64 = 76.0;

#[derive(Default)]
pub struct MiniController(Mutex<()>);

#[tauri::command]
pub async fn mini_toggle(app: AppHandle) -> Result<(), String> {
    let controller = app.state::<MiniController>();
    let _guard = controller.0.lock().map_err(|err| err.to_string())?;
    toggle(&app).map_err(|err| err.to_string())
}

fn toggle(app: &AppHandle) -> tauri::Result<()> {
    if let Some(window) = app.get_webview_window(MINI_LABEL) {
        if window.is_visible()? {
            return window.hide();
        }
        return show(app, &window);
    }
    let window = WebviewWindowBuilder::new(app, MINI_LABEL, WebviewUrl::App("mini.html".into()))
        .title(i18n::text(Msg::MiniTimer))
        .inner_size(MINI_WIDTH, MINI_HEIGHT)
        .always_on_top(true)
        .visible_on_all_workspaces(true)
        .decorations(false)
        .transparent(true)
        .shadow(false)
        .accept_first_mouse(true)
        .skip_taskbar(true)
        .resizable(false)
        .use_https_scheme(true)
        .visible(false)
        .build()?;
    #[cfg(target_os = "macos")]
    macos::make_panel(&window)?;
    show(app, &window)
}

/// Shows the mini window. On macOS it is ordered front without activating FocusFlow, so a
/// full-screen app keeps its Space and the user stays where they were.
#[cfg(target_os = "macos")]
fn show(app: &AppHandle, _window: &WebviewWindow) -> tauri::Result<()> {
    macos::show_panel(app)
}

#[cfg(not(target_os = "macos"))]
fn show(_app: &AppHandle, window: &WebviewWindow) -> tauri::Result<()> {
    window.show()?;
    window.set_focus()
}

#[cfg(target_os = "macos")]
pub fn panel_plugin<R: tauri::Runtime>() -> tauri::plugin::TauriPlugin<R> {
    tauri_nspanel::init()
}

#[cfg(not(target_os = "macos"))]
pub fn panel_plugin<R: tauri::Runtime>() -> tauri::plugin::TauriPlugin<R> {
    tauri::plugin::Builder::new("nspanel").build()
}

/// macOS keeps a regular window of an inactive app out of another app's full-screen Space, even
/// with `FullScreenAuxiliary`. A non-activating `NSPanel` that joins all Spaces is allowed there.
#[cfg(target_os = "macos")]
mod macos {
    use tauri::{AppHandle, WebviewWindow};
    use tauri_nspanel::{
        tauri_panel, CollectionBehavior, ManagerExt, PanelLevel, StyleMask, WebviewWindowExt,
    };

    use super::MINI_LABEL;

    tauri_panel! {
        panel!(MiniPanel {
            config: {
                can_become_key_window: true,
                can_become_main_window: false,
                is_floating_panel: true
            }
        })
    }

    pub fn make_panel(window: &WebviewWindow) -> tauri::Result<()> {
        let mini = window.clone();
        let (tx, rx) = std::sync::mpsc::channel();
        window.run_on_main_thread(move || {
            let _ = tx.send(configure(&mini));
        })?;
        rx.recv().map_err(|err| tauri::Error::Anyhow(err.into()))?
    }

    fn configure(window: &WebviewWindow) -> tauri::Result<()> {
        let panel = window.to_panel::<MiniPanel<tauri::Wry>>()?;
        panel
            .add_style_mask(StyleMask::empty().nonactivating_panel().value())
            .map_err(|err| tauri::Error::Anyhow(err.into()))?;
        panel.set_level(PanelLevel::Status.value());
        panel.set_collection_behavior(
            CollectionBehavior::new()
                .can_join_all_spaces()
                .full_screen_auxiliary()
                .stationary()
                .ignores_cycle()
                .value(),
        );
        panel.set_hides_on_deactivate(false);
        panel.set_has_shadow(true);
        Ok(())
    }

    pub fn show_panel(app: &AppHandle) -> tauri::Result<()> {
        let handle = app.clone();
        app.run_on_main_thread(move || {
            if let Ok(panel) = handle.get_webview_panel(MINI_LABEL) {
                panel.show();
            }
        })
    }
}

/// Gives an open mini timer window its title in the current language.
pub fn retitle(app: &AppHandle) {
    if let Some(window) = app.get_webview_window(MINI_LABEL) {
        let _ = window.set_title(i18n::text(Msg::MiniTimer));
    }
}

#[tauri::command]
pub fn mini_snapshot(controller: State<'_, TrayController>) -> Result<MiniStatePayload, String> {
    controller.mini_snapshot()
}

#[tauri::command]
pub fn mini_action(app: AppHandle, action: String) -> Result<(), String> {
    if !matches!(action.as_str(), "start-focus" | "pause" | "resume") {
        return Err(i18n::text(Msg::InvalidMiniAction).into());
    }
    app.emit_to("main", "tray-action", action)
        .map_err(|err| err.to_string())
}

#[tauri::command]
pub fn mini_open_main(app: AppHandle) {
    tray::show_main_window(&app);
}

#[tauri::command]
pub fn mini_close(window: WebviewWindow) -> Result<(), String> {
    window.hide().map_err(|err| err.to_string())
}
