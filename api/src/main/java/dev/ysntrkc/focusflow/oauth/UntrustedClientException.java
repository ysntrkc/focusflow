package dev.ysntrkc.focusflow.oauth;

final class UntrustedClientException extends RuntimeException {
  UntrustedClientException(String message) {
    super(message);
  }
}
