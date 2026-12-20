package dev.ysntrkc.focusflow.oauth;

import lombok.Getter;

@Getter
final class OAuthError extends RuntimeException {
  private final String error;
  private final int status;

  OAuthError(String error, String message, int status) {
    super(message);
    this.error = error;
    this.status = status;
  }

  static OAuthError invalidGrant(String message) {
    return new OAuthError("invalid_grant", message, 400);
  }

  static OAuthError invalidTarget() {
    return new OAuthError("invalid_target", "The resource is not this server's MCP endpoint", 400);
  }

  static OAuthError invalidRequest(String message) {
    return new OAuthError("invalid_request", message, 400);
  }
}
