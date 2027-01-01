package dev.industriallab.alarms.alarm;

import java.time.Instant;

/**
 * Time during which the alarms of a rule are recorded but not notified.
 *
 * @param endedAt when it was removed before it expired, or null.
 * @param endedBy who removed it, or null.
 */
public record Silence(
    long id,
    String ruleId,
    String reason,
    String createdBy,
    Instant createdAt,
    Instant expiresAt,
    Instant endedAt,
    String endedBy) {

  public boolean isInForce(Instant now) {
    return endedAt == null && now.isBefore(expiresAt);
  }
}
