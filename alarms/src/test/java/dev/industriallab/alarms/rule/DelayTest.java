package dev.industriallab.alarms.rule;

import static dev.industriallab.alarms.rule.Condition.MET;
import static dev.industriallab.alarms.rule.Condition.NOT_MET;
import static dev.industriallab.alarms.rule.Condition.UNKNOWN;
import static org.assertj.core.api.Assertions.assertThat;

import dev.industriallab.alarms.rule.Delay.Change;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class DelayTest {

  private final Delay delay = new Delay(Duration.ofSeconds(5), Duration.ofSeconds(10));

  private Change at(int second, Condition condition, boolean active) {
    return delay.check(condition, active, Instant.EPOCH.plusSeconds(second));
  }

  @Test
  void theConditionHasToLast() {
    assertThat(at(0, MET, false)).isEqualTo(Change.NONE);
    assertThat(at(4, MET, false)).isEqualTo(Change.NONE);
    assertThat(at(5, MET, false)).isEqualTo(Change.ACTIVATE);
    assertThat(at(6, MET, false)).as("until it is done").isEqualTo(Change.ACTIVATE);
    delay.reset();
    assertThat(at(7, NOT_MET, true)).isEqualTo(Change.NONE);
    assertThat(at(16, NOT_MET, true)).isEqualTo(Change.NONE);
    assertThat(at(17, NOT_MET, true)).isEqualTo(Change.NORMALIZE);
  }

  @Test
  void anInterruptionStartsTheWaitAgain() {
    at(0, MET, false);
    at(4, NOT_MET, false);
    assertThat(at(5, MET, false)).isEqualTo(Change.NONE);
    assertThat(at(9, MET, false)).isEqualTo(Change.NONE);
    assertThat(at(10, MET, false)).isEqualTo(Change.ACTIVATE);
  }

  @Test
  void theUnknownDoesNotRaiseAnAlarmButDoesNotForgetEither() {
    at(0, MET, false);
    assertThat(at(6, UNKNOWN, false)).isEqualTo(Change.NONE);
    assertThat(at(7, MET, false)).isEqualTo(Change.ACTIVATE);
  }

  @Test
  void theUnknownStartsAgainTheWaitToReturnToNormal() {
    at(0, NOT_MET, true);
    assertThat(at(9, UNKNOWN, true)).isEqualTo(Change.NONE);
    assertThat(at(10, NOT_MET, true)).isEqualTo(Change.NONE);
    assertThat(at(20, NOT_MET, true)).isEqualTo(Change.NORMALIZE);
  }

  @Test
  void withoutDelayItIsImmediate() {
    var immediate = new Delay(Duration.ZERO, Duration.ZERO);
    assertThat(immediate.check(MET, false, Instant.EPOCH)).isEqualTo(Change.ACTIVATE);
    immediate.reset();
    assertThat(immediate.check(NOT_MET, true, Instant.EPOCH)).isEqualTo(Change.NORMALIZE);
  }
}
