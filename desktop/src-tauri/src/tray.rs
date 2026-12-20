use crate::i18n::{self, Msg};
use crate::idle::{idle_seconds, monotonic_ms, ClockAnchor, IdleDetector};
use crate::mini;
use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::sync::{Arc, Condvar, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tauri::image::Image;
use tauri::menu::{Menu, MenuBuilder, MenuItem, MenuItemBuilder};
use tauri::tray::{TrayIcon, TrayIconBuilder};
use tauri::{AppHandle, Emitter, Manager, State};
use tauri_plugin_notification::NotificationExt;

pub const TRAY_ID: &str = "focusflow-tray";
const MAX_TOOLTIP_UTF16_UNITS: usize = 127;
const MAX_MENU_TITLE_CHARS: usize = 48;
const RUNNING_WAIT_TIMEOUT: Duration = Duration::from_secs(1);
const IDLE_WAIT_TIMEOUT: Duration = Duration::from_secs(15);
const IDLE_SAMPLE_INTERVAL: Duration = Duration::from_secs(5);
const WAKE_DRIFT_THRESHOLD: Duration = Duration::from_secs(5);
const DEFAULT_FOCUS_MINUTES: u32 = 25;
const FLOW_NUDGE_STEP_MINUTES: u32 = 25;
const MAX_TRACKED_NUDGES: usize = 200;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TimerStatus {
    Idle,
    Running,
    Paused,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TimerPhase {
    Focus,
    ShortBreak,
    LongBreak,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TimerMode {
    #[default]
    Timed,
    Flow,
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TrayStateInput {
    pub status: TimerStatus,
    pub phase: TimerPhase,
    #[serde(default)]
    pub mode: TimerMode,
    #[serde(default)]
    pub session_id: Option<String>,
    pub ends_at_epoch_ms: Option<i64>,
    pub segment_started_at_epoch_ms: Option<i64>,
    #[serde(default)]
    pub focused_before_ms: Option<i64>,
    pub paused_remaining_ms: Option<i64>,
    #[serde(default)]
    pub focus_minutes: Option<u32>,
    pub task_title: Option<String>,
}

impl Default for TrayStateInput {
    fn default() -> Self {
        Self {
            status: TimerStatus::Idle,
            phase: TimerPhase::Focus,
            mode: TimerMode::Timed,
            session_id: None,
            ends_at_epoch_ms: None,
            segment_started_at_epoch_ms: None,
            focused_before_ms: None,
            paused_remaining_ms: None,
            focus_minutes: None,
            task_title: None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TrayIconKind {
    Idle,
    Focus,
    Break,
    Paused,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TrayView {
    pub title: Option<String>,
    pub tooltip: String,
    pub icon: TrayIconKind,
    pub completed: bool,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct TimerEndedPayload {
    notified: bool,
    session_id: Option<String>,
    ends_at_epoch_ms: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MiniStatePayload {
    #[serde(flatten)]
    state: TrayStateInput,
    display: String,
    revision: u64,
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct IdleReturnedPayload {
    session_id: String,
    from_epoch_ms: i64,
    to_epoch_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
struct FlowNudge {
    session_id: String,
    threshold_minutes: u32,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct FlowNudgePayload {
    notified: bool,
    session_id: String,
    threshold_minutes: u32,
}

#[derive(Debug, Clone, PartialEq, Eq)]
struct MenuSignature {
    effective_status: TimerStatus,
    phase: TimerPhase,
    mode: TimerMode,
    task_title: Option<String>,
}

struct SharedTrayState {
    input: TrayStateInput,
    revision: u64,
    notified_session_id: Option<String>,
    notified_ends_at: Option<i64>,
    notified_nudges: HashSet<(String, u32)>,
    last_title: Option<Option<String>>,
    last_tooltip: Option<String>,
    last_icon: Option<TrayIconKind>,
    last_menu: Option<MenuSignature>,
    mini_view: Option<MiniStatePayload>,
    last_emitted_mini_revision: Option<u64>,
    idle_threshold_ms: Option<i64>,
    idle_detector: IdleDetector,
}

impl SharedTrayState {
    fn new() -> Self {
        Self {
            input: TrayStateInput::default(),
            revision: 0,
            notified_session_id: None,
            notified_ends_at: None,
            notified_nudges: HashSet::new(),
            last_title: None,
            last_tooltip: None,
            last_icon: None,
            last_menu: None,
            mini_view: None,
            last_emitted_mini_revision: None,
            idle_threshold_ms: None,
            idle_detector: IdleDetector::default(),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
struct ClockStep {
    view: TrayView,
    update_title: bool,
    update_tooltip: bool,
    update_icon: bool,
    update_menu: Option<MenuSignature>,
    should_notify: bool,
    flow_nudge: Option<FlowNudge>,
    is_actively_running: bool,
    input_snapshot: TrayStateInput,
    seen_revision: u64,
    mini_state: Option<MiniStatePayload>,
}

pub struct TrayController {
    inner: Arc<(Mutex<SharedTrayState>, Condvar)>,
}

impl Default for TrayController {
    fn default() -> Self {
        Self::new()
    }
}

impl TrayController {
    pub fn new() -> Self {
        Self {
            inner: Arc::new((Mutex::new(SharedTrayState::new()), Condvar::new())),
        }
    }

    /// Forgets the menu and tooltip the tray last showed so the clock thread
    /// redraws them in the current language. The mini timer follows on its own:
    /// its idle text changes, which bumps its revision.
    pub fn refresh_copy(&self) {
        let (lock, cvar) = &*self.inner;
        if let Ok(mut guard) = lock.lock() {
            guard.last_menu = None;
            guard.last_tooltip = None;
        }
        cvar.notify_one();
    }

    pub fn mini_snapshot(&self) -> Result<MiniStatePayload, String> {
        let (lock, _) = &*self.inner;
        let mut guard = lock.lock().map_err(|err| err.to_string())?;
        let view = compute_tray_view(&guard.input, now_epoch_ms());
        Ok(update_mini_view(&mut guard, &view))
    }
}

#[cfg(target_os = "macos")]
mod app_nap {
    use objc2::rc::Retained;
    use objc2::runtime::ProtocolObject;
    use objc2_foundation::{NSActivityOptions, NSObjectProtocol, NSProcessInfo, NSString};

    pub struct ActivityGuard {
        token: Retained<ProtocolObject<dyn NSObjectProtocol>>,
    }

    impl ActivityGuard {
        pub fn begin() -> Self {
            let info = NSProcessInfo::processInfo();
            let reason = NSString::from_str("FocusFlow timer countdown");
            let options = NSActivityOptions::UserInitiatedAllowingIdleSystemSleep;
            #[allow(unused_unsafe)]
            let token = unsafe { info.beginActivityWithOptions_reason(options, &reason) };
            Self { token }
        }
    }

    impl Drop for ActivityGuard {
        fn drop(&mut self) {
            let info = NSProcessInfo::processInfo();
            #[allow(unused_unsafe)]
            unsafe {
                info.endActivity(&self.token);
            }
        }
    }
}

#[cfg(not(target_os = "macos"))]
mod app_nap {
    pub struct ActivityGuard;

    impl ActivityGuard {
        pub fn begin() -> Self {
            Self
        }
    }
}

pub fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

fn clock_anchor() -> ClockAnchor {
    ClockAnchor {
        mono_ms: monotonic_ms(),
        epoch_ms: now_epoch_ms(),
    }
}

pub fn phase_label(phase: TimerPhase) -> &'static str {
    match phase {
        TimerPhase::Focus => i18n::text(Msg::Focus),
        TimerPhase::ShortBreak => i18n::text(Msg::ShortBreak),
        TimerPhase::LongBreak => i18n::text(Msg::LongBreak),
    }
}

fn mode_phase_label(mode: TimerMode, phase: TimerPhase) -> &'static str {
    if mode == TimerMode::Flow && phase == TimerPhase::Focus {
        i18n::text(Msg::Flow)
    } else {
        phase_label(phase)
    }
}

pub fn is_flow_focus(state: &TrayStateInput) -> bool {
    state.mode == TimerMode::Flow && state.phase == TimerPhase::Focus
}

pub fn flow_elapsed_ms(state: &TrayStateInput, now_ms: i64) -> i64 {
    let before = state.focused_before_ms.unwrap_or(0).max(0);
    if state.status != TimerStatus::Running {
        return before;
    }
    let effective_now = state.ends_at_epoch_ms.map_or(now_ms, |end| now_ms.min(end));
    let open = state
        .segment_started_at_epoch_ms
        .map(|start| effective_now.saturating_sub(start).max(0))
        .unwrap_or(0);
    before.saturating_add(open)
}

pub fn flow_nudge_threshold(elapsed_ms: i64, focus_minutes: Option<u32>) -> Option<u32> {
    let first = focus_minutes
        .filter(|&minutes| minutes > 0)
        .unwrap_or(DEFAULT_FOCUS_MINUTES);
    let first_ms = i64::from(first) * 60_000;
    if elapsed_ms < first_ms {
        return None;
    }
    let step_ms = i64::from(FLOW_NUDGE_STEP_MINUTES) * 60_000;
    let extra_steps = (elapsed_ms - first_ms) / step_ms;
    u32::try_from(i64::from(first) + extra_steps * i64::from(FLOW_NUDGE_STEP_MINUTES)).ok()
}

pub fn flow_nudge_notification_copy(threshold_minutes: u32) -> (&'static str, String) {
    (
        i18n::text(Msg::FlowNudgeTitle),
        i18n::flow_nudge_body(threshold_minutes),
    )
}

pub fn format_mm_ss(total_seconds: u64) -> String {
    let minutes = total_seconds / 60;
    let seconds = total_seconds % 60;
    format!("{minutes:02}:{seconds:02}")
}

pub fn truncate_utf16(text: &str, max_units: usize) -> String {
    if text.encode_utf16().count() <= max_units {
        return text.to_string();
    }
    if max_units == 0 {
        return String::new();
    }
    let ellipsis = '…';
    let limit = max_units.saturating_sub(ellipsis.len_utf16());
    let mut out = String::new();
    let mut units = 0;
    for ch in text.chars() {
        let ch_units = ch.len_utf16();
        if units + ch_units > limit {
            break;
        }
        out.push(ch);
        units += ch_units;
    }
    out.push(ellipsis);
    out
}

fn truncate_chars(text: &str, max_chars: usize) -> String {
    if text.chars().count() <= max_chars {
        return text.to_string();
    }
    let mut out: String = text.chars().take(max_chars.saturating_sub(1)).collect();
    out.push('…');
    out
}

pub fn is_past_end(state: &TrayStateInput, now_ms: i64) -> bool {
    state.status == TimerStatus::Running
        && matches!(state.ends_at_epoch_ms, Some(ends_at) if now_ms >= ends_at)
}

pub fn is_sleep_wake_drift(
    wall_before: SystemTime,
    wall_after: SystemTime,
    mono_elapsed: Duration,
) -> bool {
    let Ok(wall_elapsed) = wall_after.duration_since(wall_before) else {
        return false;
    };
    wall_elapsed.saturating_sub(mono_elapsed) > WAKE_DRIFT_THRESHOLD
}

fn is_already_notified(shared: &SharedTrayState, input: &TrayStateInput) -> bool {
    if let Some(session_id) = input.session_id.as_deref() {
        shared.notified_session_id.as_deref() == Some(session_id)
    } else {
        input.ends_at_epoch_ms.is_some() && shared.notified_ends_at == input.ends_at_epoch_ms
    }
}

fn mark_notified(shared: &mut SharedTrayState, input: &TrayStateInput) {
    if let Some(session_id) = &input.session_id {
        shared.notified_session_id = Some(session_id.clone());
    }
    if input.ends_at_epoch_ms.is_some() {
        shared.notified_ends_at = input.ends_at_epoch_ms;
    }
}

fn running_focus(state: &TrayStateInput) -> Option<(&str, i64)> {
    if state.phase == TimerPhase::Focus && state.status == TimerStatus::Running {
        Some((state.session_id.as_deref()?, state.ends_at_epoch_ms?))
    } else {
        None
    }
}

fn record_idle_stretch(shared: &mut SharedTrayState, state: &TrayStateInput, now: ClockAnchor) {
    if shared.idle_threshold_ms.is_none() {
        return;
    }

    let previous = running_focus(&shared.input);
    if let Some((id, deadline)) = running_focus(state) {
        if shared.idle_detector.session_id() == Some(id)
            && previous.is_some_and(|(previous_id, _)| previous_id == id)
        {
            if previous.map(|(_, previous_deadline)| previous_deadline) != Some(deadline) {
                shared
                    .idle_detector
                    .update_deadline(now.to_mono_ms(deadline));
            }
        } else {
            let started = state.segment_started_at_epoch_ms.unwrap_or(now.epoch_ms);
            shared.idle_detector.start(
                id,
                now.to_mono_ms(started.min(now.epoch_ms).min(deadline)),
                now.to_mono_ms(deadline),
            );
        }
    } else if state.phase == TimerPhase::Focus
        && state.status != TimerStatus::Idle
        && state.session_id.is_some()
        && state.session_id.as_deref() != shared.idle_detector.session_id()
    {
        shared.idle_detector.clear();
    } else if previous.is_some() {
        shared.idle_detector.stop(now.mono_ms);
    }
}

fn record_tray_state(shared: &mut SharedTrayState, state: TrayStateInput, now: ClockAnchor) {
    if is_past_end(&state, now.epoch_ms) {
        mark_notified(shared, &state);
    }
    record_idle_stretch(shared, &state, now);
    shared.input = state;
    shared.revision = shared.revision.wrapping_add(1);
}

fn update_mini_view(shared: &mut SharedTrayState, view: &TrayView) -> MiniStatePayload {
    let mut state = shared.input.clone();
    if view.completed {
        state.status = TimerStatus::Idle;
        state.mode = TimerMode::Timed;
        state.session_id = None;
        state.ends_at_epoch_ms = None;
        state.segment_started_at_epoch_ms = None;
        state.focused_before_ms = None;
        state.task_title = None;
    }

    let display = view
        .title
        .clone()
        .unwrap_or_else(|| i18n::text(Msg::Ready).into());
    let revision = if let Some(current) = &shared.mini_view {
        if current.state == state && current.display == display {
            return current.clone();
        }
        current.revision.wrapping_add(1)
    } else {
        0
    };

    let payload = MiniStatePayload {
        state,
        display,
        revision,
    };
    shared.mini_view = Some(payload.clone());
    payload
}

fn compute_clock_step(shared: &mut SharedTrayState, now_ms: i64) -> ClockStep {
    let view = compute_tray_view(&shared.input, now_ms);
    let sig = menu_signature(&shared.input, view.completed);

    let should_notify = view.completed
        && shared.input.ends_at_epoch_ms.is_some()
        && !is_already_notified(shared, &shared.input);
    if should_notify {
        let input = shared.input.clone();
        mark_notified(shared, &input);
    }

    let flow_nudge = if !view.completed
        && shared.input.status == TimerStatus::Running
        && is_flow_focus(&shared.input)
    {
        shared.input.session_id.as_deref().and_then(|session_id| {
            let elapsed_ms = flow_elapsed_ms(&shared.input, now_ms);
            let threshold = flow_nudge_threshold(elapsed_ms, shared.input.focus_minutes)?;
            let key = (session_id.to_string(), threshold);
            if shared.notified_nudges.contains(&key) {
                None
            } else {
                if shared.notified_nudges.len() >= MAX_TRACKED_NUDGES {
                    shared.notified_nudges.retain(|(id, _)| id == session_id);
                }
                shared.notified_nudges.insert(key);
                Some(FlowNudge {
                    session_id: session_id.to_string(),
                    threshold_minutes: threshold,
                })
            }
        })
    } else {
        None
    };

    let update_title = shared.last_title.as_ref() != Some(&view.title);
    if update_title {
        shared.last_title = Some(view.title.clone());
    }

    let update_tooltip = shared.last_tooltip.as_deref() != Some(view.tooltip.as_str());
    if update_tooltip {
        shared.last_tooltip = Some(view.tooltip.clone());
    }

    let update_icon = shared.last_icon != Some(view.icon);
    if update_icon {
        shared.last_icon = Some(view.icon);
    }

    let update_menu = if shared.last_menu.as_ref() != Some(&sig) {
        shared.last_menu = Some(sig.clone());
        Some(sig)
    } else {
        None
    };

    let is_actively_running = shared.input.status == TimerStatus::Running && !view.completed;

    let payload = update_mini_view(shared, &view);
    let mini_state = (shared.last_emitted_mini_revision != Some(payload.revision)).then(|| {
        shared.last_emitted_mini_revision = Some(payload.revision);
        payload
    });

    ClockStep {
        view,
        update_title,
        update_tooltip,
        update_icon,
        update_menu,
        should_notify,
        flow_nudge,
        is_actively_running,
        input_snapshot: shared.input.clone(),
        seen_revision: shared.revision,
        mini_state,
    }
}

fn has_tray_updates(step: &ClockStep) -> bool {
    step.update_title || step.update_tooltip || step.update_icon || step.update_menu.is_some()
}

pub fn icon_kind_for_state(state: &TrayStateInput, now_ms: i64) -> TrayIconKind {
    match state.status {
        TimerStatus::Idle => TrayIconKind::Idle,
        TimerStatus::Paused => TrayIconKind::Paused,
        TimerStatus::Running => {
            if is_past_end(state, now_ms) {
                TrayIconKind::Idle
            } else {
                match state.phase {
                    TimerPhase::Focus => TrayIconKind::Focus,
                    TimerPhase::ShortBreak | TimerPhase::LongBreak => TrayIconKind::Break,
                }
            }
        }
    }
}

fn format_tooltip(
    prefix: &str,
    mode: TimerMode,
    phase: TimerPhase,
    task_title: Option<&str>,
) -> String {
    let label = mode_phase_label(mode, phase);
    let trimmed_task = task_title.map(str::trim).filter(|s| !s.is_empty());
    let raw = match trimmed_task {
        Some(title) => format!("{prefix} · {label} — {title}"),
        None => format!("{prefix} · {label}"),
    };
    truncate_utf16(&raw, MAX_TOOLTIP_UTF16_UNITS)
}

pub fn compute_tray_view(state: &TrayStateInput, now_ms: i64) -> TrayView {
    match state.status {
        TimerStatus::Idle => TrayView {
            title: None,
            tooltip: "FocusFlow".to_string(),
            icon: TrayIconKind::Idle,
            completed: false,
        },
        TimerStatus::Running => {
            if let Some(ends_at) = state.ends_at_epoch_ms {
                let remaining_ms = ends_at.saturating_sub(now_ms);
                if remaining_ms <= 0 {
                    return TrayView {
                        title: None,
                        tooltip: "FocusFlow".to_string(),
                        icon: TrayIconKind::Idle,
                        completed: true,
                    };
                }
                let task_title = state.task_title.as_deref();
                if is_flow_focus(state) {
                    let elapsed_secs = (flow_elapsed_ms(state, now_ms).max(0) as u64) / 1000;
                    let text = format!("↑ {}", format_mm_ss(elapsed_secs));
                    let tooltip = format_tooltip(&text, state.mode, state.phase, task_title);
                    return TrayView {
                        title: Some(text),
                        tooltip,
                        icon: icon_kind_for_state(state, now_ms),
                        completed: false,
                    };
                }
                let remaining_secs = (remaining_ms as u64).div_ceil(1000);
                let countdown = format_mm_ss(remaining_secs);
                let tooltip = format_tooltip(&countdown, state.mode, state.phase, task_title);
                TrayView {
                    title: Some(countdown),
                    tooltip,
                    icon: icon_kind_for_state(state, now_ms),
                    completed: false,
                }
            } else {
                TrayView {
                    title: None,
                    tooltip: "FocusFlow".to_string(),
                    icon: TrayIconKind::Idle,
                    completed: false,
                }
            }
        }
        TimerStatus::Paused => {
            let task_title = state.task_title.as_deref();
            let text = if is_flow_focus(state) {
                let elapsed_secs = (state.focused_before_ms.unwrap_or(0).max(0) as u64) / 1000;
                format!("‖ ↑ {}", format_mm_ss(elapsed_secs))
            } else {
                let remaining_ms = state.paused_remaining_ms.unwrap_or(0).max(0) as u64;
                let remaining_secs = remaining_ms.div_ceil(1000);
                format!("‖ {}", format_mm_ss(remaining_secs))
            };
            let tooltip = format_tooltip(&text, state.mode, state.phase, task_title);
            TrayView {
                title: Some(text),
                tooltip,
                icon: TrayIconKind::Paused,
                completed: false,
            }
        }
    }
}

pub fn completion_notification_copy(
    phase: TimerPhase,
    mode: TimerMode,
    task_title: Option<&str>,
) -> (&'static str, String) {
    match phase {
        TimerPhase::Focus if mode == TimerMode::Flow => {
            let trimmed = task_title.map(str::trim).filter(|s| !s.is_empty());
            (
                i18n::text(Msg::FlowStoppedTitle),
                i18n::flow_stopped_body(trimmed),
            )
        }
        TimerPhase::Focus => {
            let trimmed = task_title.map(str::trim).filter(|s| !s.is_empty());
            (
                i18n::text(Msg::FocusDoneTitle),
                i18n::focus_done_body(trimmed),
            )
        }
        TimerPhase::ShortBreak | TimerPhase::LongBreak => (
            i18n::text(Msg::BreakDoneTitle),
            i18n::text(Msg::BreakDoneBody).to_string(),
        ),
    }
}

fn load_tray_icon(kind: TrayIconKind) -> tauri::Result<Image<'static>> {
    #[cfg(target_os = "macos")]
    let bytes: &[u8] = {
        let _ = kind;
        include_bytes!("../icons/tray-template.png")
    };

    #[cfg(target_os = "windows")]
    let bytes: &[u8] = match kind {
        TrayIconKind::Idle => include_bytes!("../icons/tray-idle.ico"),
        TrayIconKind::Focus => include_bytes!("../icons/tray-focus.ico"),
        TrayIconKind::Break => include_bytes!("../icons/tray-break.ico"),
        TrayIconKind::Paused => include_bytes!("../icons/tray-paused.ico"),
    };

    #[cfg(not(any(target_os = "macos", target_os = "windows")))]
    let bytes: &[u8] = match kind {
        TrayIconKind::Idle => include_bytes!("../icons/tray-idle.png"),
        TrayIconKind::Focus => include_bytes!("../icons/tray-focus.png"),
        TrayIconKind::Break => include_bytes!("../icons/tray-break.png"),
        TrayIconKind::Paused => include_bytes!("../icons/tray-paused.png"),
    };

    Image::from_bytes(bytes)
}

fn menu_signature(state: &TrayStateInput, completed: bool) -> MenuSignature {
    let effective_status = if completed {
        TimerStatus::Idle
    } else {
        state.status
    };
    let task_title = if effective_status == TimerStatus::Idle {
        None
    } else {
        state
            .task_title
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| truncate_chars(s, MAX_MENU_TITLE_CHARS))
    };
    MenuSignature {
        effective_status,
        phase: state.phase,
        mode: state.mode,
        task_title,
    }
}

fn menu_item(app: &AppHandle, id: &str, text: &str) -> tauri::Result<MenuItem<tauri::Wry>> {
    MenuItemBuilder::with_id(id, text).build(app)
}

fn build_tray_menu(app: &AppHandle, sig: &MenuSignature) -> tauri::Result<Menu<tauri::Wry>> {
    let header_text = match (sig.effective_status, sig.task_title.as_deref()) {
        (TimerStatus::Idle, _) => "FocusFlow".to_string(),
        (_, Some(title)) => title.to_string(),
        (_, None) => mode_phase_label(sig.mode, sig.phase).to_string(),
    };
    let header_item = MenuItemBuilder::with_id("task-title", header_text)
        .enabled(false)
        .build(app)?;

    let primary_item = match sig.effective_status {
        TimerStatus::Idle => menu_item(app, "start-focus", i18n::text(Msg::StartFocus))?,
        TimerStatus::Running => menu_item(app, "pause", i18n::text(Msg::Pause))?,
        TimerStatus::Paused => menu_item(app, "resume", i18n::text(Msg::Resume))?,
    };

    let mut builder = MenuBuilder::new(app)
        .item(&header_item)
        .separator()
        .item(&primary_item);

    let is_active_break = sig.effective_status != TimerStatus::Idle
        && matches!(sig.phase, TimerPhase::ShortBreak | TimerPhase::LongBreak);
    if is_active_break {
        let skip_item = menu_item(app, "skip-break", i18n::text(Msg::SkipBreak))?;
        builder = builder.item(&skip_item);
    }

    let capture_item = menu_item(app, "capture", i18n::text(Msg::QuickAdd))?;
    let mini_item = menu_item(app, "mini-toggle", i18n::text(Msg::MiniTimer))?;
    let open_item = menu_item(app, "open", i18n::text(Msg::OpenApp))?;
    let quit_item = menu_item(app, "quit", i18n::text(Msg::Quit))?;

    builder
        .separator()
        .item(&capture_item)
        .item(&mini_item)
        .item(&open_item)
        .separator()
        .item(&quit_item)
        .build()
}

pub fn show_main_window(app: &AppHandle) {
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
    }
}

fn apply_clock_step_to_tray(app: &AppHandle, tray: &TrayIcon, step: &ClockStep) {
    #[cfg(target_os = "macos")]
    if step.update_title {
        let _ = tray.set_title(step.view.title.as_deref());
    }

    if step.update_tooltip {
        let _ = tray.set_tooltip(Some(step.view.tooltip.as_str()));
    }

    #[cfg(not(target_os = "macos"))]
    if let Some(Ok(icon)) = step.update_icon.then(|| load_tray_icon(step.view.icon)) {
        let _ = tray.set_icon(Some(icon));
    }

    if let Some(Ok(menu)) = step
        .update_menu
        .as_ref()
        .map(|sig| build_tray_menu(app, sig))
    {
        let _ = tray.set_menu(Some(menu));
    }
}

fn maybe_notify_completion(app: &AppHandle, state: &TrayStateInput) {
    let focused = app
        .get_webview_window("main")
        .and_then(|window| window.is_focused().ok())
        .unwrap_or(false);

    if !focused {
        let task_title = state.task_title.as_deref();
        let (title, body) = completion_notification_copy(state.phase, state.mode, task_title);
        let _ = app.notification().builder().title(title).body(body).show();
    }

    let _ = app.emit_to(
        "main",
        "timer-ended",
        TimerEndedPayload {
            notified: !focused,
            session_id: state.session_id.clone(),
            ends_at_epoch_ms: state.ends_at_epoch_ms,
        },
    );
}

fn maybe_notify_flow_nudge(app: &AppHandle, nudge: &FlowNudge) {
    let focused = app
        .get_webview_window("main")
        .and_then(|window| window.is_focused().ok())
        .unwrap_or(false);

    if !focused {
        let (title, body) = flow_nudge_notification_copy(nudge.threshold_minutes);
        let _ = app.notification().builder().title(title).body(body).show();
    }

    let _ = app.emit_to(
        "main",
        "flow-nudge",
        FlowNudgePayload {
            notified: !focused,
            session_id: nudge.session_id.clone(),
            threshold_minutes: nudge.threshold_minutes,
        },
    );
}

pub fn setup_tray(app: &AppHandle, controller: &TrayController) -> tauri::Result<()> {
    let initial = TrayStateInput::default();
    let initial_sig = menu_signature(&initial, false);
    let menu = build_tray_menu(app, &initial_sig)?;
    let icon = load_tray_icon(TrayIconKind::Idle)?;

    #[cfg_attr(not(target_os = "macos"), allow(unused_mut))]
    let mut builder = TrayIconBuilder::with_id(TRAY_ID)
        .icon(icon)
        .tooltip("FocusFlow")
        .menu(&menu)
        .show_menu_on_left_click(true)
        .on_menu_event(|app, event| match event.id().as_ref() {
            "start-focus" => {
                let _ = app.emit_to("main", "tray-action", "start-focus");
            }
            "pause" => {
                let _ = app.emit_to("main", "tray-action", "pause");
            }
            "resume" => {
                let _ = app.emit_to("main", "tray-action", "resume");
            }
            "skip-break" => {
                let _ = app.emit_to("main", "tray-action", "skip-break");
            }
            "capture" => {
                show_main_window(app);
                let _ = app.emit_to("main", "tray-action", "capture");
            }
            "mini-toggle" => {
                let app = app.clone();
                tauri::async_runtime::spawn(async move {
                    let _ = mini::mini_toggle(app).await;
                });
            }
            "open" => {
                show_main_window(app);
            }
            "quit" => {
                app.exit(0);
            }
            _ => {}
        });

    #[cfg(target_os = "macos")]
    {
        builder = builder.icon_as_template(true);
    }

    let _tray = builder.build(app)?;

    {
        let (lock, _) = &*controller.inner;
        if let Ok(mut guard) = lock.lock() {
            guard.last_title = Some(None);
            guard.last_tooltip = Some("FocusFlow".to_string());
            guard.last_icon = Some(TrayIconKind::Idle);
            guard.last_menu = Some(initial_sig);
        }
    }

    spawn_tray_clock(app.clone(), Arc::clone(&controller.inner));
    Ok(())
}

fn spawn_tray_clock(app: AppHandle, shared: Arc<(Mutex<SharedTrayState>, Condvar)>) {
    std::thread::spawn(move || {
        let mut app_nap: Option<app_nap::ActivityGuard> = None;
        let mut next_idle_sample = Instant::now();

        loop {
            let (step, idle_sample) = {
                let (lock, _) = &*shared;
                let mut guard = match lock.lock() {
                    Ok(guard) => guard,
                    Err(_) => return,
                };
                let step = compute_clock_step(&mut guard, now_epoch_ms());
                let idle_sample = if cfg!(any(target_os = "windows", target_os = "macos"))
                    && guard.idle_detector.needs_sample()
                {
                    guard
                        .idle_threshold_ms
                        .zip(guard.idle_detector.session_id().map(str::to_string))
                } else {
                    None
                };
                (step, idle_sample)
            };

            if step.is_actively_running || idle_sample.is_some() {
                app_nap.get_or_insert_with(app_nap::ActivityGuard::begin);
            } else {
                app_nap = None;
            }

            if let Some((threshold, session_id)) = &idle_sample {
                if Instant::now() >= next_idle_sample {
                    let idle = idle_seconds();
                    let now = clock_anchor();
                    let last_input_at = idle
                        .and_then(|seconds| i64::try_from(seconds).ok())
                        .and_then(|seconds| seconds.checked_mul(1_000))
                        .and_then(|idle_ms| now.mono_ms.checked_sub(idle_ms));
                    let span = {
                        let Ok(mut guard) = shared.0.lock() else {
                            return;
                        };
                        if guard.revision != step.seen_revision
                            || guard.idle_detector.session_id() != Some(session_id.as_str())
                        {
                            // Retry with the current session and revision.
                            None
                        } else {
                            next_idle_sample = Instant::now() + IDLE_SAMPLE_INTERVAL;
                            last_input_at.and_then(|at| guard.idle_detector.sample(at, *threshold))
                        }
                    };
                    if let Some(span) = span {
                        let _ = app.emit_to(
                            "main",
                            "idle-returned",
                            IdleReturnedPayload {
                                session_id: span.session_id,
                                from_epoch_ms: now.to_epoch_ms(span.from_mono_ms),
                                to_epoch_ms: now.to_epoch_ms(span.to_mono_ms),
                            },
                        );
                        show_main_window(&app);
                    }
                }
            } else {
                next_idle_sample = Instant::now();
            }

            if let Some(payload) = &step.mini_state {
                let _ = app.emit_to("mini", "mini-state", payload);
            }

            if let Some(tray) = has_tray_updates(&step)
                .then(|| app.tray_by_id(TRAY_ID))
                .flatten()
            {
                apply_clock_step_to_tray(&app, &tray, &step);
            }

            if step.should_notify {
                maybe_notify_completion(&app, &step.input_snapshot);
            }

            if let Some(nudge) = &step.flow_nudge {
                maybe_notify_flow_nudge(&app, nudge);
            }

            let drift_sample = {
                let (lock, cvar) = &*shared;
                let guard = match lock.lock() {
                    Ok(guard) => guard,
                    Err(_) => return,
                };
                if guard.revision != step.seen_revision {
                    None
                } else {
                    let mut wait_duration = if step.is_actively_running {
                        RUNNING_WAIT_TIMEOUT
                    } else {
                        IDLE_WAIT_TIMEOUT
                    };
                    if idle_sample.is_some() && guard.idle_detector.needs_sample() {
                        wait_duration = wait_duration
                            .min(next_idle_sample.saturating_duration_since(Instant::now()));
                    }
                    let wall_before = SystemTime::now();
                    let mono_before = Instant::now();
                    let wait_result = cvar.wait_timeout(guard, wait_duration);
                    match wait_result {
                        Ok((guard, _)) => drop(guard),
                        Err(_) => return,
                    }
                    let wall_after = SystemTime::now();
                    let mono_elapsed = mono_before.elapsed();
                    Some((wall_before, wall_after, mono_elapsed))
                }
            };

            let woke_from_sleep =
                drift_sample.is_some_and(|(wall_before, wall_after, mono_elapsed)| {
                    is_sleep_wake_drift(wall_before, wall_after, mono_elapsed)
                });
            if woke_from_sleep {
                let _ = app.emit_to("main", "system-wake", ());
            }
        }
    });
}

#[tauri::command]
pub fn tray_state(
    controller: State<'_, TrayController>,
    state: TrayStateInput,
) -> Result<(), String> {
    let now = clock_anchor();
    let (lock, cvar) = &*controller.inner;
    let Ok(mut guard) = lock.lock() else {
        return Err("tray state lock poisoned".to_string());
    };

    record_tray_state(&mut guard, state, now);
    drop(guard);
    cvar.notify_one();
    Ok(())
}

#[tauri::command]
pub fn idle_config(
    controller: State<'_, TrayController>,
    threshold_seconds: Option<u64>,
) -> Result<(), String> {
    let threshold_ms = threshold_seconds
        .map(|seconds| {
            i64::try_from(seconds)
                .ok()
                .and_then(|seconds| seconds.checked_mul(1_000))
                .filter(|&milliseconds| milliseconds > 0)
                .ok_or_else(|| i18n::text(Msg::InvalidIdle).to_string())
        })
        .transpose()?;
    let now = clock_anchor();
    let (lock, cvar) = &*controller.inner;
    let mut guard = lock.lock().map_err(|err| err.to_string())?;
    if guard.idle_threshold_ms != threshold_ms {
        guard.idle_threshold_ms = threshold_ms;
        if threshold_ms.is_none() {
            guard.idle_detector.clear();
        } else if let Some((id, deadline)) = running_focus(&guard.input) {
            if guard.idle_detector.session_id().is_none() {
                let id = id.to_string();
                let deadline = now.to_mono_ms(deadline);
                guard
                    .idle_detector
                    .start(&id, now.mono_ms.min(deadline), deadline);
            }
        }
        guard.revision = guard.revision.wrapping_add(1);
        drop(guard);
        cvar.notify_one();
    }
    Ok(())
}

fn reset_idle(shared: &mut SharedTrayState) {
    shared.idle_detector.clear();
    shared.revision = shared.revision.wrapping_add(1);
}

#[tauri::command]
pub fn idle_reset(controller: State<'_, TrayController>) -> Result<(), String> {
    let (lock, cvar) = &*controller.inner;
    let mut guard = lock.lock().map_err(|err| err.to_string())?;
    reset_idle(&mut guard);
    drop(guard);
    cvar.notify_one();
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn record_tray_state_input(shared: &mut SharedTrayState, input: TrayStateInput, now_ms: i64) {
        record_tray_state(
            shared,
            input,
            ClockAnchor {
                epoch_ms: now_ms,
                mono_ms: now_ms,
            },
        );
    }

    #[test]
    fn should_keep_focus_stretch_after_finish_until_sign_out() {
        let mut shared = SharedTrayState::new();
        shared.idle_threshold_ms = Some(5_000);
        let running = TrayStateInput {
            status: TimerStatus::Running,
            session_id: Some("focus".into()),
            ends_at_epoch_ms: Some(60_000),
            ..TrayStateInput::default()
        };
        record_tray_state_input(&mut shared, running, 10_000);
        shared.idle_detector.sample(8_000, 5_000);

        record_tray_state_input(&mut shared, TrayStateInput::default(), 25_000);
        let span = shared.idle_detector.sample(32_000, 5_000).unwrap();
        assert_eq!((span.from_mono_ms, span.to_mono_ms), (10_000, 25_000));
        reset_idle(&mut shared);
        assert!(!shared.idle_detector.needs_sample());
    }

    #[test]
    fn should_clip_using_the_segment_boundary_and_monotonic_deadline() {
        let mut shared = SharedTrayState::new();
        shared.idle_threshold_ms = Some(5_000);
        let running = TrayStateInput {
            status: TimerStatus::Running,
            session_id: Some("focus".into()),
            ends_at_epoch_ms: Some(100_000),
            segment_started_at_epoch_ms: Some(70_000),
            ..TrayStateInput::default()
        };
        record_tray_state(
            &mut shared,
            running,
            ClockAnchor {
                epoch_ms: 75_000,
                mono_ms: 15_000,
            },
        );
        shared.idle_detector.sample(5_000, 5_000);
        let returned = ClockAnchor {
            epoch_ms: 250_000,
            mono_ms: 50_000,
        };
        record_tray_state(&mut shared, TrayStateInput::default(), returned);
        let span = shared.idle_detector.sample(50_000, 5_000).unwrap();
        assert_eq!(returned.to_epoch_ms(span.from_mono_ms), 210_000);
        assert_eq!(returned.to_epoch_ms(span.to_mono_ms), 240_000);
    }

    #[test]
    fn should_keep_snapshot_and_events_ordered_across_clock_updates() {
        let mut shared = SharedTrayState::new();
        let running = TrayStateInput {
            status: TimerStatus::Running,
            session_id: Some("focus".into()),
            ends_at_epoch_ms: Some(60_000),
            ..TrayStateInput::default()
        };
        record_tray_state_input(&mut shared, running, 10_000);
        let first = compute_clock_step(&mut shared, 10_000).mini_state.unwrap();
        let view = compute_tray_view(&shared.input, 11_000);
        let snapshot = update_mini_view(&mut shared, &view);
        assert!(snapshot.revision > first.revision);
        let next = compute_clock_step(&mut shared, 11_000).mini_state.unwrap();
        assert_eq!(snapshot, next);
        assert!(compute_clock_step(&mut shared, 11_000).mini_state.is_none());
    }

    #[test]
    fn should_publish_mini_payload_when_display_or_fields_change() {
        let mut shared = SharedTrayState::new();
        let running = TrayStateInput {
            status: TimerStatus::Running,
            session_id: Some("focus".into()),
            ends_at_epoch_ms: Some(60_000),
            ..TrayStateInput::default()
        };
        record_tray_state_input(&mut shared, running, 10_000);
        let first = compute_clock_step(&mut shared, 10_000).mini_state.unwrap();
        assert_eq!(first.display, "00:50");
        assert!(compute_clock_step(&mut shared, 10_200).mini_state.is_none());
        assert_eq!(
            compute_clock_step(&mut shared, 11_000)
                .mini_state
                .unwrap()
                .display,
            "00:49"
        );
        let ended = compute_clock_step(&mut shared, 60_000).mini_state.unwrap();
        assert_eq!(ended.state.status, TimerStatus::Idle);
        assert_eq!(ended.display, "Hazır");
        assert!(compute_clock_step(&mut shared, 61_000).mini_state.is_none());
    }

    #[test]
    fn should_format_running_focus_countdown_and_icon() {
        let state = TrayStateInput {
            status: TimerStatus::Running,
            phase: TimerPhase::Focus,
            session_id: Some("sess-1".to_string()),
            ends_at_epoch_ms: Some(1_000_000 + 1_453_000),
            task_title: Some("Tez bölüm 2".to_string()),
            ..TrayStateInput::default()
        };

        let view = compute_tray_view(&state, 1_000_000);
        assert_eq!(view.title.as_deref(), Some("24:13"));
        assert_eq!(view.tooltip, "24:13 · Odak — Tez bölüm 2");
        assert_eq!(view.icon, TrayIconKind::Focus);
        assert!(!view.completed);
    }

    #[test]
    fn should_map_running_breaks_to_break_icon() {
        let short_break = TrayStateInput {
            status: TimerStatus::Running,
            phase: TimerPhase::ShortBreak,
            session_id: Some("sess-break-1".to_string()),
            ends_at_epoch_ms: Some(10_000 + 300_000),
            ..TrayStateInput::default()
        };
        let long_break = TrayStateInput {
            phase: TimerPhase::LongBreak,
            ..short_break.clone()
        };

        let short_view = compute_tray_view(&short_break, 10_000);
        assert_eq!(short_view.icon, TrayIconKind::Break);
        assert_eq!(short_view.title.as_deref(), Some("05:00"));
        assert_eq!(short_view.tooltip, "05:00 · Kısa mola");

        let long_view = compute_tray_view(&long_break, 10_000);
        assert_eq!(long_view.icon, TrayIconKind::Break);
        assert_eq!(long_view.tooltip, "05:00 · Uzun mola");
    }

    #[test]
    fn should_format_paused_state_with_pause_prefix_and_icon() {
        let state = TrayStateInput {
            status: TimerStatus::Paused,
            phase: TimerPhase::Focus,
            session_id: Some("sess-paused-1".to_string()),
            paused_remaining_ms: Some(1_452_001),
            task_title: Some("Literatür taraması".to_string()),
            ..TrayStateInput::default()
        };

        let view = compute_tray_view(&state, 5_000_000);
        assert_eq!(view.title.as_deref(), Some("‖ 24:13"));
        assert_eq!(view.tooltip, "‖ 24:13 · Odak — Literatür taraması");
        assert_eq!(view.icon, TrayIconKind::Paused);
        assert!(!view.completed);
    }

    #[test]
    fn should_clear_title_and_use_idle_icon_when_idle() {
        let state = TrayStateInput::default();
        let view = compute_tray_view(&state, 1_000_000);

        assert_eq!(view.title, None);
        assert_eq!(view.tooltip, "FocusFlow");
        assert_eq!(view.icon, TrayIconKind::Idle);
        assert!(!view.completed);
    }

    #[test]
    fn should_mark_completed_and_return_idle_view_when_past_end() {
        let state = TrayStateInput {
            status: TimerStatus::Running,
            phase: TimerPhase::Focus,
            session_id: Some("sess-end-1".to_string()),
            ends_at_epoch_ms: Some(2_000_000),
            task_title: Some("Deney analizi".to_string()),
            ..TrayStateInput::default()
        };

        let at_end = compute_tray_view(&state, 2_000_000);
        assert_eq!(at_end.title, None);
        assert_eq!(at_end.tooltip, "FocusFlow");
        assert_eq!(at_end.icon, TrayIconKind::Idle);
        assert!(at_end.completed);

        let after_end = compute_tray_view(&state, 2_005_000);
        assert!(after_end.completed);
        assert_eq!(after_end.icon, TrayIconKind::Idle);
    }

    #[test]
    fn should_truncate_long_tooltip_within_windows_127_utf16_limit() {
        let long_title = "Çalışma notu 🚀 ".repeat(20);
        let state = TrayStateInput {
            status: TimerStatus::Running,
            phase: TimerPhase::Focus,
            session_id: Some("sess-long-1".to_string()),
            ends_at_epoch_ms: Some(500_000),
            task_title: Some(long_title),
            ..TrayStateInput::default()
        };

        let view = compute_tray_view(&state, 400_000);
        assert!(view.tooltip.encode_utf16().count() <= MAX_TOOLTIP_UTF16_UNITS);
        assert!(view.tooltip.ends_with('…'));
    }

    #[test]
    fn should_notify_once_per_session_id() {
        let mut shared = SharedTrayState::new();
        let session_one = TrayStateInput {
            status: TimerStatus::Running,
            phase: TimerPhase::Focus,
            session_id: Some("sess-1".to_string()),
            ends_at_epoch_ms: Some(2_000_000),
            task_title: Some("Bölüm 1".to_string()),
            ..TrayStateInput::default()
        };

        record_tray_state_input(&mut shared, session_one.clone(), 1_900_000);
        let running = compute_clock_step(&mut shared, 1_900_000);
        assert!(!running.should_notify);
        assert!(running.is_actively_running);

        let first_end = compute_clock_step(&mut shared, 2_000_000);
        assert!(first_end.should_notify);
        assert!(!first_end.is_actively_running);
        assert_eq!(shared.notified_session_id.as_deref(), Some("sess-1"));

        let second_end = compute_clock_step(&mut shared, 2_001_000);
        assert!(!second_end.should_notify);

        // Even after going idle and receiving a stale snapshot for the same session, never re-notify.
        record_tray_state_input(&mut shared, TrayStateInput::default(), 2_002_000);
        record_tray_state_input(&mut shared, session_one, 1_950_000);
        let replay_end = compute_clock_step(&mut shared, 2_003_000);
        assert!(!replay_end.should_notify);

        // A new session notifies normally.
        let session_two = TrayStateInput {
            status: TimerStatus::Running,
            phase: TimerPhase::Focus,
            session_id: Some("sess-2".to_string()),
            ends_at_epoch_ms: Some(3_000_000),
            ..TrayStateInput::default()
        };
        record_tray_state_input(&mut shared, session_two, 2_500_000);
        let second_session_end = compute_clock_step(&mut shared, 3_000_000);
        assert!(second_session_end.should_notify);
        assert_eq!(shared.notified_session_id.as_deref(), Some("sess-2"));
    }

    #[test]
    fn should_not_notify_when_tray_state_received_already_past_end() {
        let mut shared = SharedTrayState::new();
        let already_ended = TrayStateInput {
            status: TimerStatus::Running,
            phase: TimerPhase::Focus,
            session_id: Some("sess-past".to_string()),
            ends_at_epoch_ms: Some(1_000_000),
            task_title: Some("Biten görev".to_string()),
            ..TrayStateInput::default()
        };

        record_tray_state_input(&mut shared, already_ended, 1_000_500);
        assert_eq!(shared.notified_session_id.as_deref(), Some("sess-past"));

        let step = compute_clock_step(&mut shared, 1_000_500);
        assert!(step.view.completed);
        assert!(!step.should_notify);
        assert_eq!(step.view.icon, TrayIconKind::Idle);
    }

    #[test]
    fn should_diff_icon_menu_and_skip_redundant_idle_updates() {
        let mut shared = SharedTrayState::new();
        let idle = TrayStateInput::default();
        shared.last_title = Some(None);
        shared.last_tooltip = Some("FocusFlow".to_string());
        shared.last_icon = Some(TrayIconKind::Idle);
        shared.last_menu = Some(menu_signature(&idle, false));

        // Idle timeout wakeup with unchanged state produces no tray updates.
        let idle_step = compute_clock_step(&mut shared, 1_000_000);
        assert!(!has_tray_updates(&idle_step));

        // Transition to running updates title, tooltip, icon and menu.
        let running = TrayStateInput {
            status: TimerStatus::Running,
            phase: TimerPhase::Focus,
            session_id: Some("sess-diff".to_string()),
            ends_at_epoch_ms: Some(1_060_000),
            task_title: Some("Taslak".to_string()),
            ..TrayStateInput::default()
        };
        record_tray_state_input(&mut shared, running, 1_000_000);
        let first_running = compute_clock_step(&mut shared, 1_000_000);
        assert!(first_running.update_title);
        assert!(first_running.update_tooltip);
        assert!(first_running.update_icon);
        assert!(first_running.update_menu.is_some());

        // Next second updates title and tooltip, not icon or menu.
        let next_second = compute_clock_step(&mut shared, 1_001_000);
        assert!(next_second.update_title);
        assert!(next_second.update_tooltip);
        assert!(!next_second.update_icon);
        assert!(next_second.update_menu.is_none());
    }

    #[test]
    fn should_detect_sleep_wake_drift_only_when_gap_exceeds_five_seconds() {
        let base = UNIX_EPOCH + Duration::from_secs(1_700_000_000);

        // Normal 1 s and 15 s waits with matching monotonic elapsed time.
        assert!(!is_sleep_wake_drift(
            base,
            base + Duration::from_secs(1),
            Duration::from_secs(1),
        ));
        assert!(!is_sleep_wake_drift(
            base,
            base + Duration::from_secs(15),
            Duration::from_secs(15),
        ));

        // Exact 5 s gap is not over 5 s.
        assert!(!is_sleep_wake_drift(
            base,
            base + Duration::from_secs(6),
            Duration::from_secs(1),
        ));

        // Gap over 5 s signals system wake.
        assert!(is_sleep_wake_drift(
            base,
            base + Duration::from_millis(6_001),
            Duration::from_secs(1),
        ));
        assert!(is_sleep_wake_drift(
            base,
            base + Duration::from_secs(120),
            Duration::from_secs(15),
        ));

        // Backwards wall-clock jump or slower wall clock never triggers wake.
        assert!(!is_sleep_wake_drift(
            base + Duration::from_secs(10),
            base,
            Duration::from_secs(1),
        ));
        assert!(!is_sleep_wake_drift(
            base,
            base + Duration::from_secs(1),
            Duration::from_secs(10),
        ));
    }

    #[test]
    fn should_format_running_and_paused_flow_text_from_segments_not_cap() {
        let running = TrayStateInput {
            status: TimerStatus::Running,
            phase: TimerPhase::Focus,
            mode: TimerMode::Flow,
            session_id: Some("flow-1".to_string()),
            ends_at_epoch_ms: Some(1_000_000 + 10_800_000),
            segment_started_at_epoch_ms: Some(1_000_000 + 2_000_000),
            focused_before_ms: Some(2_000_000),
            task_title: Some("Tez yazımı".to_string()),
            ..TrayStateInput::default()
        };

        // At t = 1_000_000 + 3_012_000: closed 2000s + open 1012s = 3012s = 50:12.
        let view = compute_tray_view(&running, 1_000_000 + 3_012_000);
        assert_eq!(view.title.as_deref(), Some("↑ 50:12"));
        assert_eq!(view.tooltip, "↑ 50:12 · Akış — Tez yazımı");
        assert_eq!(view.icon, TrayIconKind::Focus);
        assert!(!view.completed);

        // Moving ends_at (e.g. after EXCLUDE) must not skew elapsed flow time.
        let shifted_cap = TrayStateInput {
            ends_at_epoch_ms: Some(1_000_000 + 12_000_000),
            ..running.clone()
        };
        let shifted_view = compute_tray_view(&shifted_cap, 1_000_000 + 3_012_000);
        assert_eq!(shifted_view.title.as_deref(), Some("↑ 50:12"));

        let paused = TrayStateInput {
            status: TimerStatus::Paused,
            phase: TimerPhase::Focus,
            mode: TimerMode::Flow,
            session_id: Some("flow-1".to_string()),
            focused_before_ms: Some(3_012_000),
            paused_remaining_ms: Some(7_788_000),
            task_title: Some("Tez yazımı".to_string()),
            ..TrayStateInput::default()
        };
        let paused_view = compute_tray_view(&paused, 1_000_000 + 4_000_000);
        assert_eq!(paused_view.title.as_deref(), Some("‖ ↑ 50:12"));
        assert_eq!(paused_view.tooltip, "‖ ↑ 50:12 · Akış — Tez yazımı");
        assert_eq!(paused_view.icon, TrayIconKind::Paused);
    }

    #[test]
    fn should_dedupe_flow_nudges_by_session_id_and_threshold() {
        let mut shared = SharedTrayState::new();
        let start = 1_000_000;
        let flow = TrayStateInput {
            status: TimerStatus::Running,
            phase: TimerPhase::Focus,
            mode: TimerMode::Flow,
            session_id: Some("flow-nudge-1".to_string()),
            ends_at_epoch_ms: Some(start + 10_800_000),
            segment_started_at_epoch_ms: Some(start),
            focused_before_ms: Some(0),
            focus_minutes: Some(50),
            ..TrayStateInput::default()
        };
        record_tray_state_input(&mut shared, flow, start);

        // Before 50 min: no nudge.
        assert!(
            compute_clock_step(&mut shared, start + 49 * 60_000 + 59_000)
                .flow_nudge
                .is_none()
        );

        // At 50 min: first nudge fires once.
        let first = compute_clock_step(&mut shared, start + 50 * 60_000);
        assert_eq!(
            first.flow_nudge,
            Some(FlowNudge {
                session_id: "flow-nudge-1".to_string(),
                threshold_minutes: 50,
            })
        );
        assert_eq!(
            flow_nudge_notification_copy(50).1,
            "50 dk oldu — mola ister misin?"
        );

        // Next tick still in [50, 75): deduped.
        assert!(compute_clock_step(&mut shared, start + 50 * 60_000 + 1_000)
            .flow_nudge
            .is_none());

        // Pause at 55 min, resume 10 min later with focused_before_ms = 55 min: 50 stays deduped.
        let resumed = TrayStateInput {
            status: TimerStatus::Running,
            phase: TimerPhase::Focus,
            mode: TimerMode::Flow,
            session_id: Some("flow-nudge-1".to_string()),
            ends_at_epoch_ms: Some(start + 10_800_000 + 10 * 60_000),
            segment_started_at_epoch_ms: Some(start + 65 * 60_000),
            focused_before_ms: Some(55 * 60_000),
            focus_minutes: Some(50),
            ..TrayStateInput::default()
        };
        record_tray_state_input(&mut shared, resumed, start + 65 * 60_000);
        assert!(compute_clock_step(&mut shared, start + 65 * 60_000)
            .flow_nudge
            .is_none());

        // 20 minutes after resume (75 focused minutes): next nudge fires once.
        let second = compute_clock_step(&mut shared, start + 85 * 60_000);
        assert_eq!(
            second.flow_nudge,
            Some(FlowNudge {
                session_id: "flow-nudge-1".to_string(),
                threshold_minutes: 75,
            })
        );
        assert!(compute_clock_step(&mut shared, start + 86 * 60_000)
            .flow_nudge
            .is_none());

        // A new session gets its own 50 min nudge.
        let second_session = TrayStateInput {
            status: TimerStatus::Running,
            phase: TimerPhase::Focus,
            mode: TimerMode::Flow,
            session_id: Some("flow-nudge-2".to_string()),
            ends_at_epoch_ms: Some(start + 20_000_000 + 10_800_000),
            segment_started_at_epoch_ms: Some(start + 20_000_000),
            focused_before_ms: Some(0),
            focus_minutes: Some(50),
            ..TrayStateInput::default()
        };
        record_tray_state_input(&mut shared, second_session, start + 20_000_000);
        let new_session_nudge = compute_clock_step(&mut shared, start + 20_000_000 + 50 * 60_000);
        assert_eq!(
            new_session_nudge.flow_nudge,
            Some(FlowNudge {
                session_id: "flow-nudge-2".to_string(),
                threshold_minutes: 50,
            })
        );
    }

    #[test]
    fn should_not_emit_flow_nudge_at_cap_completion() {
        let mut shared = SharedTrayState::new();
        let start = 1_000_000;
        let flow = TrayStateInput {
            status: TimerStatus::Running,
            phase: TimerPhase::Focus,
            mode: TimerMode::Flow,
            session_id: Some("flow-cap".to_string()),
            ends_at_epoch_ms: Some(start + 180 * 60_000),
            segment_started_at_epoch_ms: Some(start),
            focused_before_ms: Some(0),
            focus_minutes: Some(30),
            ..TrayStateInput::default()
        };
        record_tray_state_input(&mut shared, flow, start);
        let at_cap = compute_clock_step(&mut shared, start + 180 * 60_000);
        assert!(at_cap.view.completed);
        assert!(at_cap.should_notify);
        assert!(at_cap.flow_nudge.is_none());
    }
}
