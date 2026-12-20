use serde::{Deserialize, Serialize};
use std::fs;
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use tauri::{AppHandle, Emitter, Manager, State};
use tauri_plugin_global_shortcut::{GlobalShortcut, GlobalShortcutExt, Shortcut, ShortcutState};

use crate::tray;

const INVALID_SHORTCUT: &str =
    "En az iki farklı değiştirici tuş ve bir harf, rakam veya F1–F12 seç.";

#[derive(Clone, Deserialize, Serialize)]
pub struct ShortcutPair {
    toggle: String,
    capture: String,
}

impl Default for ShortcutPair {
    fn default() -> Self {
        Self {
            toggle: "CommandOrControl+Alt+Shift+F".into(),
            capture: "CommandOrControl+Alt+Shift+N".into(),
        }
    }
}

#[derive(Default)]
struct CurrentShortcuts {
    pair: ShortcutPair,
    registered: RegisteredShortcuts,
    error: Option<String>,
    available: bool,
}

#[derive(Default)]
struct RegisteredShortcuts {
    active: [Option<Shortcut>; 2],
    extras: Vec<Shortcut>,
}

#[derive(Default)]
pub struct ShortcutController {
    current: Mutex<CurrentShortcuts>,
    change: Mutex<()>,
}

fn parse_shortcut(accelerator: &str) -> Result<Shortcut, String> {
    let shortcut: Shortcut = accelerator
        .parse()
        .map_err(|_| INVALID_SHORTCUT.to_string())?;
    let key = shortcut.key.to_string();
    let allowed = matches!(
        key.as_bytes(),
        [b'K', b'e', b'y', b'A'..=b'Z']
            | [b'D', b'i', b'g', b'i', b't', b'0'..=b'9']
            | [b'F', b'1'..=b'9']
            | [b'F', b'1', b'0'..=b'2']
    );
    if shortcut.mods.bits().count_ones() < 2 || !allowed {
        return Err(INVALID_SHORTCUT.into());
    }
    Ok(shortcut)
}

fn parse_pair(pair: &ShortcutPair) -> Result<[Shortcut; 2], String> {
    let toggle = parse_shortcut(&pair.toggle)?;
    let capture = parse_shortcut(&pair.capture)?;
    if toggle == capture {
        return Err("İki kısayol farklı olmalı.".into());
    }
    Ok([toggle, capture])
}

trait Registrar {
    fn register(&mut self, shortcut: Shortcut) -> Result<(), String>;
    fn unregister(&mut self, shortcut: Shortcut) -> Result<(), String>;
}

impl Registrar for &GlobalShortcut<tauri::Wry> {
    fn register(&mut self, shortcut: Shortcut) -> Result<(), String> {
        GlobalShortcut::register(self, shortcut)
            .map_err(|err| format!("Bu kısayol başka bir uygulamada kullanılıyor: {err}"))
    }

    fn unregister(&mut self, shortcut: Shortcut) -> Result<(), String> {
        GlobalShortcut::unregister(self, shortcut)
            .map_err(|err| format!("Kısayol kaldırılamadı: {err}"))
    }
}

enum PairChangeError {
    Rejected(String),
    Rollback(String),
}

fn replace_pair(
    registrar: &mut impl Registrar,
    registered: &mut RegisteredShortcuts,
    new: [Shortcut; 2],
    persist: impl FnOnce() -> Result<(), String>,
) -> Result<(), PairChangeError> {
    while let Some(&key) = registered.extras.last() {
        registrar.unregister(key).map_err(|err| {
            PairChangeError::Rollback(format!("Yeni kısayol kaldırılamadı ({key}): {err}"))
        })?;
        registered.extras.pop();
    }
    let old = registered.active;
    if old == new.map(Some) {
        return persist().map_err(PairChangeError::Rejected);
    }
    let mut added = Vec::with_capacity(new.len());
    let result = (|| {
        for shortcut in &mut registered.active {
            if let Some(key) = *shortcut {
                registrar.unregister(key)?;
                *shortcut = None;
            }
        }
        for key in new {
            registrar.register(key)?;
            added.push(key);
        }
        persist()
    })();

    let Err(error) = result else {
        registered.active = new.map(Some);
        return Ok(());
    };

    let mut restore_errors = Vec::new();
    for key in added {
        if let Err(err) = registrar.unregister(key) {
            restore_errors.push(format!("Yeni kısayol kaldırılamadı ({key}): {err}"));
            registered.extras.push(key);
        }
    }
    for (slot, key) in registered.active.iter_mut().zip(old) {
        if let Some(key) = key.filter(|_| slot.is_none()) {
            if let Some(index) = registered.extras.iter().position(|extra| *extra == key) {
                registered.extras.remove(index);
            } else if let Err(err) = registrar.register(key) {
                restore_errors.push(format!("Kısayol geri yüklenemedi ({key}): {err}"));
                continue;
            }
            *slot = Some(key);
        }
    }
    if restore_errors.is_empty() {
        Err(PairChangeError::Rejected(error))
    } else {
        Err(PairChangeError::Rollback(format!(
            "{error}; {}",
            restore_errors.join("; ")
        )))
    }
}

fn settings_path(app: &AppHandle) -> Result<PathBuf, String> {
    app.path()
        .app_config_dir()
        .map(|dir| dir.join("shortcuts.json"))
        .map_err(|err| err.to_string())
}

fn read_pair(path: &Path) -> Result<ShortcutPair, String> {
    match fs::read_to_string(path) {
        Ok(contents) => {
            let pair = serde_json::from_str(&contents).map_err(|err| err.to_string())?;
            parse_pair(&pair)?;
            Ok(pair)
        }
        Err(err) if err.kind() == io::ErrorKind::NotFound => Ok(ShortcutPair::default()),
        Err(err) => Err(err.to_string()),
    }
}

fn save_pair(path: &Path, pair: &ShortcutPair) -> Result<(), String> {
    let dir = path
        .parent()
        .expect("shortcut settings have a parent directory");
    let result = (|| -> io::Result<()> {
        fs::create_dir_all(dir)?;
        let mut temp = tempfile::NamedTempFile::new_in(dir)?;
        serde_json::to_writer(temp.as_file_mut(), pair)?;
        temp.write_all(b"\n")?;
        temp.as_file().sync_all()?;
        temp.persist(path).map_err(|err| err.error)?;
        Ok(())
    })();
    result.map_err(|err| format!("Kısayollar kaydedilemedi: {err}"))
}

pub fn setup(app: &AppHandle) {
    let plugin = tauri_plugin_global_shortcut::Builder::new()
        .with_handler(|app, shortcut, event| {
            if event.state() != ShortcutState::Pressed {
                return;
            }
            let controller = app.state::<ShortcutController>();
            let action = controller.current.lock().ok().and_then(|current| {
                current
                    .registered
                    .active
                    .iter()
                    .position(|key| *key == Some(*shortcut))
            });
            match action {
                Some(0) => {
                    let _ = app.emit_to("main", "shortcut", "toggle");
                }
                Some(1) => {
                    tray::show_main_window(app);
                    let _ = app.emit_to("main", "shortcut", "capture");
                }
                _ => {}
            }
        })
        .build();

    let mut current = CurrentShortcuts::default();
    let mut errors = Vec::new();
    match settings_path(app).and_then(|path| read_pair(&path)) {
        Ok(pair) => current.pair = pair,
        Err(err) => errors.push(format!("Kısayollar okunamadı: {err}")),
    }

    match app.plugin(plugin) {
        Ok(()) => {
            current.available = true;
            let keys = parse_pair(&current.pair).expect("startup shortcuts are validated");
            for ((slot, key), label) in current
                .registered
                .active
                .iter_mut()
                .zip(keys)
                .zip(["Odak başlat/duraklat", "Hızlı ekle"])
            {
                match app.global_shortcut().register(key) {
                    Ok(()) => *slot = Some(key),
                    Err(err) => errors.push(format!("{label} ({err})")),
                }
            }
        }
        Err(err) => errors.push(err.to_string()),
    }

    let message = (!errors.is_empty()).then(|| errors.join("; "));
    current.error = message.clone();
    *app.state::<ShortcutController>().current.lock().unwrap() = current;
    if let Some(message) = message {
        let _ = app.emit_to("main", "shortcut-error", message);
    }
}

#[tauri::command]
pub fn shortcut_error_get(controller: State<'_, ShortcutController>) -> Option<String> {
    controller.current.lock().ok()?.error.clone()
}

#[tauri::command]
pub fn shortcuts_get(controller: State<'_, ShortcutController>) -> Result<ShortcutPair, String> {
    let current = controller.current.lock().map_err(|err| err.to_string())?;
    Ok(current.pair.clone())
}

#[tauri::command]
pub async fn shortcuts_set(app: AppHandle, toggle: String, capture: String) -> Result<(), String> {
    let pair = ShortcutPair { toggle, capture };
    let keys = parse_pair(&pair)?;
    let path = settings_path(&app)?;
    let controller = app.state::<ShortcutController>();
    // Serialize changes without blocking the event handler while the plugin calls the UI thread.
    let _change = controller.change.lock().map_err(|err| err.to_string())?;
    let mut registered = {
        let mut current = controller.current.lock().map_err(|err| err.to_string())?;
        if !current.available {
            return Err("Genel kısayollar kullanılamıyor.".into());
        }
        std::mem::take(&mut current.registered)
    };
    let result = replace_pair(&mut app.global_shortcut(), &mut registered, keys, || {
        save_pair(&path, &pair)
    });
    let mut current = controller.current.lock().map_err(|err| err.to_string())?;
    current.registered = registered;
    match result {
        Ok(()) => {
            current.pair = pair;
            current.error = None;
            Ok(())
        }
        Err(PairChangeError::Rejected(err)) => Err(err),
        Err(PairChangeError::Rollback(err)) => {
            current.error = Some(err.clone());
            Err(err)
        }
    }
}

#[cfg(test)]
#[path = "shortcuts_tests.rs"]
mod tests;
