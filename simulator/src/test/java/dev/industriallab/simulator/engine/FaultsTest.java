package dev.industriallab.simulator.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.industriallab.simulator.Protocol;
import dev.industriallab.simulator.SimulatorException;
import dev.industriallab.simulator.fault.Fault;
import dev.industriallab.simulator.plant.Quality;
import dev.industriallab.simulator.plant.Tag;
import dev.industriallab.simulator.plant.TagSample;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class FaultsTest {

  private static final String LEVEL = "PumpStation1.Tank.Level";

  @TempDir Path dataDir;
  private EngineFixture fixture;

  @BeforeEach
  void setUp() {
    fixture = new EngineFixture(dataDir);
    fixture.ticks(10);
  }

  @Test
  void withoutFaultsClientsSeeThePhysicalValues() {
    assertThat(fixture.engine.snapshot().observed())
        .isEqualTo(fixture.engine.snapshot().actual())
        .containsOnlyKeys(Tag.values());
  }

  @Test
  void freezeKeepsTheValueButNotTheTimestamp() {
    Object before = fixture.actual(Tag.TANK_LEVEL).value();
    fixture.addFault("SENSOR_FREEZE", LEVEL, null);
    fixture.ticks(20);

    assertThat(fixture.observed(Tag.TANK_LEVEL).value()).isEqualTo(before);
    assertThat(fixture.observed(Tag.TANK_LEVEL).sourceTimestamp())
        .isEqualTo(fixture.clock.instant());
    assertThat(fixture.actual(Tag.TANK_LEVEL).value()).isNotEqualTo(before);
    assertThat(fixture.observed(Tag.INFLOW)).isEqualTo(fixture.actual(Tag.INFLOW));
  }

  @Test
  void noiseIsCentredOnTheValueWithTheRequestedDeviation() {
    fixture.addFault("SENSOR_NOISE", LEVEL, Map.of("stdDev", 2));
    var errors = new ArrayList<Double>();
    for (int i = 0; i < 5000; i++) {
      fixture.tick();
      errors.add(
          (Double) fixture.observed(Tag.TANK_LEVEL).value()
              - (Double) fixture.actual(Tag.TANK_LEVEL).value());
    }
    double mean = errors.stream().mapToDouble(e -> e).average().orElseThrow();
    double variance =
        errors.stream().mapToDouble(e -> (e - mean) * (e - mean)).average().orElseThrow();
    assertThat(mean).isBetween(-0.15, 0.15);
    assertThat(Math.sqrt(variance)).isBetween(1.9, 2.1);
  }

  @Test
  void badQualityHasNoValue() {
    fixture.addFault("BAD_QUALITY", LEVEL, null);

    assertThat(fixture.observed(Tag.TANK_LEVEL))
        .isEqualTo(TagSample.bad(fixture.clock.instant()));
    assertThat(fixture.actual(Tag.TANK_LEVEL).quality()).isEqualTo(Quality.GOOD);
  }

  @Test
  void delayShowsOldSamplesWithTheirOwnTimestamp() {
    var past = new ArrayList<TagSample>();
    for (int i = 0; i < 10; i++) {
      fixture.tick();
      past.add(fixture.actual(Tag.TANK_LEVEL));
    }
    fixture.addFault("DELAY", LEVEL, Map.of("delayMs", 1000));
    assertThat(fixture.observed(Tag.TANK_LEVEL)).isEqualTo(past.get(4));

    fixture.ticks(3);
    assertThat(fixture.observed(Tag.TANK_LEVEL)).isEqualTo(past.get(7));
  }

  @Test
  void theLongestDelayIsServedInFull() {
    fixture.ticks(1600);
    fixture.addFault("DELAY", LEVEL, Map.of("delayMs", 300_000));
    fixture.ticks(100);
    assertThat(fixture.observed(Tag.TANK_LEVEL).sourceTimestamp())
        .isEqualTo(fixture.clock.instant().minusSeconds(300));
  }

  @Test
  void floodCrossesTheThresholdEveryHalfPeriod() {
    fixture.addFault(
        "ALARM_FLOOD", LEVEL, Map.of("threshold", 80, "amplitude", 3, "periodMs", 800));
    var values = new ArrayList<Object>();
    values.add(fixture.observed(Tag.TANK_LEVEL).value());
    for (int i = 0; i < 7; i++) {
      fixture.tick();
      values.add(fixture.observed(Tag.TANK_LEVEL).value());
    }
    assertThat(values).containsExactly(83.0, 83.0, 77.0, 77.0, 83.0, 83.0, 77.0, 77.0);
  }

  @Test
  void floodOnEveryTagLeavesBooleansAlone() {
    fixture.addFault("ALARM_FLOOD", "*", null);
    for (Tag tag : Tag.values()) {
      if (tag.type() == Tag.Type.DOUBLE) {
        assertThat((Double) fixture.observed(tag).value())
            .as(tag.id())
            .isGreaterThan(tag.alarmThreshold());
      } else {
        assertThat(fixture.observed(tag)).isEqualTo(fixture.actual(tag));
      }
    }
  }

  @Test
  void observationFaultsDoNotChangeThePhysicalPlant(@TempDir Path otherDir) {
    var untouched = new EngineFixture(otherDir);
    untouched.ticks(10);
    fixture.addFault("SENSOR_FREEZE", "*", null);
    fixture.addFault("SENSOR_NOISE", "*", null);
    fixture.addFault("DELAY", "*", Map.of("delayMs", 500));
    fixture.addFault("ALARM_FLOOD", "*", null);
    fixture.addFault("BAD_QUALITY", "*", null);
    fixture.addFault("CONNECTION_DROP", "*", null);
    for (int i = 0; i < 2000; i++) {
      fixture.tick();
      untouched.tick();
      assertThat(fixture.engine.snapshot().actual())
          .isEqualTo(untouched.engine.snapshot().actual());
    }
  }

  @Test
  void pumpTripStopsThePumpAndRemovingItLetsThePumpRun() {
    fixture.engine.write(Map.of(Tag.PUMP1_COMMAND, true));
    fixture.tick();
    assertThat(fixture.actual(Tag.PUMP1_RUNNING).value()).isEqualTo(true);

    Fault trip = fixture.addFault("PUMP_TRIP", "PumpStation1.Pump1", null);
    fixture.tick();
    assertThat(fixture.actual(Tag.PUMP1_RUNNING).value()).isEqualTo(false);
    assertThat(fixture.actual(Tag.PUMP1_COMMAND).value()).isEqualTo(true);

    fixture.engine.removeFault(trip.id());
    fixture.tick();
    assertThat(fixture.actual(Tag.PUMP1_RUNNING).value()).isEqualTo(true);
  }

  @Test
  void connectionDropNamesTheAffectedProtocols() {
    Fault modbus = fixture.addFault("CONNECTION_DROP", "MODBUS", null);
    assertThat(fixture.engine.snapshot().droppedLinks()).containsExactly(Protocol.MODBUS);
    Fault all = fixture.addFault("CONNECTION_DROP", null, null);
    assertThat(all.target()).isEqualTo("*");
    assertThat(fixture.engine.snapshot().droppedLinks()).containsOnly(Protocol.values());

    fixture.engine.removeFault(all.id());
    fixture.engine.removeFault(modbus.id());
    assertThat(fixture.engine.snapshot().droppedLinks()).isEmpty();
  }

  @Test
  void faultsExpireOnTime() {
    Fault fault = fixture.addFault("BAD_QUALITY", LEVEL, 1.0, null);
    assertThat(fault.expiresAt()).isEqualTo(fault.startedAt().plusSeconds(1));

    fixture.ticks(4);
    assertThat(fixture.observed(Tag.TANK_LEVEL).quality()).isEqualTo(Quality.BAD);
    fixture.tick();
    assertThat(fixture.observed(Tag.TANK_LEVEL).quality()).isEqualTo(Quality.GOOD);
    assertThat(fixture.engine.snapshot().faults()).isEmpty();
  }

  @Test
  void clearRemovesEveryFaultAndIdsAreNotReused() {
    var ids = new HashSet<String>();
    ids.add(fixture.addFault("BAD_QUALITY", LEVEL, null).id());
    ids.add(fixture.addFault("SENSOR_FREEZE", LEVEL, null).id());
    fixture.engine.clearFaults();
    assertThat(fixture.engine.snapshot().faults()).isEmpty();
    assertThat(fixture.observed(Tag.TANK_LEVEL)).isEqualTo(fixture.actual(Tag.TANK_LEVEL));

    ids.add(fixture.addFault("BAD_QUALITY", LEVEL, null).id());
    assertThat(ids).hasSize(3);
  }

  static Stream<Arguments> invalidRequests() {
    var nan = new HashMap<String, Object>();
    nan.put("stdDev", Double.NaN);
    return Stream.of(
        Arguments.of(null, LEVEL, null, null, "'type' is required"),
        Arguments.of("EXPLODE", LEVEL, null, null, "Unknown fault type 'EXPLODE'"),
        Arguments.of("BAD_QUALITY", null, null, null, "'target' is required"),
        Arguments.of("BAD_QUALITY", "Nope", null, null, "Invalid target 'Nope'"),
        Arguments.of("SENSOR_NOISE", "PumpStation1.AutoMode", null, null, "Invalid target"),
        Arguments.of("PUMP_TRIP", "*", null, null, "Invalid target"),
        Arguments.of("CONNECTION_DROP", LEVEL, null, null, "Invalid target"),
        Arguments.of("BAD_QUALITY", LEVEL, 0.0, null, "'durationSeconds'"),
        Arguments.of("BAD_QUALITY", LEVEL, -1.0, null, "'durationSeconds'"),
        Arguments.of("BAD_QUALITY", LEVEL, Double.NaN, null, "'durationSeconds'"),
        Arguments.of("BAD_QUALITY", LEVEL, 86_401.0, null, "'durationSeconds'"),
        Arguments.of("BAD_QUALITY", LEVEL, null, Map.of("x", 1), "Unknown parameter(s) [x]"),
        Arguments.of("DELAY", LEVEL, null, null, "'delayMs' is required"),
        Arguments.of("DELAY", LEVEL, null, Map.of("delayMs", "10"), "must be a number"),
        Arguments.of("DELAY", LEVEL, null, Map.of("delayMs", 300_001), "between 1 and 300000"),
        Arguments.of("SENSOR_NOISE", LEVEL, null, nan, "'stdDev' must be between"),
        Arguments.of("ALARM_FLOOD", LEVEL, null, Map.of("periodMs", 399), "between 400 and"),
        Arguments.of("ALARM_FLOOD", "*", null, Map.of("threshold", 5), "Unknown parameter(s)"));
  }

  @ParameterizedTest
  @MethodSource("invalidRequests")
  void invalidRequestsAreExplained(
      String type, String target, Double seconds, Map<String, Object> params, String message) {
    assertThatThrownBy(() -> fixture.addFault(type, target, seconds, params))
        .isInstanceOfSatisfying(
            SimulatorException.class,
            e -> assertThat(e.reason()).isEqualTo(SimulatorException.Reason.INVALID))
        .hasMessageContaining(message);
    assertThat(fixture.engine.snapshot().faults()).isEmpty();
  }

  @Test
  void theNumberOfActiveFaultsIsBounded() {
    for (int i = 0; i < 100; i++) {
      fixture.addFault("BAD_QUALITY", LEVEL, null);
    }
    assertThatThrownBy(() -> fixture.addFault("BAD_QUALITY", LEVEL, null))
        .isInstanceOfSatisfying(
            SimulatorException.class,
            e -> assertThat(e.reason()).isEqualTo(SimulatorException.Reason.CONFLICT));
  }

  @Test
  void writesAreVisibleAtOnceAndValidated() {
    fixture.engine.write(Map.of(Tag.AUTO_MODE, false));
    assertThat(fixture.observed(Tag.AUTO_MODE).value()).isEqualTo(false);

    assertThatThrownBy(() -> fixture.engine.write(Map.of(Tag.TANK_LEVEL, 5.0)))
        .hasMessageContaining("read-only");
    assertThatThrownBy(() -> fixture.engine.write(Map.of(Tag.AUTO_MODE, "true")))
        .hasMessageContaining("needs a Boolean value");
  }

  @Test
  void theClockOnlyStampsAndDoesNotDriveThePlant(@TempDir Path otherDir) {
    var other = new EngineFixture(otherDir);
    other.clock.advance(Duration.ofDays(3));
    other.ticks(10);
    assertThat(other.actual(Tag.TANK_LEVEL).value())
        .isEqualTo(fixture.actual(Tag.TANK_LEVEL).value());
  }
}
