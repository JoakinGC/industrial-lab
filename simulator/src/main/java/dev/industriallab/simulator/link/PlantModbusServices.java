package dev.industriallab.simulator.link;

import com.digitalpetri.modbus.ExceptionCode;
import com.digitalpetri.modbus.exceptions.ModbusResponseException;
import com.digitalpetri.modbus.pdu.ReadCoilsRequest;
import com.digitalpetri.modbus.pdu.ReadCoilsResponse;
import com.digitalpetri.modbus.pdu.ReadDiscreteInputsRequest;
import com.digitalpetri.modbus.pdu.ReadDiscreteInputsResponse;
import com.digitalpetri.modbus.pdu.ReadInputRegistersRequest;
import com.digitalpetri.modbus.pdu.ReadInputRegistersResponse;
import com.digitalpetri.modbus.pdu.WriteMultipleCoilsRequest;
import com.digitalpetri.modbus.pdu.WriteMultipleCoilsResponse;
import com.digitalpetri.modbus.pdu.WriteSingleCoilRequest;
import com.digitalpetri.modbus.pdu.WriteSingleCoilResponse;
import com.digitalpetri.modbus.server.ModbusRequestContext;
import com.digitalpetri.modbus.server.ModbusServices;
import dev.industriallab.simulator.SimulatorException;
import dev.industriallab.simulator.engine.SimulationEngine;
import dev.industriallab.simulator.plant.Quality;
import dev.industriallab.simulator.plant.Tag;
import dev.industriallab.simulator.plant.TagSample;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The plant as Modbus tables. Any unit id is served.
 *
 * <p>Modbus has no notion of quality, so reading a tag with bad quality fails with exception 04
 * (server device failure). Addresses without a tag fail with exception 02.
 */
final class PlantModbusServices implements ModbusServices {

  private static final Map<Tag.ModbusTable, Map<Integer, Tag>> TABLES =
      Arrays.stream(Tag.values())
          .collect(
              Collectors.groupingBy(
                  Tag::modbusTable, Collectors.toMap(Tag::modbusAddress, Function.identity())));

  private final SimulationEngine engine;

  PlantModbusServices(SimulationEngine engine) {
    this.engine = engine;
  }

  @Override
  public ReadCoilsResponse readCoils(
      ModbusRequestContext context, int unitId, ReadCoilsRequest request)
      throws ModbusResponseException {
    int function = request.getFunctionCode();
    ModbusServices.checkBitRange(function, request.address(), request.quantity());
    return new ReadCoilsResponse(
        bits(function, Tag.ModbusTable.COIL, request.address(), request.quantity()));
  }

  @Override
  public ReadDiscreteInputsResponse readDiscreteInputs(
      ModbusRequestContext context, int unitId, ReadDiscreteInputsRequest request)
      throws ModbusResponseException {
    int function = request.getFunctionCode();
    ModbusServices.checkBitRange(function, request.address(), request.quantity());
    return new ReadDiscreteInputsResponse(
        bits(function, Tag.ModbusTable.DISCRETE_INPUT, request.address(), request.quantity()));
  }

  @Override
  public ReadInputRegistersResponse readInputRegisters(
      ModbusRequestContext context, int unitId, ReadInputRegistersRequest request)
      throws ModbusResponseException {
    int function = request.getFunctionCode();
    ModbusServices.checkRegisterRange(function, request.address(), request.quantity());

    List<Tag> tags =
        tags(function, Tag.ModbusTable.INPUT_REGISTER, request.address(), request.quantity());
    List<Object> values = goodValues(function, tags);
    var registers = new byte[2 * tags.size()];
    for (int i = 0; i < tags.size(); i++) {
      int register = toRegister((Double) values.get(i), tags.get(i).modbusScale());
      registers[2 * i] = (byte) (register >> 8);
      registers[2 * i + 1] = (byte) register;
    }
    return new ReadInputRegistersResponse(registers);
  }

  @Override
  public WriteSingleCoilResponse writeSingleCoil(
      ModbusRequestContext context, int unitId, WriteSingleCoilRequest request)
      throws ModbusResponseException {
    int function = request.getFunctionCode();
    Tag tag = tags(function, Tag.ModbusTable.COIL, request.address(), 1).getFirst();
    if (request.value() != 0xFF00 && request.value() != 0) {
      throw new ModbusResponseException(function, ExceptionCode.ILLEGAL_DATA_VALUE.getCode());
    }
    write(function, Map.of(tag, request.value() != 0));
    return new WriteSingleCoilResponse(request.address(), request.value());
  }

  @Override
  public WriteMultipleCoilsResponse writeMultipleCoils(
      ModbusRequestContext context, int unitId, WriteMultipleCoilsRequest request)
      throws ModbusResponseException {
    int function = request.getFunctionCode();
    ModbusServices.checkBitRange(function, request.address(), request.quantity());
    List<Tag> tags =
        tags(function, Tag.ModbusTable.COIL, request.address(), request.quantity());
    if (request.values().length < (tags.size() + 7) / 8) {
      throw new ModbusResponseException(function, ExceptionCode.ILLEGAL_DATA_VALUE.getCode());
    }
    var values = new EnumMap<Tag, Boolean>(Tag.class);
    for (int i = 0; i < tags.size(); i++) {
      values.put(tags.get(i), (request.values()[i / 8] >> (i % 8) & 1) == 1);
    }
    write(function, values);
    return new WriteMultipleCoilsResponse(request.address(), request.quantity());
  }

  private void write(int function, Map<Tag, Boolean> values) throws ModbusResponseException {
    try {
      engine.write(values);
    } catch (SimulatorException e) {
      ExceptionCode code =
          e.reason() == SimulatorException.Reason.CONFLICT
              ? ExceptionCode.SLAVE_DEVICE_BUSY
              : ExceptionCode.ILLEGAL_DATA_VALUE;
      throw new ModbusResponseException(function, code.getCode());
    }
  }

  private byte[] bits(int function, Tag.ModbusTable table, int address, int quantity)
      throws ModbusResponseException {
    List<Object> values = goodValues(function, tags(function, table, address, quantity));
    var bytes = new byte[(quantity + 7) / 8];
    for (int i = 0; i < quantity; i++) {
      if ((Boolean) values.get(i)) {
        bytes[i / 8] |= (byte) (1 << (i % 8));
      }
    }
    return bytes;
  }

  private static List<Tag> tags(int function, Tag.ModbusTable table, int address, int quantity)
      throws ModbusResponseException {
    var tags = new ArrayList<Tag>();
    for (int i = 0; i < quantity; i++) {
      Tag tag = TABLES.get(table).get(address + i);
      if (tag == null) {
        throw new ModbusResponseException(function, ExceptionCode.ILLEGAL_DATA_ADDRESS.getCode());
      }
      tags.add(tag);
    }
    return tags;
  }

  /** Values of one single snapshot, so that a block read is consistent. */
  private List<Object> goodValues(int function, List<Tag> tags) throws ModbusResponseException {
    Map<Tag, TagSample> observed = engine.snapshot().observed();
    var values = new ArrayList<Object>();
    for (Tag tag : tags) {
      TagSample sample = observed.get(tag);
      if (sample.quality() != Quality.GOOD) {
        throw new ModbusResponseException(function, ExceptionCode.SLAVE_DEVICE_FAILURE.getCode());
      }
      values.add(sample.value());
    }
    return values;
  }

  /** Unsigned 16-bit register; values that do not fit are clamped to its limits. */
  static int toRegister(double value, int scale) {
    return (int) Math.clamp(Math.round(value * scale), 0, 0xFFFF);
  }
}
