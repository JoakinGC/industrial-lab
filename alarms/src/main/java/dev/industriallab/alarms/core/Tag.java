package dev.industriallab.alarms.core;

import java.time.Duration;

/**
 * A node to read.
 *
 * @param name identifies the tag in the rules and in the API.
 * @param nodeId without the namespace.
 * @param unit may be null.
 */
public record Tag(
    String name, String namespaceUri, String nodeId, String unit, Duration samplingInterval) {}
