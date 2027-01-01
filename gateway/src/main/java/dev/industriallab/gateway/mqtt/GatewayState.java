package dev.industriallab.gateway.mqtt;

/**
 * What consumers are told in {@code lab/<site>/$status}, retained.
 *
 * @param state ONLINE or OFFLINE.
 * @param opcua UP or DOWN; UNKNOWN while the gateway is offline.
 * @param timestamp when it was sent; null in the Last Will, which is written beforehand.
 */
record GatewayState(String state, String opcua, String timestamp) {

  static final GatewayState WILL = new GatewayState("OFFLINE", "UNKNOWN", null);
}
