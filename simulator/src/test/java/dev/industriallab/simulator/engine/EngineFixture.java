package dev.industriallab.simulator.engine;

import dev.industriallab.simulator.fault.Fault;
import dev.industriallab.simulator.fault.FaultRequest;
import dev.industriallab.simulator.plant.Tag;
import dev.industriallab.simulator.plant.TagSample;
import dev.industriallab.simulator.recording.RecordingStore;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

/** An engine whose time only moves when the test says so. */
final class EngineFixture {

  static final Duration TICK = Duration.ofMillis(200);

  final MutableClock clock = new MutableClock();
  final SimulationEngine engine;

  EngineFixture(Path dataDir) {
    this(dataDir, Duration.ofHours(1));
  }

  EngineFixture(Path dataDir, Duration maxRecording) {
    engine = new SimulationEngine(clock, 42, TICK, new RecordingStore(dataDir), maxRecording);
  }

  void tick() {
    clock.advance(TICK);
    engine.tick();
  }

  void ticks(int count) {
    for (int i = 0; i < count; i++) {
      tick();
    }
  }

  TagSample observed(Tag tag) {
    return engine.snapshot().observed().get(tag);
  }

  TagSample actual(Tag tag) {
    return engine.snapshot().actual().get(tag);
  }

  Fault addFault(String type, String target, Map<String, Object> parameters) {
    return addFault(type, target, null, parameters);
  }

  Fault addFault(String type, String target, Double seconds, Map<String, Object> parameters) {
    return engine.addFault(new FaultRequest(type, target, seconds, parameters));
  }
}
