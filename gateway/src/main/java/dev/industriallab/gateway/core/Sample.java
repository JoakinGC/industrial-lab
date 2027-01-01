package dev.industriallab.gateway.core;

import java.time.Instant;

/**
 * Value of a tag at some time.
 *
 * @param value something Jackson writes as plain JSON; always null if the quality is BAD.
 */
public record Sample(Object value, Quality quality, Instant sourceTimestamp) {

  public Sample {
    if (quality == Quality.BAD) {
      value = null;
    }
  }

  public static Sample bad(Instant timestamp) {
    return new Sample(null, Quality.BAD, timestamp);
  }
}
