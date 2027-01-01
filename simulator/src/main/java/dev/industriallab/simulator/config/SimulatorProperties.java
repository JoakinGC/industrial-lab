package dev.industriallab.simulator.config;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code simulator}; the defaults are in application.yml.
 *
 * @param seed seed of every random number: same seed, same plant.
 * @param tick simulated and real time between two states of the plant.
 * @param streamInterval time between two events of the SSE stream.
 * @param allowedHosts names by which the HTTP API may be called, without port.
 * @param dataDir where recordings are kept.
 * @param maxRecordingDuration a recording stops by itself after this time.
 */
@ConfigurationProperties("simulator")
public record SimulatorProperties(
    long seed,
    Duration tick,
    Duration streamInterval,
    List<String> allowedHosts,
    Path dataDir,
    Duration maxRecordingDuration,
    OpcUa opcua,
    Modbus modbus) {

  /**
   * @param advertisedHost host in the endpoint URL returned to clients; it must be one they can
   *     reach.
   */
  public record OpcUa(String bindAddress, int port, String advertisedHost) {}

  public record Modbus(String bindAddress, int port) {}

  public SimulatorProperties {
    allowedHosts = allowedHosts == null ? List.of() : List.copyOf(allowedHosts);
    if (allowedHosts.isEmpty()) {
      throw new IllegalArgumentException("simulator.allowed-hosts needs at least one name");
    }
    requireBetween("tick", tick, Duration.ofMillis(10), Duration.ofSeconds(1));
    requireBetween(
        "stream-interval", streamInterval, Duration.ofMillis(100), Duration.ofMinutes(1));
    requireBetween(
        "max-recording-duration",
        maxRecordingDuration,
        Duration.ofSeconds(1),
        Duration.ofDays(1));
  }

  private static void requireBetween(String name, Duration value, Duration min, Duration max) {
    if (value == null || value.compareTo(min) < 0 || value.compareTo(max) > 0) {
      throw new IllegalArgumentException(
          "simulator.%s must be between %s and %s".formatted(name, min, max));
    }
  }
}
