package dev.industriallab.gateway.opcua;

import dev.industriallab.gateway.core.Quality;
import dev.industriallab.gateway.core.Sample;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.UUID;
import org.eclipse.milo.opcua.stack.core.types.builtin.ByteString;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.DateTime;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.ULong;
import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UNumber;

/** From OPC UA values to samples whose value has a natural form in JSON. */
final class ValueConverter {

  /** A value with no JSON form; the tag is reported as unreadable. */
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
    Object value = quality == Quality.BAD ? null : json(data.value().value());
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

  private static Object json(Object value) throws UnsupportedValueException {
    if (value instanceof Double d && !Double.isFinite(d)
        || value instanceof Float f && !Float.isFinite(f)) {
      throw new UnsupportedValueException("The value is " + value + ", which JSON cannot hold");
    }
    if (value instanceof ULong number) {
      return new BigDecimal(number.toString()).toBigInteger();
    }
    if (value instanceof UNumber number) {
      return number.longValue();
    }
    if (value == null
        || value instanceof Boolean
        || value instanceof Number
        || value instanceof String) {
      return value;
    }
    if (value instanceof DateTime time) {
      return time.getJavaInstant().toString();
    }
    if (value instanceof LocalizedText text) {
      return text.text();
    }
    if (value instanceof ByteString bytes) {
      return bytes.isNull() ? null : Base64.getEncoder().encodeToString(bytes.bytesOrEmpty());
    }
    if (value instanceof UUID id) {
      return id.toString();
    }
    if (value.getClass().isArray()) {
      var list = new ArrayList<Object>();
      for (int i = 0; i < Array.getLength(value); i++) {
        list.add(json(Array.get(value, i)));
      }
      return list;
    }
    throw new UnsupportedValueException(
        "Values of type " + value.getClass().getSimpleName() + " are not supported");
  }
}
