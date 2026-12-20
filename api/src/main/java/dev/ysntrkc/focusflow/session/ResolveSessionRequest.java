package dev.ysntrkc.focusflow.session;

import jakarta.validation.constraints.NotNull;

record ResolveSessionRequest(@NotNull Action action) {
  enum Action {
    KEEP,
    DISCARD
  }
}
