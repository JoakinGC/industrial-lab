package dev.industriallab.alarms.web;

import dev.industriallab.alarms.alarm.Silence;
import dev.industriallab.alarms.engine.AlarmEngine.RuleState;
import dev.industriallab.alarms.rule.Condition;
import dev.industriallab.alarms.rule.Priority;
import dev.industriallab.alarms.rule.Rule;
import dev.industriallab.alarms.rule.RuleType;
import java.time.Instant;

/** A rule and how it is now in the API; described in docs/SPEC.md. */
record RuleView(
    String id,
    RuleType type,
    String tag,
    String unit,
    Double threshold,
    Double hysteresis,
    Boolean activeWhen,
    Rule.Guard onlyWhile,
    long activationDelayMs,
    long normalizationDelayMs,
    long escalateAfterMs,
    Priority priority,
    String message,
    Condition condition,
    Instant pendingSince,
    Long alarmId,
    Silence silence) {

  static RuleView of(RuleState state) {
    Rule rule = state.rule();
    return new RuleView(
        rule.id(),
        rule.type(),
        rule.tag(),
        rule.unit(),
        rule.threshold(),
        rule.type().hasThreshold() ? rule.hysteresis() : null,
        rule.activeWhen(),
        rule.onlyWhile(),
        rule.activationDelay().toMillis(),
        rule.normalizationDelay().toMillis(),
        rule.escalateAfter().toMillis(),
        rule.priority(),
        rule.message(),
        state.condition(),
        state.pendingSince(),
        state.alarmId(),
        state.silence());
  }
}
