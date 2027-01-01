package dev.industriallab.alarms.notice;

import dev.industriallab.alarms.alarm.Alarm;
import dev.industriallab.alarms.alarm.AlarmState;
import dev.industriallab.alarms.rule.Priority;
import dev.industriallab.alarms.rule.RuleType;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Something to tell people. It is stored as it is, so that every attempt says the same.
 *
 * @param priority the highest, in a summary.
 * @param alarm null in a summary.
 * @param summary only in a summary, or null.
 */
public record Notice(
    Kind kind, Instant createdAt, Priority priority, Item alarm, Summary summary) {

  public enum Kind {
    /** An alarm was raised. */
    RAISED,
    /** Nobody has acknowledged it in time. */
    ESCALATED,
    /** Several of the above at once. */
    SUMMARY
  }

  /**
   * An alarm as it was when it was told.
   *
   * @param kind why: raised or escalated.
   * @param value of the tag when the alarm was raised, or null.
   */
  public record Item(
      long id,
      Kind kind,
      String ruleId,
      RuleType type,
      Priority priority,
      String message,
      String tag,
      Object value,
      String unit,
      Instant raisedAt,
      AlarmState state) {

    Item withState(AlarmState now) {
      return new Item(id, kind, ruleId, type, priority, message, tag, value, unit, raisedAt, now);
    }
  }

  /**
   * @param active how many of them are still active.
   * @param items the most urgent ones, first.
   * @param omitted how many are not among the items.
   */
  public record Summary(
      int total, int active, Map<Priority, Integer> byPriority, List<Item> items, int omitted) {}

  public static Notice of(Kind kind, Alarm alarm, Instant now) {
    Alarm.Source source = alarm.source();
    return new Notice(
        kind,
        now,
        source.priority(),
        new Item(
            alarm.id(),
            kind,
            source.ruleId(),
            source.type(),
            source.priority(),
            source.message(),
            source.tag(),
            alarm.raisedValue(),
            source.unit(),
            alarm.raisedAt(),
            alarm.state()),
        null);
  }

  /**
   * @param items the most urgent first; at least one.
   */
  static Notice summary(List<Item> items, int maxItems, Instant now) {
    var byPriority = new EnumMap<Priority, Integer>(Priority.class);
    items.forEach(item -> byPriority.merge(item.priority(), 1, Integer::sum));
    int active = (int) items.stream().filter(item -> item.state().isActive()).count();
    List<Item> shown = items.stream().limit(maxItems).toList();
    return new Notice(
        Kind.SUMMARY,
        now,
        items.getFirst().priority(),
        null,
        new Summary(items.size(), active, byPriority, shown, items.size() - shown.size()));
  }
}
