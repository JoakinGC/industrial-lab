package dev.industriallab.alarms.alarm;

import java.time.Instant;

/**
 * An entry in the history of an alarm.
 *
 * @param state the one it left the alarm in.
 * @param value of the tag then; null if there was none or it does not apply.
 * @param by who did it, or null.
 * @param detail may be null.
 */
public record AlarmEvent(
    Instant at, Type type, AlarmState state, Object value, String by, String detail) {

  public enum Type {
    RAISED,
    REACTIVATED,
    NORMALIZED,
    ACKNOWLEDGED,
    NOTIFIED,
    ESCALATED
  }
}
