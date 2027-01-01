package dev.industriallab.alarms.alarm;

/**
 * Life of an alarm.
 *
 * <pre>
 *                    ACTIVATE        NORMALIZE       ACKNOWLEDGE
 *  ACTIVE_UNACKED    =               NORMAL_UNACKED  ACTIVE_ACKED
 *  ACTIVE_ACKED      =               CLOSED          =
 *  NORMAL_UNACKED    ACTIVE_UNACKED  =               CLOSED
 *  CLOSED            not allowed     not allowed     not allowed
 * </pre>
 *
 * A closed alarm is history: if the condition comes back, that is a new alarm.
 */
public enum AlarmState {
  /** It is happening and nobody has said they know. */
  ACTIVE_UNACKED,
  /** It is happening and somebody knows. */
  ACTIVE_ACKED,
  /** It is over, but nobody has said they saw it. */
  NORMAL_UNACKED,
  CLOSED;

  public enum Trigger {
    ACTIVATE,
    NORMALIZE,
    ACKNOWLEDGE
  }

  public boolean isActive() {
    return this == ACTIVE_UNACKED || this == ACTIVE_ACKED;
  }

  public boolean isUnacknowledged() {
    return this == ACTIVE_UNACKED || this == NORMAL_UNACKED;
  }

  /** The state after a trigger, the same one if it changes nothing. */
  public AlarmState on(Trigger trigger) {
    return switch (this) {
      case ACTIVE_UNACKED ->
          switch (trigger) {
            case ACTIVATE -> this;
            case NORMALIZE -> NORMAL_UNACKED;
            case ACKNOWLEDGE -> ACTIVE_ACKED;
          };
      case ACTIVE_ACKED ->
          switch (trigger) {
            case ACTIVATE, ACKNOWLEDGE -> this;
            case NORMALIZE -> CLOSED;
          };
      case NORMAL_UNACKED ->
          switch (trigger) {
            case ACTIVATE -> ACTIVE_UNACKED;
            case NORMALIZE -> this;
            case ACKNOWLEDGE -> CLOSED;
          };
      case CLOSED -> throw new IllegalStateException("A closed alarm does not change: " + trigger);
    };
  }
}
