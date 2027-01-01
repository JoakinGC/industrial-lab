package dev.industriallab.alarms.engine;

import dev.industriallab.alarms.MutableClock;
import dev.industriallab.alarms.alarm.Alarm;
import dev.industriallab.alarms.alarm.AlarmEvent;
import dev.industriallab.alarms.alarm.AlarmState;
import dev.industriallab.alarms.core.Quality;
import dev.industriallab.alarms.core.Sample;
import dev.industriallab.alarms.core.Tag;
import dev.industriallab.alarms.notice.NoticePlanner;
import dev.industriallab.alarms.notice.NoticePlanner.Grouping;
import dev.industriallab.alarms.notice.NoticePlanner.Route;
import dev.industriallab.alarms.notice.QueuedNotice;
import dev.industriallab.alarms.rule.Priority;
import dev.industriallab.alarms.rule.Rule;
import dev.industriallab.alarms.store.AlarmStore;
import dev.industriallab.alarms.store.Database;
import dev.industriallab.alarms.store.NoticeStore;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

/** The engine with its real database and a clock moved by the test, without plant or channels. */
final class EngineFixture implements AutoCloseable {

  static final Duration RETENTION = Duration.ofDays(30);

  final MutableClock clock;
  final Database database;
  final AlarmStore store;
  final NoticeStore notices;
  final AlarmEngine engine;

  EngineFixture(Path directory, MutableClock clock, Rule... rules) {
    this.clock = clock;
    database = Database.open(directory.resolve("alarms.db"), clock);
    store = new AlarmStore(database);
    notices = new NoticeStore(database);
    var planner =
        new NoticePlanner(
            List.of(new Route("TEST", Priority.LOW)),
            new Grouping(Duration.ofSeconds(30), 100),
            notices,
            database);
    List<Tag> tags =
        Stream.of("Level", "Pressure", "Running", "Command").map(EngineFixture::tag).toList();
    engine =
        new AlarmEngine(
            tags, List.of(rules), database, store, planner, () -> {},
            new AlarmEngine.Settings(Duration.ofHours(24), RETENTION), clock);
    engine.start();
  }

  private static Tag tag(String name) {
    return new Tag(name, "urn:test", "s=" + name, null, Duration.ofSeconds(1));
  }

  EngineFixture connected() {
    engine.connected();
    return this;
  }

  void value(String tag, Object value) {
    engine.accept(tag(tag), new Sample(value, Quality.GOOD, clock.instant()));
  }

  void bad(String tag) {
    engine.accept(tag(tag), Sample.bad(clock.instant()));
  }

  /** Time goes by, with the periodic call of every second. */
  void seconds(long seconds) {
    for (long i = 0; i < seconds; i++) {
      clock.advance(Duration.ofSeconds(1));
      engine.tick();
    }
  }

  /** The only open alarm. */
  Alarm alarm() {
    List<Alarm> open = open();
    if (open.size() != 1) {
      throw new AssertionError("One open alarm expected, but there are " + open);
    }
    return open.getFirst();
  }

  AlarmState state() {
    return alarm().state();
  }

  List<Alarm> open() {
    return engine.open().stream().map(AlarmEngine.OpenAlarm::alarm).toList();
  }

  /** Also the closed ones, the last one first. */
  List<Alarm> all() {
    return store.search(new AlarmStore.Filter(null, null, null, null, null, null), 0, 200).items();
  }

  List<AlarmEvent.Type> events(long id) {
    return store.events(id).stream().map(AlarmEvent::type).toList();
  }

  /** Kinds of the notices sent to the channel, the first one first, such as "RAISED 1". */
  List<String> told() {
    List<QueuedNotice> all = notices.search(null, null, null, 0, 200).items();
    return all.reversed().stream()
        .map(n -> n.notice().kind() + " " + n.notice().alarm().id())
        .toList();
  }

  /** As if the process died: nothing is told to the engine. */
  @Override
  public void close() {
    database.close();
  }
}
