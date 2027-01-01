package dev.industriallab.simulator.engine;

import dev.industriallab.simulator.fault.Fault;
import dev.industriallab.simulator.Protocol;
import dev.industriallab.simulator.plant.Tag;
import dev.industriallab.simulator.plant.TagSample;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Immutable picture of the simulator at one instant. Every protocol serves the same one.
 *
 * @param observed what clients see, faults included.
 * @param actual the values before faults: the physical state or, during a replay, the recording.
 * @param droppedLinks protocols a CONNECTION_DROP fault currently cuts.
 * @param recordingId recording in progress, or {@code null}.
 * @param replay replay in progress, or {@code null} when the plant is live.
 */
public record Snapshot(
    Instant timestamp,
    Map<Tag, TagSample> observed,
    Map<Tag, TagSample> actual,
    List<Fault> faults,
    Set<Protocol> droppedLinks,
    String recordingId,
    ReplayStatus replay) {

  /**
   * @param positionMs milliseconds into the recording, in recording time.
   */
  public record ReplayStatus(String id, double speed, long positionMs, long durationMs) {}
}
