package dev.industriallab.simulator.fault;

import java.time.Instant;
import java.util.Map;

/**
 * An active, already validated fault.
 *
 * @param target tag id, pump id, protocol name or {@code *}, depending on the type.
 * @param parameters all parameters in effect, defaults included.
 * @param expiresAt {@code null} if it stays until it is removed.
 */
public record Fault(
    String id,
    FaultType type,
    String target,
    Map<String, Number> parameters,
    Instant startedAt,
    Instant expiresAt) {

  double parameter(String name) {
    return parameters.get(name).doubleValue();
  }

  boolean hasExpired(Instant now) {
    return expiresAt != null && !now.isBefore(expiresAt);
  }
}
