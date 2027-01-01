package dev.industriallab.alarms.alarm;

import dev.industriallab.alarms.alarm.AlarmState.Trigger;
import dev.industriallab.alarms.rule.Priority;
import dev.industriallab.alarms.rule.Rule;
import dev.industriallab.alarms.rule.RuleType;
import java.time.Instant;

/**
 * Something that happened, from when it was raised until it is closed. Immutable.
 *
 * @param id zero until it is stored.
 * @param source the rule as it was when the alarm was raised.
 * @param raisedValue value of the tag then, or null.
 * @param activatedAt last time it became active; the first is {@code raisedAt}.
 * @param occurrences times it became active before anybody acknowledged it.
 * @param normalizedAt last time it returned to normal, or null.
 * @param notifiedAt when its first notice was handed over to the channels; null if it has been
 *     silenced so far.
 */
public record Alarm(
    long id,
    Source source,
    AlarmState state,
    Instant raisedAt,
    Object raisedValue,
    Instant activatedAt,
    int occurrences,
    Instant normalizedAt,
    Acknowledgement acknowledgement,
    Instant closedAt,
    Instant notifiedAt,
    Instant escalatedAt) {

  public record Source(
      String ruleId,
      RuleType type,
      String tag,
      String unit,
      Double threshold,
      Priority priority,
      String message) {

    static Source of(Rule rule) {
      return new Source(
          rule.id(),
          rule.type(),
          rule.tag(),
          rule.unit(),
          rule.threshold(),
          rule.priority(),
          rule.message());
    }
  }

  /**
   * @param comment may be null.
   */
  public record Acknowledgement(Instant at, String by, String comment) {}

  public static Alarm raise(Rule rule, Object value, Instant now) {
    return new Alarm(
        0, Source.of(rule), AlarmState.ACTIVE_UNACKED, now, value, now, 1, null, null, null, null,
        null);
  }

  public Alarm withId(long newId) {
    return new Alarm(
        newId, source, state, raisedAt, raisedValue, activatedAt, occurrences, normalizedAt,
        acknowledgement, closedAt, notifiedAt, escalatedAt);
  }

  /** Active again before anybody acknowledged it: the same alarm once more. */
  public Alarm reactivate(Instant now) {
    return new Alarm(
        id, source, state.on(Trigger.ACTIVATE), raisedAt, raisedValue, now, occurrences + 1,
        normalizedAt, acknowledgement, closedAt, notifiedAt, escalatedAt);
  }

  public Alarm normalize(Instant now) {
    AlarmState next = state.on(Trigger.NORMALIZE);
    return new Alarm(
        id, source, next, raisedAt, raisedValue, activatedAt, occurrences, now, acknowledgement,
        next == AlarmState.CLOSED ? now : null, notifiedAt, escalatedAt);
  }

  public Alarm acknowledge(Acknowledgement by) {
    AlarmState next = state.on(Trigger.ACKNOWLEDGE);
    return new Alarm(
        id, source, next, raisedAt, raisedValue, activatedAt, occurrences, normalizedAt, by,
        next == AlarmState.CLOSED ? by.at() : null, notifiedAt, escalatedAt);
  }

  public Alarm notified(Instant now) {
    return new Alarm(
        id, source, state, raisedAt, raisedValue, activatedAt, occurrences, normalizedAt,
        acknowledgement, closedAt, now, escalatedAt);
  }

  public Alarm escalate(Instant now) {
    return new Alarm(
        id, source, state, raisedAt, raisedValue, activatedAt, occurrences, normalizedAt,
        acknowledgement, closedAt, notifiedAt, now);
  }
}
