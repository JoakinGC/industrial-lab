package dev.industriallab.alarms.store;

import java.util.List;
import java.util.function.Function;

/**
 * Part of a long list.
 *
 * @param page number of this one, from 0.
 * @param size the most elements a page has.
 * @param total elements in all the pages.
 */
public record Page<T>(List<T> items, int page, int size, long total) {

  public <R> Page<R> map(Function<T, R> change) {
    return new Page<>(items.stream().map(change).toList(), page, size, total);
  }
}
