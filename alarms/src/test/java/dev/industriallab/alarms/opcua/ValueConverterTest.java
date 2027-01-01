package dev.industriallab.alarms.opcua;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.uint;

import dev.industriallab.alarms.core.Quality;
import dev.industriallab.alarms.opcua.ValueConverter.UnsupportedValueException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.DateTime;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.junit.jupiter.api.Test;

class ValueConverterTest {

  private static final Instant NOW = Instant.parse("2026-05-06T07:08:09Z");
  private static final Instant SOURCE = Instant.parse("2026-01-01T00:00:00.123Z");

  private final ValueConverter converter = new ValueConverter(Clock.fixed(NOW, ZoneOffset.UTC));

  private static DataValue data(Object value, StatusCode status) {
    return new DataValue(new Variant(value), status, new DateTime(SOURCE), null);
  }

  @Test
  void numbersAndBooleansAreTaken() throws Exception {
    for (Object value : new Object[] {1.5, 1.5f, true, (short) -3}) {
      assertThat(converter.convert(data(value, StatusCode.GOOD)).value()).isEqualTo(value);
    }
    var unsigned = converter.convert(data(uint(4_000_000_000L), StatusCode.GOOD));
    assertThat(unsigned.value()).isEqualTo(4e9);
    assertThat(unsigned.sourceTimestamp()).isEqualTo(SOURCE);
  }

  @Test
  void aBadValueIsNotKept() throws Exception {
    var sample = converter.convert(data(1.5, StatusCode.BAD));
    assertThat(sample.quality()).isEqualTo(Quality.BAD);
    assertThat(sample.value()).isNull();
  }

  @Test
  void whatNoRuleCanJudgeIsRejectedInsteadOfLookingNormal() {
    for (Object value : Arrays.asList(Double.NaN, Float.POSITIVE_INFINITY, "text", new Double[] {1.0}, null)) {
      assertThatThrownBy(() -> converter.convert(data(value, StatusCode.GOOD)))
          .isInstanceOf(UnsupportedValueException.class);
    }
  }

  @Test
  void withoutATimestampItIsNow() throws Exception {
    var data = new DataValue(new Variant(1), StatusCode.GOOD, null, null);
    assertThat(converter.convert(data).sourceTimestamp()).isEqualTo(NOW);
  }
}
