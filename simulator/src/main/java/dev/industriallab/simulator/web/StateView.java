package dev.industriallab.simulator.web;

import dev.industriallab.simulator.Protocol;
import dev.industriallab.simulator.engine.Snapshot;
import dev.industriallab.simulator.fault.Fault;
import dev.industriallab.simulator.plant.Quality;
import dev.industriallab.simulator.plant.Tag;
import dev.industriallab.simulator.plant.TagSample;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** JSON of {@code /api/state} and of each event of {@code /api/stream}. */
record StateView(
    Instant timestamp,
    Mode mode,
    List<TagView> tags,
    List<Fault> faults,
    Map<Protocol, LinkStatus> links,
    String recordingId,
    Snapshot.ReplayStatus replay) {

  enum Mode {
    LIVE,
    REPLAY
  }

  enum LinkStatus {
    UP,
    DOWN
  }

  /**
   * @param value what clients of any protocol see; null if the quality is BAD.
   * @param actualValue the value without faults.
   */
  record TagView(
      String tag,
      String type,
      String unit,
      boolean writable,
      Object value,
      Quality quality,
      Instant sourceTimestamp,
      Object actualValue) {}

  static StateView of(Snapshot snapshot, Map<Protocol, Boolean> links) {
    var linkStatus = new java.util.EnumMap<Protocol, LinkStatus>(Protocol.class);
    links.forEach((protocol, up) -> linkStatus.put(protocol, up ? LinkStatus.UP : LinkStatus.DOWN));
    return new StateView(
        snapshot.timestamp(),
        snapshot.replay() == null ? Mode.LIVE : Mode.REPLAY,
        Arrays.stream(Tag.values()).map(tag -> tagView(tag, snapshot)).toList(),
        snapshot.faults(),
        linkStatus,
        snapshot.recordingId(),
        snapshot.replay());
  }

  static TagView tagView(Tag tag, Snapshot snapshot) {
    TagSample observed = snapshot.observed().get(tag);
    return new TagView(
        tag.id(),
        tag.type().label(),
        tag.unit(),
        tag.writable(),
        observed.value(),
        observed.quality(),
        observed.sourceTimestamp(),
        snapshot.actual().get(tag).value());
  }
}
