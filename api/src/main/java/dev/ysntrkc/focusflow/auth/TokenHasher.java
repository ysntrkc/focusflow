package dev.ysntrkc.focusflow.auth;

import java.security.SecureRandom;
import java.util.Base64;

import dev.ysntrkc.focusflow.common.HexDigest;

public final class TokenHasher {

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final int TOKEN_BYTES = 32;

  private TokenHasher() {}

  public static String newRawToken() {
    byte[] bytes = new byte[TOKEN_BYTES];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  public static String sha256Hex(String raw) {
    return HexDigest.sha256Hex(raw);
  }
}
