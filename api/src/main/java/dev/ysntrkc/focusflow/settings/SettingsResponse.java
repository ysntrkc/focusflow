package dev.ysntrkc.focusflow.settings;

record SettingsResponse(
    int focusMinutes,
    int shortBreakMinutes,
    int longBreakMinutes,
    int longBreakEvery,
    int weeklyGoalHours,
    String timeZone) {
  static SettingsResponse from(UserSettings settings) {
    return new SettingsResponse(
        settings.getFocusMinutes(),
        settings.getShortBreakMinutes(),
        settings.getLongBreakMinutes(),
        settings.getLongBreakEvery(),
        settings.getWeeklyGoalHours(),
        settings.getTimeZone());
  }
}
