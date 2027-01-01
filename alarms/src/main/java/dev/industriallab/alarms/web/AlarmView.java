package dev.industriallab.alarms.web;

import dev.industriallab.alarms.alarm.Alarm;
import dev.industriallab.alarms.alarm.Alarm.Acknowledgement;
import dev.industriallab.alarms.alarm.AlarmState;
import dev.industriallab.alarms.core.Quality;
import dev.industriallab.alarms.core.Sample;
import dev.industriallab.alarms.engine.AlarmEngine.OpenAlarm;
import dev.industriallab.alarms.rule.Condition;
import dev.industriallab.alarms.rule.Priority;
import dev.industriallab.alarms.rule.RuleType;
import java.time.Instant;

/**
 * An alarm in the API; described in docs/SPEC.md.
 *
 * @param live only for open alarms, or null.
 */
record AlarmView(
    long id,
    String ruleId,
    RuleType type,
    String tag,
    String unit,
    Double threshold,
    Priority priority,
    String message,
    AlarmState state,
    Instant raisedAt,
    Object raisedValue,
    Instant activatedAt,
    int occurrences,
    Instant normalizedAt,
    Instant acknowledgedAt,
    String acknowledgedBy,
    String acknowledgedComment,
    Instant closedAt,
    Instant notifiedAt,
    Instant escalatedAt,
    Live live) {

  record Live(Object value, Quality quality, Condition condition, Instant silencedUntil) {}

  static AlarmView of(Alarm alarm) {
    return of(alarm, null);
  }

  static AlarmView of(OpenAlarm open) {
    Sample sample = open.sample();
    return of(
        open.alarm(),
        new Live(
            sample == null ? null : sample.value(),
            sample == null ? null : sample.quality(),
            open.condition(),
            open.silence() == null ? null : open.silence().expiresAt()));
  }

  private static AlarmView of(Alarm alarm, Live live) {
    Alarm.Source source = alarm.source();
    Acknowledgement acknowledgement = alarm.acknowledgement();
    return new AlarmView(
        alarm.id(),
        source.ruleId(),
        source.type(),
        source.tag(),
        source.unit(),
        source.threshold(),
        source.priority(),
        source.message(),
        alarm.state(),
        alarm.raisedAt(),
        alarm.raisedValue(),
        alarm.activatedAt(),
        alarm.occurrences(),
        alarm.normalizedAt(),
        acknowledgement == null ? null : acknowledgement.at(),
        acknowledgement == null ? null : acknowledgement.by(),
        acknowledgement == null ? null : acknowledgement.comment(),
        alarm.closedAt(),
        alarm.notifiedAt(),
        alarm.escalatedAt(),
        live);
  }
}
