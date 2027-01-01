package dev.industriallab.simulator.recording;

import java.time.Instant;

/**
 * @param active whether it is still being written.
 */
public record RecordingInfo(
    String id, Instant startedAt, long durationMs, long sizeBytes, boolean active) {}
