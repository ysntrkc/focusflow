#[derive(Clone, Copy)]
pub struct ClockAnchor {
    pub epoch_ms: i64,
    pub mono_ms: i64,
}

impl ClockAnchor {
    pub fn to_mono_ms(self, epoch_ms: i64) -> i64 {
        self.mono_ms
            .saturating_add(epoch_ms.saturating_sub(self.epoch_ms))
    }

    pub fn to_epoch_ms(self, mono_ms: i64) -> i64 {
        self.epoch_ms
            .saturating_add(mono_ms.saturating_sub(self.mono_ms))
    }
}

const BACKWARDS_TOLERANCE_MS: i64 = 2_000;

#[derive(Debug, PartialEq, Eq)]
pub struct IdleReturned {
    pub session_id: String,
    pub from_mono_ms: i64,
    pub to_mono_ms: i64,
}

#[derive(Default)]
pub struct IdleDetector {
    stretch: Option<Stretch>,
    last_input_at: Option<i64>,
}

struct Stretch {
    session_id: String,
    from: i64,
    to: i64,
}

impl IdleDetector {
    pub fn clear(&mut self) {
        *self = Self::default();
    }

    pub fn session_id(&self) -> Option<&str> {
        self.stretch
            .as_ref()
            .map(|stretch| stretch.session_id.as_str())
    }

    pub fn start(&mut self, session_id: &str, from: i64, to: i64) {
        if self.session_id() != Some(session_id) {
            self.clear();
        }
        self.stretch = Some(Stretch {
            session_id: session_id.into(),
            from,
            to,
        });
    }

    pub fn update_deadline(&mut self, to: i64) {
        if let Some(stretch) = &mut self.stretch {
            stretch.to = to;
        }
    }

    pub fn stop(&mut self, at: i64) {
        if let Some(stretch) = &mut self.stretch {
            stretch.to = stretch.to.min(at);
        }
    }

    pub fn needs_sample(&self) -> bool {
        self.stretch.as_ref().is_some_and(|stretch| {
            self.last_input_at
                .map_or(true, |last_input_at| last_input_at < stretch.to)
        })
    }

    pub fn sample(&mut self, last_input_at: i64, threshold_ms: i64) -> Option<IdleReturned> {
        let stretch = self.stretch.as_ref()?;
        let Some(previous) = self.last_input_at else {
            self.last_input_at = Some(last_input_at);
            return None;
        };
        let jump = last_input_at.saturating_sub(previous);
        if jump < 0 {
            if jump < -BACKWARDS_TOLERANCE_MS {
                self.last_input_at = Some(last_input_at);
            }
            return None;
        }
        self.last_input_at = Some(last_input_at);
        if jump < threshold_ms {
            return None;
        }
        let from = previous.max(stretch.from);
        let to = last_input_at.min(stretch.to);
        (to > from && to.saturating_sub(from) >= threshold_ms).then(|| IdleReturned {
            session_id: stretch.session_id.clone(),
            from_mono_ms: from,
            to_mono_ms: to,
        })
    }
}

#[cfg(any(target_os = "windows", test))]
fn windows_idle_seconds(now: u32, last_input: u32) -> u64 {
    u64::from(now.wrapping_sub(last_input)) / 1_000
}

#[cfg(target_os = "windows")]
pub fn idle_seconds() -> Option<u64> {
    use windows_sys::Win32::{
        System::SystemInformation::GetTickCount,
        UI::Input::KeyboardAndMouse::{GetLastInputInfo, LASTINPUTINFO},
    };

    let mut info = LASTINPUTINFO {
        cbSize: std::mem::size_of::<LASTINPUTINFO>() as u32,
        dwTime: 0,
    };
    // LASTINPUTINFO has the required size and is writable for the duration of the call.
    unsafe {
        if GetLastInputInfo(&mut info) == 0 {
            return None;
        }
        Some(windows_idle_seconds(GetTickCount(), info.dwTime))
    }
}

#[cfg(target_os = "macos")]
pub fn idle_seconds() -> Option<u64> {
    #[link(name = "CoreGraphics", kind = "framework")]
    extern "C" {
        fn CGEventSourceSecondsSinceLastEventType(state_id: i32, event_type: u32) -> f64;
    }
    const COMBINED_SESSION_STATE: i32 = 0;
    const ANY_INPUT_EVENT_TYPE: u32 = u32::MAX;
    // CoreGraphics defines these constants and the function takes no pointers.
    let seconds = unsafe {
        CGEventSourceSecondsSinceLastEventType(COMBINED_SESSION_STATE, ANY_INPUT_EVENT_TYPE)
    };
    (seconds.is_finite() && seconds >= 0.0).then_some(seconds as u64)
}

#[cfg(not(any(target_os = "windows", target_os = "macos")))]
pub fn idle_seconds() -> Option<u64> {
    None
}
#[cfg(target_os = "windows")]
pub fn monotonic_ms() -> i64 {
    use windows_sys::Win32::System::SystemInformation::GetTickCount64;
    // This function reads the system's uptime, including sleep.
    unsafe { GetTickCount64() as i64 }
}

#[cfg(target_os = "macos")]
pub fn monotonic_ms() -> i64 {
    use std::sync::OnceLock;

    #[repr(C)]
    struct Timebase {
        numer: u32,
        denom: u32,
    }

    extern "C" {
        fn mach_continuous_time() -> u64;
        fn mach_timebase_info(info: *mut Timebase) -> i32;
    }

    static TIMEBASE: OnceLock<Timebase> = OnceLock::new();
    let info = TIMEBASE.get_or_init(|| {
        let mut info = Timebase { numer: 0, denom: 1 };
        // The system writes the conversion factors to this timebase struct.
        let status = unsafe { mach_timebase_info(&mut info) };
        assert_eq!(status, 0, "failed to read the Mach timebase");
        info
    });
    // This function reads continuous uptime, including sleep.
    let ticks = unsafe { mach_continuous_time() };
    (u128::from(ticks) * u128::from(info.numer) / u128::from(info.denom) / 1_000_000) as i64
}

#[cfg(not(any(target_os = "windows", target_os = "macos")))]
pub fn monotonic_ms() -> i64 {
    0
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn should_report_threshold_jump_even_when_return_input_is_brief() {
        let mut detector = IdleDetector::default();
        detector.start("focus", 0, 30_000);
        assert_eq!(detector.sample(1_000, 5_000), None);
        assert_eq!(detector.sample(1_500, 5_000), None);
        assert_eq!(detector.sample(6_500, 5_000), Some(span(1_500, 6_500)));
        assert_eq!(detector.sample(6_500, 5_000), None);
        assert_eq!(detector.sample(16_500, 5_000), Some(span(6_500, 16_500)));
    }

    #[test]
    fn should_reset_on_a_backwards_clock_step() {
        let mut detector = IdleDetector::default();
        detector.start("focus", 0, 60_000);
        detector.sample(15_000, 5_000);
        assert_eq!(detector.sample(5_000, 5_000), None);
        assert_eq!(detector.sample(10_000, 5_000), Some(span(5_000, 10_000)));
    }

    #[test]
    fn should_ignore_small_backwards_sampling_jitter() {
        let mut detector = IdleDetector::default();
        detector.start("focus", 0, 60_000);
        detector.sample(10_000, 5_000);
        assert_eq!(detector.sample(9_000, 5_000), None);
        assert_eq!(detector.sample(14_000, 5_000), None);
    }

    #[test]
    fn should_clip_sleep_to_running_stretch_when_returning_after_expiry() {
        let mut detector = IdleDetector::default();
        detector.start("focus", 10_000, 30_000);
        detector.sample(1_000, 5_000);
        assert_eq!(detector.sample(100_000, 5_000), Some(span(10_000, 30_000)));
        assert_eq!(detector.sample(100_000, 5_000), None);
    }

    #[test]
    fn should_drop_spans_under_threshold_after_clipping_at_pause_or_resume() {
        let mut detector = IdleDetector::default();
        detector.start("focus", 0, 60_000);
        detector.sample(7_000, 5_000);
        detector.stop(10_000);
        assert_eq!(detector.sample(15_000, 5_000), None);
        detector.start("focus", 19_000, 60_000);
        assert_eq!(detector.sample(23_000, 5_000), None);
        assert_eq!(detector.sample(30_000, 5_000), Some(span(23_000, 30_000)));
    }

    #[test]
    fn should_clear_pending_span_when_signed_out_or_a_new_focus_starts() {
        let mut detector = IdleDetector::default();
        detector.start("focus", 0, 30_000);
        detector.sample(1_000, 5_000);
        detector.start("new", 3_000, 30_000);
        assert_eq!(detector.sample(15_000, 5_000), None);
        detector.clear();
        assert_eq!(detector.sample(25_000, 5_000), None);
    }

    #[test]
    fn should_wrap_windows_tick_counter() {
        assert_eq!(windows_idle_seconds(1_499, u32::MAX - 500), 2);
    }

    fn span(from_mono_ms: i64, to_mono_ms: i64) -> IdleReturned {
        IdleReturned {
            session_id: "focus".into(),
            from_mono_ms,
            to_mono_ms,
        }
    }
}
