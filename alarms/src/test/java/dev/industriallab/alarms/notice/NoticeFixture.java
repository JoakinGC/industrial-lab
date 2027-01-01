package dev.industriallab.alarms.notice;

import dev.industriallab.alarms.MutableClock;
import dev.industriallab.alarms.alarm.Alarm;
import dev.industriallab.alarms.notice.NoticePlanner.Grouping;
import dev.industriallab.alarms.notice.NoticePlanner.Route;
import dev.industriallab.alarms.rule.Priority;
import dev.industriallab.alarms.rule.Rules;
import dev.industriallab.alarms.store.AlarmStore;
import dev.industriallab.alarms.store.Database;
import dev.industriallab.alarms.store.NoticeStore;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** The queue of notices with its real database, fed with invented alarms. */
final class NoticeFixture implements AutoCloseable {

  static final Duration WINDOW = Duration.ofSeconds(30);
  static final int MAX_SINGLE = 3;

  final MutableClock clock = new MutableClock();
  final Database database;
  final AlarmStore alarms;
  final NoticeStore store;
  final NoticePlanner planner;
  private int rules;

  NoticeFixture(Path directory, Route... routes) {
    database = Database.open(directory.resolve("alarms.db"), clock);
    alarms = new AlarmStore(database);
    store = new NoticeStore(database);
    planner = planner(routes);
  }

  NoticePlanner planner(Route... routes) {
    return new NoticePlanner(List.of(routes), new Grouping(WINDOW, MAX_SINGLE), store, database);
  }

  /** A new alarm, stored as the engine does. */
  Alarm alarm(Priority priority) {
    var rule = Rules.with(Rules.high("rule-" + ++rules, "Level", 90, 0), priority);
    Alarm alarm = Alarm.raise(rule, 95.5, clock.instant());
    return alarm.withId(alarms.insert(alarm));
  }

  Notice raised(Priority priority) {
    return Notice.of(Notice.Kind.RAISED, alarm(priority), clock.instant());
  }

  void raise(int count, Priority priority) {
    for (int i = 0; i < count; i++) {
      planner.add(raised(priority), clock.instant());
    }
  }

  /** The first one first. */
  List<QueuedNotice> queue(String channel) {
    return store.search(null, channel, null, 0, 200).items().reversed();
  }

  long count(String channel, QueuedNotice.Status status) {
    return queue(channel).stream().filter(n -> n.status() == status).count();
  }

  List<Notice> summaries(String channel) {
    return queue(channel).stream()
        .map(QueuedNotice::notice)
        .filter(n -> n.kind() == Notice.Kind.SUMMARY)
        .toList();
  }

  @Override
  public void close() {
    database.close();
  }
}
