package dev.ysntrkc.focusflow.settings;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;

@Entity
@Table(name = "user_settings")
@Getter
class UserSettings {
  @Id private UUID userId;
  private int focusMinutes;
  private int shortBreakMinutes;
  private int longBreakMinutes;
  private int longBreakEvery;
  private int weeklyGoalHours;
  private String timeZone;
  private Instant updatedAt;

  void replace(UpdateSettingsRequest request, Instant at) {
    focusMinutes = request.focusMinutes();
    shortBreakMinutes = request.shortBreakMinutes();
    longBreakMinutes = request.longBreakMinutes();
    longBreakEvery = request.longBreakEvery();
    weeklyGoalHours = request.weeklyGoalHours();
    timeZone = request.timeZone();
    updatedAt = at;
  }
}
