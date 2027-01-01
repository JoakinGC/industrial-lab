package dev.industriallab.alarms.web;

import dev.industriallab.alarms.notice.Notice;
import dev.industriallab.alarms.notice.NoticeText;
import dev.industriallab.alarms.notice.QueuedNotice;
import dev.industriallab.alarms.rule.Priority;
import java.time.Instant;

/** A notice in the API; described in docs/SPEC.md. */
record NoticeView(
    long id,
    String channel,
    Notice.Kind kind,
    Priority priority,
    QueuedNotice.Status status,
    Long alarmId,
    Long summaryId,
    String text,
    Instant createdAt,
    int attempts,
    Instant nextAttemptAt,
    Instant finishedAt,
    String lastError) {

  static NoticeView of(QueuedNotice queued) {
    Notice notice = queued.notice();
    return new NoticeView(
        queued.id(),
        queued.channel(),
        notice.kind(),
        notice.priority(),
        queued.status(),
        notice.alarm() == null ? null : notice.alarm().id(),
        queued.summaryId(),
        NoticeText.of(notice),
        notice.createdAt(),
        queued.attempts(),
        queued.nextAttemptAt(),
        queued.finishedAt(),
        queued.lastError());
  }
}
