package dev.industriallab.alarms.alarm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.industriallab.alarms.alarm.AlarmState.Trigger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class AlarmStateTest {

  /** With the next one, all the combinations there are. */
  @ParameterizedTest
  @CsvSource({
    "ACTIVE_UNACKED, ACTIVATE,    ACTIVE_UNACKED",
    "ACTIVE_UNACKED, NORMALIZE,   NORMAL_UNACKED",
    "ACTIVE_UNACKED, ACKNOWLEDGE, ACTIVE_ACKED",
    "ACTIVE_ACKED,   ACTIVATE,    ACTIVE_ACKED",
    "ACTIVE_ACKED,   NORMALIZE,   CLOSED",
    "ACTIVE_ACKED,   ACKNOWLEDGE, ACTIVE_ACKED",
    "NORMAL_UNACKED, ACTIVATE,    ACTIVE_UNACKED",
    "NORMAL_UNACKED, NORMALIZE,   NORMAL_UNACKED",
    "NORMAL_UNACKED, ACKNOWLEDGE, CLOSED",
  })
  void transitions(AlarmState from, Trigger trigger, AlarmState to) {
    assertThat(from.on(trigger)).isEqualTo(to);
  }

  @ParameterizedTest
  @EnumSource(Trigger.class)
  void nothingChangesAClosedAlarm(Trigger trigger) {
    assertThatThrownBy(() -> AlarmState.CLOSED.on(trigger))
        .isInstanceOf(IllegalStateException.class);
  }
}
