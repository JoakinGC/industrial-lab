package dev.industriallab.alarms.opcua;

import dev.industriallab.alarms.core.Quality;
import dev.industriallab.alarms.core.Sample;
import java.time.Clock;
import java.time.Instant;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.DateTime;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UNumber;

/** From OPC UA values to samples. Only numbers and booleans, which is what rules look at. */
final class ValueConverter {

  /** A value no rule can judge; the tag is reported as unreadable. */
  static final class UnsupportedValueException extends Exception {
    UnsupportedValueException(String message) {
      super(message);
    }
  }

  private final Clock clock;

  ValueConverter(Clock clock) {
    this.clock = clock;
  }

  Sample convert(DataValue data) throws UnsupportedValueException {
    Quality quality = quality(data.statusCode());
    Object value = quality == Quality.BAD ? null : simple(data.value().value());
    return new Sample(value, quality, timestamp(data));
  }

  private static Quality quality(StatusCode status) {
    if (status.isGood()) {
      return Quality.GOOD;
    }
    return status.isUncertain() ? Quality.UNCERTAIN : Quality.BAD;
  }

  /** The time given by the source; if there is none, by the server; or else the current one. */
  private Instant timestamp(DataValue data) {
    if (isSet(data.sourceTime())) {
      return data.sourceTime().getJavaInstant();
    }
    return isSet(data.serverTime()) ? data.serverTime().getJavaInstant() : clock.instant();
  }

  private static boolean isSet(DateTime time) {
    return time != null && time.isValid() && time.isNotNull();
  }

  private static Object simple(Object value) throws UnsupportedValueException {
    if (value instanceof UNumber number) {
      return number.doubleValue();
    }
    if (value instanceof Number number && !Double.isFinite(number.doubleValue())) {
      throw new UnsupportedValueException("The value is " + value + ", which is not a number");
    }
    if (value instanceof Boolean || value instanceof Number) {
      return value;
    }
    throw new UnsupportedValueException(
        value == null
            ? "The server gives no value"
            : "Values of type " + value.getClass().getSimpleName() + " are not supported");
  }
}
