package dev.industriallab.alarms.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import tools.jackson.databind.json.JsonMapper;

/** How things are written in the database. */
final class Columns {

  static final JsonMapper JSON = JsonMapper.builder().build();

  private Columns() {}

  static Long millis(Instant instant) {
    return instant == null ? null : instant.toEpochMilli();
  }

  static Instant instant(ResultSet row, String column) throws SQLException {
    long millis = row.getLong(column);
    return row.wasNull() ? null : Instant.ofEpochMilli(millis);
  }

  static String json(Object value) {
    return value == null ? null : JSON.writeValueAsString(value);
  }

  static Object value(ResultSet row, String column) throws SQLException {
    String json = row.getString(column);
    return json == null ? null : JSON.readValue(json, Object.class);
  }
}
