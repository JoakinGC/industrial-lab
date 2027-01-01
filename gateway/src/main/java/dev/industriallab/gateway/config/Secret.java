package dev.industriallab.gateway.config;

/** A text that must never be shown: printing it, alone or inside a record, gives asterisks. */
public record Secret(String value) {

  @Override
  public String toString() {
    return "***";
  }
}
