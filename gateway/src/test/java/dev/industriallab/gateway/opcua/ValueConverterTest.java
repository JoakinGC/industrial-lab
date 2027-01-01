package dev.industriallab.gateway.opcua;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.uint;
import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.ulong;

import dev.industriallab.gateway.core.Quality;
import dev.industriallab.gateway.opcua.ValueConverter.UnsupportedValueException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.stream.Stream;
import org.eclipse.milo.opcua.stack.core.types.builtin.ByteString;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.DateTime;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.QualifiedName;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

class ValueConverterTest {

  private static final Instant NOW = Instant.parse("2026-05-06T07:08:09Z");
  private static final Instant SOURCE = Instant.parse("2026-01-01T00:00:00.123Z");
  private static final Instant SERVER = Instant.parse("2026-01-01T00:00:01Z");

  private final ValueConverter converter = new ValueConverter(Clock.fixed(NOW, ZoneOffset.UTC));

  static Stream<Arguments> values() {
    return Stream.of(
        Arguments.of(1.5, "1.5"),
        Arguments.of(1.1f, "1.1"),
        Arguments.of(true, "true"),
        Arguments.of((short) -3, "-3"),
        Arguments.of(uint(4_000_000_000L), "4000000000"),
        Arguments.of(ulong("18446744073709551615"), "18446744073709551615"),
        Arguments.of("text \"quoted\"", "\"text \\\"quoted\\\"\""),
        Arguments.of(new DateTime(SOURCE), "\"2026-01-01T00:00:00.123Z\""),
        Arguments.of(LocalizedText.english("hi"), "\"hi\""),
        Arguments.of(ByteString.of(new byte[] {1, 2}), "\"AQI=\""),
        Arguments.of(new Double[] {1.0, 2.0}, "[1.0,2.0]"),
        Arguments.of(null, "null"));
  }

  @ParameterizedTest
  @MethodSource("values")
  void valuesHaveANaturalFormInJson(Object value, String json) throws Exception {
    var sample =
        converter.convert(
            new DataValue(new Variant(value), StatusCode.GOOD, new DateTime(SOURCE)));
    assertThat(JsonMapper.builder().build().writeValueAsString(sample.value())).isEqualTo(json);
    assertThat(sample.quality()).isEqualTo(Quality.GOOD);
    assertThat(sample.sourceTimestamp()).isEqualTo(SOURCE);
  }

  @Test
  void valuesWithoutAFormInJsonAreRejected() {
    for (Object value : Arrays.asList(Double.NaN, Float.POSITIVE_INFINITY, new QualifiedName(1, "x"))) {
      assertThatThrownBy(() -> converter.convert(DataValue.valueOnly(new Variant(value))))
          .isInstanceOf(UnsupportedValueException.class);
    }
  }

  @Test
  void withoutASourceTimestampTheNextBestIsUsed() throws Exception {
    var value = new Variant(1);
    assertThat(
            converter
                .convert(new DataValue(value, StatusCode.GOOD, null, new DateTime(SERVER)))
                .sourceTimestamp())
        .isEqualTo(SERVER);
    assertThat(
            converter
                .convert(new DataValue(value, StatusCode.GOOD, DateTime.NULL_VALUE, null))
                .sourceTimestamp())
        .isEqualTo(NOW);
  }
}
