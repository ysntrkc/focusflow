package dev.ysntrkc.focusflow.common;

import java.security.SecureRandom;
import java.util.UUID;

public final class UuidV7 {

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final long TIMESTAMP_MASK = 0xFFFF_FFFF_FFFFL;
  private static final long VERSION_7 = 0x7000L;
  private static final int RAND_A_BOUND = 0x1000;
  private static final long VARIANT_CLEAR_MASK = 0x3FFF_FFFF_FFFF_FFFFL;
  private static final long VARIANT_RFC_9562 = 0x8000_0000_0000_0000L;

  private UuidV7() {}

  public static UUID generate() {
    return generate(System.currentTimeMillis());
  }

  static UUID generate(long unixMillis) {
    long mostSignificant = (unixMillis & TIMESTAMP_MASK) << 16;
    mostSignificant |= VERSION_7 | RANDOM.nextInt(RAND_A_BOUND);

    long leastSignificant = (RANDOM.nextLong() & VARIANT_CLEAR_MASK) | VARIANT_RFC_9562;

    return new UUID(mostSignificant, leastSignificant);
  }
}
