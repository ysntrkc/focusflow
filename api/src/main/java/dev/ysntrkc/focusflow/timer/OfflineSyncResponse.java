package dev.ysntrkc.focusflow.timer;

record OfflineSyncResponse(TimerSnapshot snapshot, Result result) {
  enum Result {
    ADOPTED,
    STORED_SEPARATELY,
    ALREADY_APPLIED
  }
}
