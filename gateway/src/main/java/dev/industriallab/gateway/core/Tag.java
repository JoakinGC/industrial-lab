package dev.industriallab.gateway.core;

import java.time.Duration;

/**
 * A node to read and where to publish it.
 *
 * @param name identifies the tag.
 * @param label name for people; may be null.
 * @param nodeId without the namespace.
 * @param unit may be null.
 */
public record Tag(
    String name,
    String label,
    String topic,
    String namespaceUri,
    String nodeId,
    String unit,
    Duration samplingInterval) {}
