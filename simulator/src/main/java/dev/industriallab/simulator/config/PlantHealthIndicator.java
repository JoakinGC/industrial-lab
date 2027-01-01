package dev.industriallab.simulator.config;

import dev.industriallab.simulator.engine.SimulationEngine;
import dev.industriallab.simulator.engine.Snapshot;
import dev.industriallab.simulator.link.LinkSupervisor;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/** Down if the plant is not advancing. A link cut on purpose is not a failure of the simulator. */
@Component("plant")
class PlantHealthIndicator implements HealthIndicator {

  private static final Duration MAX_AGE = Duration.ofSeconds(5);

  private final SimulationEngine engine;
  private final LinkSupervisor links;
  private final Clock clock;

  PlantHealthIndicator(SimulationEngine engine, LinkSupervisor links, Clock clock) {
    this.engine = engine;
    this.links = links;
    this.clock = clock;
  }

  @Override
  public Health health() {
    Snapshot snapshot = engine.snapshot();
    Duration age = Duration.between(snapshot.timestamp(), clock.instant());
    return (age.compareTo(MAX_AGE) < 0 ? Health.up() : Health.down())
        .withDetail("lastUpdate", snapshot.timestamp().toString())
        .withDetail("links", links.status())
        .build();
  }
}
