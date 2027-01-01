package dev.industriallab.alarms.rule;

import java.time.Duration;

/** Rules for tests: without delays, and with the ones each test asks for. */
public final class Rules {

  public static final Duration ESCALATE_AFTER = Duration.ofMinutes(10);

  private Rules() {}

  public static Rule high(String id, String tag, double threshold, double hysteresis) {
    return process(id, RuleType.HIGH, tag, threshold, hysteresis);
  }

  public static Rule low(String id, String tag, double threshold, double hysteresis) {
    return process(id, RuleType.LOW, tag, threshold, hysteresis);
  }

  private static Rule process(
      String id, RuleType type, String tag, double threshold, double hysteresis) {
    return new Rule(
        id, type, tag, "%", threshold, hysteresis, null, null, Duration.ZERO, Duration.ZERO,
        ESCALATE_AFTER, Priority.HIGH, "Mensaje de " + id);
  }

  public static Rule bool(String id, String tag, boolean activeWhen, Rule.Guard onlyWhile) {
    return new Rule(
        id, RuleType.BOOLEAN, tag, null, null, 0, activeWhen, onlyWhile, Duration.ZERO,
        Duration.ZERO, ESCALATE_AFTER, Priority.HIGH, "Mensaje de " + id);
  }

  public static Rule badQuality(String id, String tag) {
    return new Rule(
        id, RuleType.BAD_QUALITY, tag, null, null, 0, null, null, Duration.ZERO, Duration.ZERO,
        ESCALATE_AFTER, Priority.MEDIUM, "Mensaje de " + id);
  }

  public static Rule noCommunication(String id) {
    return new Rule(
        id, RuleType.NO_COMMUNICATION, null, null, null, 0, null, null, Duration.ZERO,
        Duration.ZERO, ESCALATE_AFTER, Priority.CRITICAL, "Mensaje de " + id);
  }

  public static Rule delayed(Rule rule, int activationSeconds, int normalizationSeconds) {
    return new Rule(
        rule.id(), rule.type(), rule.tag(), rule.unit(), rule.threshold(), rule.hysteresis(),
        rule.activeWhen(), rule.onlyWhile(), Duration.ofSeconds(activationSeconds),
        Duration.ofSeconds(normalizationSeconds), rule.escalateAfter(), rule.priority(),
        rule.message());
  }

  public static Rule with(Rule rule, Priority priority) {
    return new Rule(
        rule.id(), rule.type(), rule.tag(), rule.unit(), rule.threshold(), rule.hysteresis(),
        rule.activeWhen(), rule.onlyWhile(), rule.activationDelay(), rule.normalizationDelay(),
        rule.escalateAfter(), priority, rule.message());
  }
}
