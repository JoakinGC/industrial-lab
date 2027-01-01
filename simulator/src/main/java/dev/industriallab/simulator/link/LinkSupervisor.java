package dev.industriallab.simulator.link;

import dev.industriallab.simulator.Protocol;
import dev.industriallab.simulator.engine.SimulationEngine;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runs the protocol servers and opens or closes them as CONNECTION_DROP faults come and go. */
public final class LinkSupervisor {

  private static final Logger log = LoggerFactory.getLogger(LinkSupervisor.class);

  private static final long CHECK_INTERVAL_MS = 100;

  /** Address of a protocol server. */
  public record Endpoint(String bindAddress, int port) {}

  private final SimulationEngine engine;
  private final List<PlantLink> links;
  /** Links whose last change failed, to log each problem once and not ten times a second. */
  private final Set<Protocol> failing = new HashSet<>();

  private ScheduledExecutorService scheduler;

  public LinkSupervisor(
      SimulationEngine engine, Endpoint opcUa, String opcUaAdvertisedHost, Endpoint modbus) {
    this.engine = engine;
    this.links =
        List.of(
            new OpcUaLink(engine, opcUa.bindAddress(), opcUa.port(), opcUaAdvertisedHost),
            new ModbusLink(engine, modbus.bindAddress(), modbus.port()));
  }

  /** Opens every link. Fails if any port is taken. */
  public void start() {
    for (PlantLink link : links) {
      try {
        link.open();
      } catch (Exception e) {
        stop();
        throw new IllegalStateException(
            "Cannot start the " + link.protocol() + " server; is its port already in use?", e);
      }
    }
    scheduler =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("link-supervisor").factory());
    scheduler.scheduleWithFixedDelay(
        this::reconcile, CHECK_INTERVAL_MS, CHECK_INTERVAL_MS, TimeUnit.MILLISECONDS);
  }

  public void stop() {
    if (scheduler != null) {
      scheduler.shutdown();
      try {
        scheduler.awaitTermination(5, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
    for (PlantLink link : links) {
      try {
        link.shutdown();
      } catch (Exception e) {
        log.warn("Error stopping the {} server", link.protocol(), e);
      }
    }
  }

  /** Whether each protocol is accepting connections right now. */
  public Map<Protocol, Boolean> status() {
    var status = new EnumMap<Protocol, Boolean>(Protocol.class);
    links.forEach(link -> status.put(link.protocol(), link.isOpen()));
    return status;
  }

  private void reconcile() {
    Set<Protocol> dropped = engine.snapshot().droppedLinks();
    for (PlantLink link : links) {
      boolean wanted = !dropped.contains(link.protocol());
      if (wanted == link.isOpen()) {
        continue;
      }
      try {
        if (wanted) {
          link.open();
        } else {
          link.close();
        }
        failing.remove(link.protocol());
        log.info("{} link {}", link.protocol(), wanted ? "restored" : "dropped");
      } catch (Exception e) {
        // Tried again on the next check.
        if (failing.add(link.protocol())) {
          log.error("Cannot {} the {} link", wanted ? "restore" : "drop", link.protocol(), e);
        }
      }
    }
  }
}
