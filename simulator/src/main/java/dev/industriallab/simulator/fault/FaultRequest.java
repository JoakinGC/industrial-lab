package dev.industriallab.simulator.fault;

import java.util.Map;

/** A fault as asked for by a user; nothing in it can be trusted yet. */
public record FaultRequest(
    String type, String target, Double durationSeconds, Map<String, Object> parameters) {}
