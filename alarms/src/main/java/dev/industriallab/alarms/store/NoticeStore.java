package dev.industriallab.alarms.store;

import static dev.industriallab.alarms.store.Columns.JSON;
import static dev.industriallab.alarms.store.Columns.instant;
import static dev.industriallab.alarms.store.Columns.json;
import static dev.industriallab.alarms.store.Columns.millis;

import dev.industriallab.alarms.alarm.AlarmState;
import dev.industriallab.alarms.notice.Notice;
import dev.industriallab.alarms.notice.QueuedNotice;
import dev.industriallab.alarms.notice.QueuedNotice.Status;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The queue of notices of every channel. */
public final class NoticeStore {

  /** A notice waiting for a summary, and the state its alarm is in now. */
  public record Held(QueuedNotice queued, AlarmState alarmState) {}

  /** Notices of a channel that are on their way, and those given up. */
  public record Totals(long waiting, long failed) {}

  private final Database database;
  private final JdbcClient jdbc;

  public NoticeStore(Database database) {
    this.database = database;
    this.jdbc = database.jdbc();
  }

  /**
   * @param status pending, to send it now, or held.
   */
  public long add(String channel, Notice notice, Status status) {
    return jdbc.sql(
            """
            INSERT INTO notices
              (channel, kind, priority, alarm_id, status, body, created_at, next_attempt_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""")
        .param(channel)
        .param(notice.kind().name())
        .param(notice.priority().ordinal())
        .param(notice.alarm() == null ? null : notice.alarm().id())
        .param(status.name())
        .param(json(notice))
        .param(millis(notice.createdAt()))
        .param(status == Status.PENDING ? millis(notice.createdAt()) : null)
        .query(Long.class)
        .single();
  }

  /** How many notices of this priority or less were not held in a channel since a time. */
  public int countSentOneByOne(String channel, int maxPriority, Instant since) {
    return jdbc.sql(
            """
            SELECT count(*) FROM notices WHERE channel = ? AND kind <> 'SUMMARY' AND priority <= ?
              AND status NOT IN ('HELD', 'GROUPED') AND created_at > ?""")
        .param(channel)
        .param(maxPriority)
        .param(millis(since))
        .query(Integer.class)
        .single();
  }

  public boolean hasSummarySince(String channel, Instant since) {
    return jdbc.sql(
                "SELECT count(*) FROM notices WHERE channel = ? AND kind = 'SUMMARY' AND created_at > ?")
            .param(channel)
            .param(millis(since))
            .query(Integer.class)
            .single()
        > 0;
  }

  /** When the oldest notice held in a channel was created. */
  public Optional<Instant> heldSince(String channel) {
    return jdbc.sql(
            "SELECT created_at FROM notices WHERE channel = ? AND status = 'HELD' ORDER BY id LIMIT 1")
        .param(channel)
        .query((row, n) -> instant(row, "created_at"))
        .optional();
  }

  /** The most urgent first. */
  public List<Held> held(String channel) {
    return jdbc.sql(
            """
            SELECT n.*, a.state AS alarm_state FROM notices n JOIN alarms a ON a.id = n.alarm_id
            WHERE n.channel = ? AND n.status = 'HELD' ORDER BY n.priority DESC, n.id""")
        .param(channel)
        .query(
            (row, n) ->
                new Held(notice(row, n), AlarmState.valueOf(row.getString("alarm_state"))))
        .list();
  }

  /** A held notice goes on its own after all. */
  public void release(long id, Instant now) {
    jdbc.sql("UPDATE notices SET status = 'PENDING', next_attempt_at = ? WHERE id = ?")
        .param(millis(now))
        .param(id)
        .update();
  }

  /** Every notice held in a channel is told by a summary. */
  public void group(String channel, long summaryId, Instant now) {
    jdbc.sql(
            """
            UPDATE notices SET status = 'GROUPED', summary_id = ?, finished_at = ?
            WHERE channel = ? AND status = 'HELD'""")
        .param(summaryId)
        .param(millis(now))
        .param(channel)
        .update();
  }

  /** What to send now: the most urgent, and among equals the oldest. */
  public Optional<QueuedNotice> nextDue(String channel, Instant now) {
    return jdbc.sql(
            """
            SELECT * FROM notices WHERE channel = ? AND status = 'PENDING' AND next_attempt_at <= ?
            ORDER BY priority DESC, id LIMIT 1""")
        .param(channel)
        .param(millis(now))
        .query(NoticeStore::notice)
        .optional();
  }

  public void delivered(long id, int attempts, Instant now) {
    database.write(
        () ->
            jdbc.sql(
                    """
                    UPDATE notices SET status = 'DELIVERED', attempts = ?, finished_at = ?,
                      next_attempt_at = NULL WHERE id = ?""")
                .param(attempts)
                .param(millis(now))
                .param(id)
                .update());
  }

  /**
   * @param retryAt null to give it up.
   */
  public void failed(long id, int attempts, String error, Instant retryAt, Instant now) {
    database.write(
        () ->
            jdbc.sql(
                    """
                    UPDATE notices SET status = ?, attempts = ?, last_error = ?,
                      next_attempt_at = ?, finished_at = ? WHERE id = ?""")
                .param(retryAt == null ? Status.FAILED.name() : Status.PENDING.name())
                .param(attempts)
                .param(error)
                .param(millis(retryAt))
                .param(retryAt == null ? millis(now) : null)
                .param(id)
                .update());
  }

  /** Gives up what was waiting for channels that are no longer in use. */
  public int abandonOthers(List<String> channels, Instant now) {
    var keep = String.join(", ", channels.stream().map(c -> "?").toList());
    return database.write(
        () ->
            jdbc.sql(
                    """
                    UPDATE notices SET status = 'FAILED', finished_at = ?, next_attempt_at = NULL,
                      last_error = 'The channel is no longer enabled'
                    WHERE status IN ('PENDING', 'HELD') AND channel NOT IN (%s)"""
                        .formatted(keep))
                .param(millis(now))
                .params(channels)
                .update());
  }

  public Totals totals(String channel) {
    return jdbc.sql(
            """
            SELECT coalesce(sum(status IN ('PENDING', 'HELD')), 0) AS waiting,
              coalesce(sum(status = 'FAILED'), 0) AS failed
            FROM notices WHERE channel = ? AND status IN ('PENDING', 'HELD', 'FAILED')""")
        .param(channel)
        .query((row, n) -> new Totals(row.getLong("waiting"), row.getLong("failed")))
        .single();
  }

  /** The last one first. Null or empty for any. */
  public Page<QueuedNotice> search(
      List<Status> statuses, String channel, Long alarmId, int page, int size) {
    return new Query("notices")
        .in("status", AlarmStore.names(statuses))
        .and("channel = ?", channel)
        .and("alarm_id = ?", alarmId)
        .page(jdbc, "id DESC", page, size, NoticeStore::notice);
  }

  private static QueuedNotice notice(ResultSet row, int number) throws SQLException {
    long summary = row.getLong("summary_id");
    return new QueuedNotice(
        row.getLong("id"),
        row.getString("channel"),
        JSON.readValue(row.getString("body"), Notice.class),
        Status.valueOf(row.getString("status")),
        summary == 0 ? null : summary,
        row.getInt("attempts"),
        instant(row, "next_attempt_at"),
        instant(row, "finished_at"),
        row.getString("last_error"));
  }
}
