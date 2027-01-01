package dev.industriallab.simulator.fault;

public enum FaultType {
  /** Time stamps go on, the value does not change. */
  SENSOR_FREEZE,
  /** Gaussian noise added to a numeric value. */
  SENSOR_NOISE,
  /** No value and bad quality. */
  BAD_QUALITY,
  /** The value, with its original time stamp, arrives late. */
  DELAY,
  /** Connections of the industrial protocols are closed and refused. */
  CONNECTION_DROP,
  /** The pump does not run even if commanded. The only fault that changes the physical plant. */
  PUMP_TRIP,
  /** Fast oscillation across an alarm threshold. */
  ALARM_FLOOD
}
