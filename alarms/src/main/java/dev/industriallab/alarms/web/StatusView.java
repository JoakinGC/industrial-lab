package dev.industriallab.alarms.web;

import dev.industriallab.alarms.alarm.AlarmState;
import dev.industriallab.alarms.alarm.Silence;
import dev.industriallab.alarms.core.LinkMonitor;
import dev.industriallab.alarms.core.Quality;
import dev.industriallab.alarms.core.Sample;
import dev.industriallab.alarms.engine.AlarmEngine.TagState;
import dev.industriallab.alarms.store.Database;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** JSON of {@code /api/status} and of each event of the stream; described in docs/SPEC.md. */
record StatusView(
    Instant timestamp,
    Instant startedAt,
    Map<String, LinkView> links,
    Map<AlarmState, Integer> counts,
    List<AlarmView> alarms,
    List<Silence> silences,
    List<ChannelView> channels,
    List<TagView> tags,
    ErrorView databaseError) {

  record LinkView(
      String status, String endpoint, Instant since, long reconnections, ErrorView lastError) {

    static LinkView of(LinkMonitor link) {
      LinkMonitor.State state = link.state();
      return new LinkView(
          state.up() ? "UP" : "DOWN",
          link.endpoint(),
          state.since(),
          state.reconnections(),
          state.lastError() == null
              ? null
              : new ErrorView(state.lastError().message(), state.lastError().timestamp()));
    }
  }

  /**
   * @param disabledReason null if it is enabled.
   */
  record ChannelView(
      String name,
      boolean enabled,
      String disabledReason,
      String target,
      String minPriority,
      long waiting,
      long failed,
      Instant lastDeliveryAt,
      ErrorView lastError) {}

  record TagView(
      String tag,
      String unit,
      Object value,
      Quality quality,
      Instant sourceTimestamp,
      String error) {

    static TagView of(TagState state) {
      Sample sample = state.sample();
      return new TagView(
          state.tag().name(),
          state.tag().unit(),
          sample == null ? null : sample.value(),
          sample == null ? null : sample.quality(),
          sample == null ? null : sample.sourceTimestamp(),
          state.error());
    }
  }

  record ErrorView(String message, Instant timestamp) {

    static ErrorView of(Database.Failure failure) {
      return failure == null ? null : new ErrorView(failure.message(), failure.timestamp());
    }
  }

  static Map<AlarmState, Integer> count(List<AlarmView> alarms) {
    var counts = new EnumMap<AlarmState, Integer>(AlarmState.class);
    for (AlarmState state : AlarmState.values()) {
      if (state != AlarmState.CLOSED) {
        counts.put(state, 0);
      }
    }
    alarms.forEach(alarm -> counts.merge(alarm.state(), 1, Integer::sum));
    return counts;
  }
}
