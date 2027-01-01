package dev.industriallab.alarms.store;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

/** A search with optional filters. Values always travel as parameters. */
final class Query {

  private final String table;
  private final List<String> conditions = new ArrayList<>();
  private final List<Object> parameters = new ArrayList<>();

  Query(String table) {
    this.table = table;
  }

  /**
   * @param condition with one question mark; left out if the value is null.
   */
  Query and(String condition, Object value) {
    if (value != null) {
      conditions.add(condition);
      parameters.add(value);
    }
    return this;
  }

  /** The column is one of the values; any will do if there are none. */
  Query in(String column, Collection<?> values) {
    if (values != null && !values.isEmpty()) {
      conditions.add(column + " IN (" + String.join(", ", values.stream().map(v -> "?").toList()) + ")");
      parameters.addAll(values);
    }
    return this;
  }

  <T> Page<T> page(JdbcClient jdbc, String order, int page, int size, RowMapper<T> mapper) {
    String from =
        " FROM " + table + (conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions));
    long total =
        jdbc.sql("SELECT count(*)" + from).params(parameters).query(Long.class).single();
    var all = new ArrayList<>(parameters);
    all.add(size);
    all.add((long) page * size);
    List<T> items =
        jdbc.sql("SELECT *" + from + " ORDER BY " + order + " LIMIT ? OFFSET ?")
            .params(all)
            .query(mapper)
            .list();
    return new Page<>(items, page, size, total);
  }
}
