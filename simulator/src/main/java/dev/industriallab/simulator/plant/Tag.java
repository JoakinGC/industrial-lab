package dev.industriallab.simulator.plant;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Every tag of the plant, with its identity on each protocol. */
public enum Tag {
  TANK_LEVEL("Tank.Level", "%", ModbusTable.INPUT_REGISTER, 0, 100, 90.0),
  TANK_TEMPERATURE("Tank.Temperature", "°C", ModbusTable.INPUT_REGISTER, 1, 100, 30.0),
  INFLOW("Inflow", "m3/h", ModbusTable.INPUT_REGISTER, 2, 10, 100.0),
  OUTFLOW("Outflow", "m3/h", ModbusTable.INPUT_REGISTER, 3, 10, 150.0),
  PRESSURE("Pressure", "bar", ModbusTable.INPUT_REGISTER, 4, 100, 4.0),
  PUMP1_RUNNING("Pump1.Running", false, ModbusTable.DISCRETE_INPUT, 0),
  PUMP2_RUNNING("Pump2.Running", false, ModbusTable.DISCRETE_INPUT, 1),
  PUMP1_COMMAND("Pump1.Command", true, ModbusTable.COIL, 0),
  PUMP2_COMMAND("Pump2.Command", true, ModbusTable.COIL, 1),
  PUMP1_CURRENT("Pump1.Current", "A", ModbusTable.INPUT_REGISTER, 5, 100, 12.0),
  PUMP2_CURRENT("Pump2.Current", "A", ModbusTable.INPUT_REGISTER, 6, 100, 12.0),
  AUTO_MODE("AutoMode", true, ModbusTable.COIL, 2);

  public enum Type {
    DOUBLE("Double"),
    BOOLEAN("Boolean");

    private final String label;

    Type(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }

    /** Whether {@code value} is a (non-null) value of this type. */
    public boolean accepts(Object value) {
      return this == DOUBLE
          ? value instanceof Double d && Double.isFinite(d)
          : value instanceof Boolean;
    }
  }

  public enum ModbusTable {
    COIL,
    DISCRETE_INPUT,
    INPUT_REGISTER
  }

  /** Name of the plant and prefix of every tag id. */
  public static final String PLANT = "PumpStation1";

  private static final Map<String, Tag> BY_ID =
      Arrays.stream(values()).collect(Collectors.toUnmodifiableMap(Tag::id, Function.identity()));

  private final String path;
  private final Type type;
  private final String unit;
  private final boolean writable;
  private final ModbusTable modbusTable;
  private final int modbusAddress;
  private final int modbusScale;
  private final double alarmThreshold;

  Tag(String path, String unit, ModbusTable table, int address, int scale, double threshold) {
    this(path, Type.DOUBLE, unit, false, table, address, scale, threshold);
  }

  Tag(String path, boolean writable, ModbusTable table, int address) {
    this(path, Type.BOOLEAN, null, writable, table, address, 1, Double.NaN);
  }

  Tag(
      String path,
      Type type,
      String unit,
      boolean writable,
      ModbusTable modbusTable,
      int modbusAddress,
      int modbusScale,
      double alarmThreshold) {
    this.path = path;
    this.type = type;
    this.unit = unit;
    this.writable = writable;
    this.modbusTable = modbusTable;
    this.modbusAddress = modbusAddress;
    this.modbusScale = modbusScale;
    this.alarmThreshold = alarmThreshold;
  }

  public static Optional<Tag> byId(String id) {
    return Optional.ofNullable(id == null ? null : BY_ID.get(id));
  }

  /** Full identifier, for example {@code PumpStation1.Tank.Level}; also the OPC UA NodeId. */
  public String id() {
    return PLANT + "." + path;
  }

  /** Identifier without the plant prefix, for example {@code Tank.Level}. */
  public String path() {
    return path;
  }

  public Type type() {
    return type;
  }

  /** Engineering unit, or {@code null} for boolean tags. */
  public String unit() {
    return unit;
  }

  public boolean writable() {
    return writable;
  }

  public ModbusTable modbusTable() {
    return modbusTable;
  }

  public int modbusAddress() {
    return modbusAddress;
  }

  /** Factor applied to the value before it is stored in a 16-bit register. */
  public int modbusScale() {
    return modbusScale;
  }

  /**
   * Level a high alarm on this tag would typically be set at: above everything normal operation
   * reaches. Default centre of the ALARM_FLOOD oscillation; {@code NaN} for boolean tags.
   */
  public double alarmThreshold() {
    return alarmThreshold;
  }
}
