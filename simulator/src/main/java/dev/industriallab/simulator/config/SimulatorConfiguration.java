package dev.industriallab.simulator.config;

import dev.industriallab.simulator.engine.SimulationEngine;
import dev.industriallab.simulator.link.LinkSupervisor;
import dev.industriallab.simulator.link.LinkSupervisor.Endpoint;
import dev.industriallab.simulator.recording.RecordingStore;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class SimulatorConfiguration {

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean(destroyMethod = "close")
  SimulationEngine simulationEngine(Clock clock, SimulatorProperties properties) {
    return new SimulationEngine(
        clock,
        properties.seed(),
        properties.tick(),
        new RecordingStore(properties.dataDir()),
        properties.maxRecordingDuration());
  }

  /** Started and stopped by {@link SimulatorRunner}, not by the container. */
  @Bean(destroyMethod = "")
  LinkSupervisor linkSupervisor(SimulationEngine engine, SimulatorProperties properties) {
    var opcua = properties.opcua();
    var modbus = properties.modbus();
    return new LinkSupervisor(
        engine,
        new Endpoint(opcua.bindAddress(), opcua.port()),
        opcua.advertisedHost(),
        new Endpoint(modbus.bindAddress(), modbus.port()));
  }
}
