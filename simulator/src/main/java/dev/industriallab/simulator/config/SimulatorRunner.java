package dev.industriallab.simulator.config;

import dev.industriallab.simulator.engine.SimulationEngine;
import dev.industriallab.simulator.link.LinkSupervisor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/** Ties the engine and the protocol servers to the life of the application. */
@Component
class SimulatorRunner implements SmartLifecycle {

  private static final Logger log = LoggerFactory.getLogger(SimulatorRunner.class);

  private final SimulationEngine engine;
  private final LinkSupervisor links;
  private final SimulatorProperties properties;
  private volatile ScheduledExecutorService ticker;

  SimulatorRunner(SimulationEngine engine, LinkSupervisor links, SimulatorProperties properties) {
    this.engine = engine;
    this.links = links;
    this.properties = properties;
  }

  @Override
  public void start() {
    links.start();
    long tick = properties.tick().toMillis();
    ticker =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("plant-ticker").factory());
    ticker.scheduleAtFixedRate(this::tick, tick, tick, TimeUnit.MILLISECONDS);
    log.info(
        "Plant running. OPC UA on opc.tcp://{}:{}, Modbus TCP on {}:{}, recordings in {}",
        properties.opcua().advertisedHost(),
        properties.opcua().port(),
        properties.modbus().bindAddress(),
        properties.modbus().port(),
        properties.dataDir().toAbsolutePath().normalize());
  }

  private void tick() {
    try {
      engine.tick();
    } catch (RuntimeException e) {
      // An exception out of here would silently stop the schedule, and the plant with it.
      log.error("Error advancing the plant", e);
    }
  }

  @Override
  public void stop() {
    ticker.shutdown();
    ticker = null;
    links.stop();
  }

  @Override
  public boolean isRunning() {
    return ticker != null;
  }
}
