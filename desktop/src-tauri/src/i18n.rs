//! Interface language for the native shell (tray menu, app menu, mini timer
//! title, notifications, error messages). The web view owns the choice and
//! sends it with `locale_set` on start and on every change; Turkish is the
//! default until it does.

use std::sync::atomic::{AtomicU8, Ordering};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Locale {
    Tr,
    En,
}

static CURRENT: AtomicU8 = AtomicU8::new(0);

impl Locale {
    pub fn parse(code: &str) -> Option<Self> {
        match code {
            "tr" => Some(Self::Tr),
            "en" => Some(Self::En),
            _ => None,
        }
    }
}

pub fn current() -> Locale {
    match CURRENT.load(Ordering::Relaxed) {
        1 => Locale::En,
        _ => Locale::Tr,
    }
}

/// Returns true when the language changed.
pub fn set(locale: Locale) -> bool {
    let value = match locale {
        Locale::Tr => 0,
        Locale::En => 1,
    };
    CURRENT.swap(value, Ordering::Relaxed) != value
}

#[derive(Debug, Clone, Copy)]
pub enum Msg {
    Focus,
    ShortBreak,
    LongBreak,
    Flow,
    Ready,
    StartFocus,
    Pause,
    Resume,
    SkipBreak,
    QuickAdd,
    MiniTimer,
    OpenApp,
    Quit,
    Settings,
    FlowNudgeTitle,
    FlowStoppedTitle,
    FocusDoneTitle,
    BreakDoneTitle,
    BreakDoneBody,
    InvalidIdle,
    InvalidMiniAction,
    InvalidShortcut,
    ShortcutsMustDiffer,
}

pub fn text(msg: Msg) -> &'static str {
    text_for(current(), msg)
}

fn text_for(locale: Locale, msg: Msg) -> &'static str {
    match (locale, msg) {
        (Locale::Tr, Msg::Focus) => "Odak",
        (Locale::En, Msg::Focus) => "Focus",
        (Locale::Tr, Msg::ShortBreak) => "Kısa mola",
        (Locale::En, Msg::ShortBreak) => "Short break",
        (Locale::Tr, Msg::LongBreak) => "Uzun mola",
        (Locale::En, Msg::LongBreak) => "Long break",
        (Locale::Tr, Msg::Flow) => "Akış",
        (Locale::En, Msg::Flow) => "Flow",
        (Locale::Tr, Msg::Ready) => "Hazır",
        (Locale::En, Msg::Ready) => "Ready",
        (Locale::Tr, Msg::StartFocus) => "Odaklan",
        (Locale::En, Msg::StartFocus) => "Focus",
        (Locale::Tr, Msg::Pause) => "Duraklat",
        (Locale::En, Msg::Pause) => "Pause",
        (Locale::Tr, Msg::Resume) => "Devam et",
        (Locale::En, Msg::Resume) => "Resume",
        (Locale::Tr, Msg::SkipBreak) => "Molayı atla",
        (Locale::En, Msg::SkipBreak) => "Skip break",
        (Locale::Tr, Msg::QuickAdd) => "Hızlı ekle",
        (Locale::En, Msg::QuickAdd) => "Quick add",
        (Locale::Tr, Msg::MiniTimer) => "Mini zamanlayıcı",
        (Locale::En, Msg::MiniTimer) => "Mini timer",
        (Locale::Tr, Msg::OpenApp) => "FocusFlow'u aç",
        (Locale::En, Msg::OpenApp) => "Open FocusFlow",
        (Locale::Tr, Msg::Quit) => "Çıkış",
        (Locale::En, Msg::Quit) => "Quit",
        (Locale::Tr, Msg::Settings) => "Ayarlar…",
        (Locale::En, Msg::Settings) => "Settings…",
        (Locale::Tr, Msg::FlowNudgeTitle) => "Akış hatırlatması",
        (Locale::En, Msg::FlowNudgeTitle) => "Flow reminder",
        (Locale::Tr, Msg::FlowStoppedTitle) => "Akış durdu",
        (Locale::En, Msg::FlowStoppedTitle) => "Flow stopped",
        (Locale::Tr, Msg::FocusDoneTitle) => "Odak tamamlandı",
        (Locale::En, Msg::FocusDoneTitle) => "Focus complete",
        (Locale::Tr, Msg::BreakDoneTitle) => "Mola bitti",
        (Locale::En, Msg::BreakDoneTitle) => "Break over",
        (Locale::Tr, Msg::BreakDoneBody) => "Yeni bir odak oturumu başlatmaya hazırsın.",
        (Locale::En, Msg::BreakDoneBody) => "You are ready to start a new focus session.",
        (Locale::Tr, Msg::InvalidIdle) => "Geçersiz boşta kalma süresi.",
        (Locale::En, Msg::InvalidIdle) => "Invalid idle time.",
        (Locale::Tr, Msg::InvalidMiniAction) => "Geçersiz zamanlayıcı eylemi.",
        (Locale::En, Msg::InvalidMiniAction) => "Invalid timer action.",
        (Locale::Tr, Msg::InvalidShortcut) => {
            "En az iki farklı değiştirici tuş ve bir harf, rakam veya F1–F12 seç."
        }
        (Locale::En, Msg::InvalidShortcut) => {
            "Pick at least two different modifier keys and a letter, digit or F1–F12."
        }
        (Locale::Tr, Msg::ShortcutsMustDiffer) => "İki kısayol farklı olmalı.",
        (Locale::En, Msg::ShortcutsMustDiffer) => "The two shortcuts must differ.",
    }
}

pub fn flow_nudge_body(minutes: u32) -> String {
    flow_nudge_body_for(current(), minutes)
}

fn flow_nudge_body_for(locale: Locale, minutes: u32) -> String {
    match locale {
        Locale::Tr => format!("{minutes} dk oldu — mola ister misin?"),
        Locale::En => format!("It's been {minutes} min — want a break?"),
    }
}

pub fn flow_stopped_body(task_title: Option<&str>) -> String {
    flow_stopped_body_for(current(), task_title)
}

fn flow_stopped_body_for(locale: Locale, task_title: Option<&str>) -> String {
    match (locale, task_title) {
        (Locale::Tr, Some(title)) => format!("{title} — akış 3 saat sınırında durdu."),
        (Locale::Tr, None) => "Akış 3 saat sınırında durdu.".to_string(),
        (Locale::En, Some(title)) => format!("{title} — flow stopped at the 3-hour limit."),
        (Locale::En, None) => "Flow stopped at the 3-hour limit.".to_string(),
    }
}

pub fn focus_done_body(task_title: Option<&str>) -> String {
    focus_done_body_for(current(), task_title)
}

fn focus_done_body_for(locale: Locale, task_title: Option<&str>) -> String {
    match (locale, task_title) {
        (Locale::Tr, Some(title)) => format!("{title} — nerede kaldığını not edebilirsin."),
        (Locale::Tr, None) => "Nerede kaldığını not edebilirsin.".to_string(),
        (Locale::En, Some(title)) => format!("{title} — you can note where you left off."),
        (Locale::En, None) => "You can note where you left off.".to_string(),
    }
}

pub fn shortcut_in_use(err: &str) -> String {
    shortcut_in_use_for(current(), err)
}

fn shortcut_in_use_for(locale: Locale, err: &str) -> String {
    match locale {
        Locale::Tr => format!("Bu kısayol başka bir uygulamada kullanılıyor: {err}"),
        Locale::En => format!("This shortcut is used by another app: {err}"),
    }
}

pub fn shortcut_unregister_failed(err: &str) -> String {
    shortcut_unregister_failed_for(current(), err)
}

fn shortcut_unregister_failed_for(locale: Locale, err: &str) -> String {
    match locale {
        Locale::Tr => format!("Kısayol kaldırılamadı: {err}"),
        Locale::En => format!("Could not remove the shortcut: {err}"),
    }
}

/// Called by the web view on start and whenever the user picks a language.
#[tauri::command]
pub fn locale_set(
    app: tauri::AppHandle,
    controller: tauri::State<'_, crate::tray::TrayController>,
    locale: String,
) -> Result<(), String> {
    let locale = Locale::parse(&locale).ok_or_else(|| format!("Unsupported locale: {locale}"))?;
    if !set(locale) {
        return Ok(());
    }
    controller.refresh_copy();
    #[cfg(target_os = "macos")]
    crate::menu::rebuild(&app).map_err(|err| err.to_string())?;
    crate::mini::retitle(&app);
    #[cfg(not(target_os = "macos"))]
    let _ = app;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    // The process-wide language stays Turkish in tests: other modules' tests
    // assert Turkish copy, so these check each language without switching it.
    #[test]
    fn should_give_each_language_its_copy_when_asked() {
        assert_eq!(Locale::parse("en"), Some(Locale::En));
        assert_eq!(Locale::parse("de"), None);
        assert_eq!(current(), Locale::Tr);
        assert_eq!(text_for(Locale::Tr, Msg::Quit), "Çıkış");
        assert_eq!(text_for(Locale::En, Msg::Quit), "Quit");
        assert_eq!(
            flow_nudge_body_for(Locale::En, 50),
            "It's been 50 min — want a break?"
        );
        assert_eq!(
            flow_nudge_body_for(Locale::Tr, 50),
            "50 dk oldu — mola ister misin?"
        );
        assert_eq!(
            focus_done_body_for(Locale::En, Some("Chapter 2")),
            "Chapter 2 — you can note where you left off."
        );
        assert_eq!(
            flow_stopped_body_for(Locale::En, None),
            "Flow stopped at the 3-hour limit."
        );
    }
}
