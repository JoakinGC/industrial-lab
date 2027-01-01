package dev.industriallab.alarms.notice;

import java.time.Instant;

/**
 * A notice on its way to one channel, and what has become of it.
 *
 * @param summaryId the summary that tells it, if it is grouped, or null.
 * @param nextAttemptAt only while it is pending, or null.
 * @param finishedAt when it was delivered or given up, or null.
 * @param lastError of the last failed attempt, or null.
 */
public record QueuedNotice(
    long id,
    String channel,
    Notice notice,
    Status status,
    Long summaryId,
    int attempts,
    Instant nextAttemptAt,
    Instant finishedAt,
    String lastError) {

  public enum Status {
    /** Waiting for its first attempt or for the next one. */
    PENDING,
    /** Waiting to be part of a summary. */
    HELD,
    /** Told by a summary. */
    GROUPED,
    DELIVERED,
    /** Given up after too many attempts. */
    FAILED
  }
}
