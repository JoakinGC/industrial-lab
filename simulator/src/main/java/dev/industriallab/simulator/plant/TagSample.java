package dev.industriallab.simulator.plant;

import java.time.Instant;

/**
 * One reading of a tag.
 *
 * @param value {@code Double} or {@code Boolean} depending on the tag; {@code null} when the
 *     quality is {@link Quality#BAD}.
 */
public record TagSample(Object value, Quality quality, Instant sourceTimestamp) {

  public static TagSample good(Object value, Instant sourceTimestamp) {
    return new TagSample(value, Quality.GOOD, sourceTimestamp);
  }

  public static TagSample bad(Instant sourceTimestamp) {
    return new TagSample(null, Quality.BAD, sourceTimestamp);
  }

  public TagSample at(Instant timestamp) {
    return new TagSample(value, quality, timestamp);
  }
}
