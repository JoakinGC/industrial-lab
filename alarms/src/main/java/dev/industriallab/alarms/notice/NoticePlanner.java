package dev.industriallab.alarms.notice;

import dev.industriallab.alarms.notice.Notice.Kind;
import dev.industriallab.alarms.notice.QueuedNotice.Status;
import dev.industriallab.alarms.rule.Priority;
import dev.industriallab.alarms.store.Database;
import dev.industriallab.alarms.store.NoticeStore;
import dev.industriallab.alarms.store.NoticeStore.Held;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Decides which channels get each notice, and whether on its own or in a summary.
 *
 * <p>In each channel the first few go out at once. From then on they are held, and told together
 * in one summary per window until it calms down. Critical ones are never held nor counted. Not
 * thread safe.
 */
public final class NoticePlanner {

  /**
   * @param minPriority of the alarms it is told when they are raised. Escalations go to every
   *     channel: whoever should have reacted has not.
   */
  public record Route(String channel, Priority minPriority) {}

  /**
   * @param window how long notices are held.
   * @param maxSingle how many go out one by one within a window.
   */
  public record Grouping(Duration window, int maxSingle) {}

  private static final int MAX_GROUPABLE = Priority.CRITICAL.ordinal() - 1;
  private static final int MAX_SUMMARY_ITEMS = 20;

  private final List<Route> routes;
  private final Grouping grouping;
  private final NoticeStore store;
  private final Database database;
  /** When there will be a summary to make, or null; {@link Instant#MIN} if it is not known. */
  private Instant nextSummary = Instant.MIN;

  public NoticePlanner(
      List<Route> routes, Grouping grouping, NoticeStore store, Database database) {
    this.routes = List.copyOf(routes);
    this.grouping = grouping;
    this.store = store;
    this.database = database;
  }

  /** Leaves a notice in the queue of its channels, within the transaction of the caller. */
  public void add(Notice notice, Instant now) {
    for (Route route : routes) {
      if (notice.kind() == Kind.ESCALATED
          || notice.priority().compareTo(route.minPriority()) >= 0) {
        boolean hold = notice.priority() != Priority.CRITICAL && isBusy(route.channel(), now);
        store.add(route.channel(), notice, hold ? Status.HELD : Status.PENDING);
      }
    }
    nextSummary = Instant.MIN;
  }

  private boolean isBusy(String channel, Instant now) {
    Instant since = now.minus(grouping.window());
    return store.heldSince(channel).isPresent()
        || store.hasSummarySince(channel, since)
        || store.countSentOneByOne(channel, MAX_GROUPABLE, since) >= grouping.maxSingle();
  }

  /**
   * Makes the summaries whose time has come.
   *
   * @return whether there is something new to send.
   */
  public boolean summarize(Instant now) {
    if (nextSummary == null || now.isBefore(nextSummary)) {
      return false;
    }
    boolean any = false;
    Instant next = null;
    for (Route route : routes) {
      Instant due =
          store.heldSince(route.channel()).map(t -> t.plus(grouping.window())).orElse(null);
      if (due == null) {
        continue;
      }
      if (now.isBefore(due)) {
        next = next == null || due.isBefore(next) ? due : next;
      } else {
        database.write(
            () -> {
              summarize(route.channel(), now);
              return null;
            });
        any = true;
      }
    }
    nextSummary = next;
    return any;
  }

  private void summarize(String channel, Instant now) {
    List<Held> held = store.held(channel);
    if (held.size() == 1) {
      store.release(held.getFirst().queued().id(), now);
      return;
    }
    List<Notice.Item> items =
        held.stream().map(h -> h.queued().notice().alarm().withState(h.alarmState())).toList();
    Notice summary = Notice.summary(items, MAX_SUMMARY_ITEMS, now);
    store.group(channel, store.add(channel, summary, Status.PENDING), now);
  }
}
