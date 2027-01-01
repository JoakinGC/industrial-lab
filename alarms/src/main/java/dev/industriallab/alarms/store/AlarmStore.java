package dev.industriallab.alarms.store;

import static dev.industriallab.alarms.store.Columns.instant;
import static dev.industriallab.alarms.store.Columns.json;
import static dev.industriallab.alarms.store.Columns.millis;
import static dev.industriallab.alarms.store.Columns.value;

import dev.industriallab.alarms.alarm.Alarm;
import dev.industriallab.alarms.alarm.Alarm.Acknowledgement;
import dev.industriallab.alarms.alarm.Alarm.Source;
import dev.industriallab.alarms.alarm.AlarmEvent;
import dev.industriallab.alarms.alarm.AlarmState;
import dev.industriallab.alarms.alarm.Silence;
import dev.industriallab.alarms.rule.Priority;
import dev.industriallab.alarms.rule.RuleType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Alarms with their history, and silences. */
public final class AlarmStore {

  /**
   * What to look for; null or empty for anything.
   *
   * @param from first time of raising, included.
   * @param to last one, not included.
   */
  public record Filter(
      List<AlarmState> states,
      List<Priority> priorities,
      String ruleId,
      String tag,
      Instant from,
      Instant to) {}

  private final Database database;
  private final JdbcClient jdbc;

  public AlarmStore(Database database) {
    this.database = database;
    this.jdbc = database.jdbc();
  }

  /** Those not closed, the oldest first. */
  public List<Alarm> open() {
    return jdbc.sql("SELECT * FROM alarms WHERE state <> 'CLOSED' ORDER BY id")
        .query(AlarmStore::alarm)
        .list();
  }

  public Optional<Alarm> find(long id) {
    return jdbc.sql("SELECT * FROM alarms WHERE id = ?").param(id).query(AlarmStore::alarm).optional();
  }

  /** The last one raised first. */
  public Page<Alarm> search(Filter filter, int page, int size) {
    return new Query("alarms")
        .in("state", names(filter.states()))
        .in("priority", ranks(filter.priorities()))
        .and("rule_id = ?", filter.ruleId())
        .and("tag = ?", filter.tag())
        .and("raised_at >= ?", millis(filter.from()))
        .and("raised_at < ?", millis(filter.to()))
        .page(jdbc, "raised_at DESC, id DESC", page, size, AlarmStore::alarm);
  }

  static List<String> names(List<? extends Enum<?>> values) {
    return values == null ? List.of() : values.stream().map(Enum::name).toList();
  }

  private static List<Integer> ranks(List<Priority> priorities) {
    return priorities == null ? List.of() : priorities.stream().map(Priority::ordinal).toList();
  }

  /** Gives its number to a new alarm. */
  public long insert(Alarm alarm) {
    Source source = alarm.source();
    return jdbc.sql(
            """
            INSERT INTO alarms (rule_id, type, tag, unit, threshold, priority, message, state,
              raised_at, raised_value, activated_at, occurrences)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""")
        .param(source.ruleId())
        .param(source.type().name())
        .param(source.tag())
        .param(source.unit())
        .param(source.threshold())
        .param(source.priority().ordinal())
        .param(source.message())
        .param(alarm.state().name())
        .param(millis(alarm.raisedAt()))
        .param(json(alarm.raisedValue()))
        .param(millis(alarm.activatedAt()))
        .param(alarm.occurrences())
        .query(Long.class)
        .single();
  }

  /** Writes what can change in an alarm. */
  public void update(Alarm alarm) {
    Acknowledgement acknowledgement = alarm.acknowledgement();
    jdbc.sql(
            """
            UPDATE alarms SET state = ?, activated_at = ?, occurrences = ?, normalized_at = ?,
              acknowledged_at = ?, acknowledged_by = ?, acknowledged_comment = ?, closed_at = ?,
              notified_at = ?, escalated_at = ?
            WHERE id = ?""")
        .param(alarm.state().name())
        .param(millis(alarm.activatedAt()))
        .param(alarm.occurrences())
        .param(millis(alarm.normalizedAt()))
        .param(acknowledgement == null ? null : millis(acknowledgement.at()))
        .param(acknowledgement == null ? null : acknowledgement.by())
        .param(acknowledgement == null ? null : acknowledgement.comment())
        .param(millis(alarm.closedAt()))
        .param(millis(alarm.notifiedAt()))
        .param(millis(alarm.escalatedAt()))
        .param(alarm.id())
        .update();
  }

  public void addEvent(long alarmId, AlarmEvent event) {
    jdbc.sql(
            """
            INSERT INTO alarm_events (alarm_id, at, type, state, value, actor, detail)
            VALUES (?, ?, ?, ?, ?, ?, ?)""")
        .param(alarmId)
        .param(millis(event.at()))
        .param(event.type().name())
        .param(event.state().name())
        .param(json(event.value()))
        .param(event.by())
        .param(event.detail())
        .update();
  }

  public List<AlarmEvent> events(long alarmId) {
    return jdbc.sql("SELECT * FROM alarm_events WHERE alarm_id = ? ORDER BY id")
        .param(alarmId)
        .query(
            (row, n) ->
                new AlarmEvent(
                    instant(row, "at"),
                    AlarmEvent.Type.valueOf(row.getString("type")),
                    AlarmState.valueOf(row.getString("state")),
                    value(row, "value"),
                    row.getString("actor"),
                    row.getString("detail")))
        .list();
  }

  public Silence insert(Silence silence) {
    long id =
        jdbc.sql(
                """
                INSERT INTO silences (rule_id, reason, created_by, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?) RETURNING id""")
            .param(silence.ruleId())
            .param(silence.reason())
            .param(silence.createdBy())
            .param(millis(silence.createdAt()))
            .param(millis(silence.expiresAt()))
            .query(Long.class)
            .single();
    return new Silence(
        id, silence.ruleId(), silence.reason(), silence.createdBy(), silence.createdAt(),
        silence.expiresAt(), null, null);
  }

  public void endSilence(long id, String by, Instant now) {
    jdbc.sql("UPDATE silences SET ended_at = ?, ended_by = ? WHERE id = ?")
        .param(millis(now))
        .param(by)
        .param(id)
        .update();
  }

  public Optional<Silence> findSilence(long id) {
    return jdbc.sql("SELECT * FROM silences WHERE id = ?")
        .param(id)
        .query(AlarmStore::silence)
        .optional();
  }

  public List<Silence> silencesInForce(Instant now) {
    return jdbc.sql("SELECT * FROM silences WHERE ended_at IS NULL AND expires_at > ? ORDER BY id")
        .param(millis(now))
        .query(AlarmStore::silence)
        .list();
  }

  /** All that have ever been, the last one first. */
  public Page<Silence> silences(String ruleId, int page, int size) {
    return new Query("silences")
        .and("rule_id = ?", ruleId)
        .page(jdbc, "id DESC", page, size, AlarmStore::silence);
  }

  /**
   * Deletes what ended before a time: closed alarms with all that is theirs, silences and
   * summaries. An open alarm stays however old it is.
   *
   * @return number of alarms deleted.
   */
  public int purge(Instant before) {
    long limit = before.toEpochMilli();
    int deleted = 0;
    int batch;
    do {
      // Not all at once, to let others write in between.
      batch =
          database.write(
              () ->
                  jdbc.sql(
                          """
                          DELETE FROM alarms WHERE id IN
                            (SELECT id FROM alarms WHERE closed_at < ? LIMIT 500)""")
                      .param(limit)
                      .update());
      deleted += batch;
    } while (batch > 0);
    database.write(
        () ->
            jdbc.sql("DELETE FROM silences WHERE coalesce(ended_at, expires_at) < ?")
                    .param(limit)
                    .update()
                + jdbc.sql("DELETE FROM notices WHERE alarm_id IS NULL AND finished_at < ?")
                    .param(limit)
                    .update());
    return deleted;
  }

  private static Alarm alarm(ResultSet row, int number) throws SQLException {
    Instant acknowledgedAt = instant(row, "acknowledged_at");
    double threshold = row.getDouble("threshold");
    boolean hasThreshold = !row.wasNull();
    return new Alarm(
        row.getLong("id"),
        new Source(
            row.getString("rule_id"),
            RuleType.valueOf(row.getString("type")),
            row.getString("tag"),
            row.getString("unit"),
            hasThreshold ? threshold : null,
            Priority.values()[row.getInt("priority")],
            row.getString("message")),
        AlarmState.valueOf(row.getString("state")),
        instant(row, "raised_at"),
        value(row, "raised_value"),
        instant(row, "activated_at"),
        row.getInt("occurrences"),
        instant(row, "normalized_at"),
        acknowledgedAt == null
            ? null
            : new Acknowledgement(
                acknowledgedAt,
                row.getString("acknowledged_by"),
                row.getString("acknowledged_comment")),
        instant(row, "closed_at"),
        instant(row, "notified_at"),
        instant(row, "escalated_at"));
  }

  private static Silence silence(ResultSet row, int number) throws SQLException {
    return new Silence(
        row.getLong("id"),
        row.getString("rule_id"),
        row.getString("reason"),
        row.getString("created_by"),
        instant(row, "created_at"),
        instant(row, "expires_at"),
        instant(row, "ended_at"),
        row.getString("ended_by"));
  }
}
