package dev.industriallab.simulator.plant;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class PlantModelTest {

  private static final double DT = 0.2;
  private static final int STEPS_PER_HOUR = (int) (3600 / DT);

  private final PlantModel plant = new PlantModel(42);

  @Test
  void sameSeedAndCommandsGiveTheSameHistory() {
    assertThat(history(1)).isEqualTo(history(1));
    assertThat(history(1)).isNotEqualTo(history(2));
  }

  private static List<Map<Tag, Object>> history(long seed) {
    var plant = new PlantModel(seed);
    var history = new ArrayList<Map<Tag, Object>>();
    for (int i = 0; i < 2000; i++) {
      if (i == 500) {
        plant.write(Tag.PUMP2_COMMAND, true);
      }
      plant.step(DT, Set.of());
      history.add(plant.values());
    }
    return history;
  }

  @Test
  void automaticControlCyclesPump1BetweenItsLevels() {
    stepUntil(v -> (Boolean) v.get(Tag.PUMP1_RUNNING));
    assertThat(level()).isBetween(69.9, 70.5);

    stepUntil(v -> !(Boolean) v.get(Tag.PUMP1_RUNNING));
    assertThat(level()).isBetween(29.5, 30.1);

    stepUntil(v -> (Boolean) v.get(Tag.PUMP1_RUNNING));
    assertThat(level()).isBetween(69.9, 70.5);
  }

  @Test
  void normalOperationStaysBelowTheAlarmThresholds() {
    for (int i = 0; i < 3 * STEPS_PER_HOUR; i++) {
      plant.step(DT, Set.of());
      plant
          .values()
          .forEach(
              (tag, value) -> {
                boolean inrush = tag == Tag.PUMP1_CURRENT || tag == Tag.PUMP2_CURRENT;
                if (value instanceof Double d && !inrush) {
                  assertThat(d).as(tag.id()).isBetween(0.0, tag.alarmThreshold());
                }
              });
    }
  }

  @Test
  void runningPumpMovesWaterAndDrawsCurrent() {
    assertThat(value(Tag.OUTFLOW)).isZero();
    assertThat(value(Tag.PUMP1_CURRENT)).isZero();
    double restingPressure = value(Tag.PRESSURE);

    plant.write(Tag.AUTO_MODE, false);
    plant.write(Tag.PUMP1_COMMAND, true);
    plant.step(DT, Set.of());
    assertThat(value(Tag.PUMP1_CURRENT)).as("inrush").isGreaterThan(15);

    steps(75);
    assertThat(value(Tag.OUTFLOW)).isEqualTo(90);
    assertThat(value(Tag.PUMP1_CURRENT)).isEqualTo(9.5);
    assertThat(value(Tag.PRESSURE)).isGreaterThan(restingPressure);
  }

  @Test
  void trippedPumpDoesNotRunAndTheStandbyPumpTakesOver() {
    for (int i = 0; i < STEPS_PER_HOUR && !(Boolean) plant.values().get(Tag.PUMP2_RUNNING); i++) {
      plant.step(DT, Set.of(1));
      assertThat(plant.values().get(Tag.PUMP1_RUNNING)).isEqualTo(false);
    }
    assertThat(plant.values())
        .containsEntry(Tag.PUMP1_COMMAND, true)
        .containsEntry(Tag.PUMP2_RUNNING, true);
    assertThat(level()).isBetween(84.9, 85.5);

    plant.step(DT, Set.of());
    assertThat(plant.values().get(Tag.PUMP1_RUNNING)).as("after the trip").isEqualTo(true);
  }

  @Test
  void manualModeDoesNotProtectTheTankAndTheLevelStaysInRange() {
    plant.write(Tag.AUTO_MODE, false);
    steps(STEPS_PER_HOUR);
    assertThat(level()).as("overflowing").isEqualTo(100);

    plant.write(Tag.PUMP1_COMMAND, true);
    plant.write(Tag.PUMP2_COMMAND, true);
    stepUntil(v -> (Double) v.get(Tag.TANK_LEVEL) < 0.01);
    steps(10);
    assertThat(level()).isBetween(0.0, 0.01);
    assertThat(value(Tag.OUTFLOW))
        .as("an empty tank delivers what it receives")
        .isCloseTo(value(Tag.INFLOW), org.assertj.core.data.Offset.offset(1.0));
  }

  private void steps(int count) {
    for (int i = 0; i < count; i++) {
      plant.step(DT, Set.of());
    }
  }

  private void stepUntil(Predicate<Map<Tag, Object>> condition) {
    for (int i = 0; i < STEPS_PER_HOUR; i++) {
      plant.step(DT, Set.of());
      if (condition.test(plant.values())) {
        return;
      }
    }
    throw new AssertionError("condition not met in one simulated hour: " + plant.values());
  }

  private double level() {
    return value(Tag.TANK_LEVEL);
  }

  private double value(Tag tag) {
    return (Double) plant.values().get(tag);
  }
}
