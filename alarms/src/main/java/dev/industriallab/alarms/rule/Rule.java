package dev.industriallab.alarms.rule;

import dev.industriallab.alarms.core.Quality;
import dev.industriallab.alarms.core.Sample;
import java.time.Duration;

/**
 * What to watch for, already validated.
 *
 * @param tag null for {@link RuleType#NO_COMMUNICATION}.
 * @param unit of the tag, or null.
 * @param threshold only for {@link RuleType#HIGH} and {@link RuleType#LOW}, or null.
 * @param hysteresis how far back from the threshold the value has to go to be normal again.
 * @param activeWhen only for {@link RuleType#BOOLEAN}, or null.
 * @param onlyWhile a second condition that has to be met too, or null.
 * @param activationDelay how long the condition has to last to raise an alarm.
 * @param normalizationDelay how long it has to be over to return to normal.
 * @param escalateAfter zero to never escalate.
 */
public record Rule(
    String id,
    RuleType type,
    String tag,
    String unit,
    Double threshold,
    double hysteresis,
    Boolean activeWhen,
    Guard onlyWhile,
    Duration activationDelay,
    Duration normalizationDelay,
    Duration escalateAfter,
    Priority priority,
    String message) {

  /** A boolean tag that has to have a value. */
  public record Guard(String tag, boolean value) {}

  public boolean uses(String name) {
    return name.equals(tag) || onlyWhile != null && name.equals(onlyWhile.tag());
  }

  /**
   * @param active whether there is an alarm now, for the hysteresis.
   */
  public Condition evaluate(boolean active, PlantState plant) {
    if (type == RuleType.NO_COMMUNICATION) {
      return Condition.of(!plant.isConnected());
    }
    if (!plant.isConnected() || plant.sample(tag) == null) {
      return Condition.UNKNOWN;
    }
    if (type == RuleType.BAD_QUALITY) {
      return Condition.of(plant.sample(tag).quality() != Quality.GOOD);
    }
    Condition condition = judge(reliableValue(plant.sample(tag)), active);
    return onlyWhile == null
        ? condition
        : condition.and(is(reliableValue(plant.sample(onlyWhile.tag())), onlyWhile.value()));
  }

  private Condition judge(Object value, boolean active) {
    if (type == RuleType.BOOLEAN) {
      return is(value, activeWhen);
    }
    if (!(value instanceof Number number)) {
      return Condition.UNKNOWN;
    }
    // Positive when it is beyond the threshold.
    double excess =
        type == RuleType.HIGH
            ? number.doubleValue() - threshold
            : threshold - number.doubleValue();
    return Condition.of(active ? excess >= -hysteresis : excess >= 0);
  }

  private static Condition is(Object value, boolean expected) {
    return value instanceof Boolean actual ? Condition.of(actual == expected) : Condition.UNKNOWN;
  }

  private static Object reliableValue(Sample sample) {
    return sample != null && sample.quality() == Quality.GOOD ? sample.value() : null;
  }
}
