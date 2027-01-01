package dev.industriallab.simulator.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.digitalpetri.modbus.ExceptionCode;
import com.digitalpetri.modbus.client.ModbusTcpClient;
import com.digitalpetri.modbus.exceptions.ModbusExecutionException;
import com.digitalpetri.modbus.exceptions.ModbusResponseException;
import com.digitalpetri.modbus.pdu.ReadCoilsRequest;
import com.digitalpetri.modbus.pdu.ReadDiscreteInputsRequest;
import com.digitalpetri.modbus.pdu.ReadHoldingRegistersRequest;
import com.digitalpetri.modbus.pdu.ReadInputRegistersRequest;
import com.digitalpetri.modbus.pdu.WriteMultipleCoilsRequest;
import com.digitalpetri.modbus.pdu.WriteSingleCoilRequest;
import com.digitalpetri.modbus.tcp.client.NettyTcpClientTransport;
import dev.industriallab.simulator.plant.Tag;
import java.nio.ByteBuffer;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ModbusIT extends SimulatorIT {

  private static final int UNIT = 1;

  private ModbusTcpClient client;

  @BeforeEach
  void connect() throws Exception {
    client =
        ModbusTcpClient.create(
            NettyTcpClientTransport.create(
                config -> config.setHostname("127.0.0.1").setPort(MODBUS_PORT)));
    client.connect();
  }

  @AfterEach
  void disconnect() throws Exception {
    client.disconnect();
  }

  private int[] inputRegisters(int address, int quantity) throws Exception {
    byte[] bytes =
        client
            .readInputRegisters(UNIT, new ReadInputRegistersRequest(address, quantity))
            .registers();
    var buffer = ByteBuffer.wrap(bytes);
    var registers = new int[quantity];
    for (int i = 0; i < quantity; i++) {
      registers[i] = Short.toUnsignedInt(buffer.getShort());
    }
    return registers;
  }

  private int coils() throws Exception {
    return client.readCoils(UNIT, new ReadCoilsRequest(0, 3)).coils()[0];
  }

  private int discreteInputs() throws Exception {
    return client.readDiscreteInputs(UNIT, new ReadDiscreteInputsRequest(0, 2)).inputs()[0];
  }

  @Test
  void inputRegistersHoldTheScaledValues() throws Exception {
    // Frozen, so that the plant does not move between one protocol and the other.
    addFault("{\"type\":\"SENSOR_FREEZE\",\"target\":\"*\"}");
    int[] registers = inputRegisters(0, 7);
    for (JsonNode tag : http("GET", "/api/state", null).body().path("tags")) {
      Tag known = Tag.byId(tag.path("tag").asString()).orElseThrow();
      if (known.modbusTable() == Tag.ModbusTable.INPUT_REGISTER) {
        assertThat(registers[known.modbusAddress()] / (double) known.modbusScale())
            .as(known.id())
            .isCloseTo(tag.path("value").asDouble(), Offset.offset(0.51 / known.modbusScale()));
      }
    }
  }

  @Test
  void coilsOperateThePlant() throws Exception {
    assertThat(coils()).isEqualTo(0b100);
    client.writeSingleCoil(UNIT, new WriteSingleCoilRequest(2, false));
    client.writeSingleCoil(UNIT, new WriteSingleCoilRequest(1, true));
    assertThat(coils()).isEqualTo(0b010);
    await().until(() -> discreteInputs() == 0b10);

    client.writeMultipleCoils(UNIT, new WriteMultipleCoilsRequest(0, 3, new byte[] {0b101}));
    assertThat(coils()).isEqualTo(0b101);
    await().until(() -> discreteInputs() == 0b01);
  }

  @Test
  void addressesAndFunctionsOutsideTheMapAreRejected() {
    assertModbusError(() -> inputRegisters(6, 2), ExceptionCode.ILLEGAL_DATA_ADDRESS);
    assertModbusError(
        () -> client.writeSingleCoil(UNIT, new WriteSingleCoilRequest(3, true)),
        ExceptionCode.ILLEGAL_DATA_ADDRESS);
    assertModbusError(
        () -> client.readHoldingRegisters(UNIT, new ReadHoldingRegistersRequest(0, 1)),
        ExceptionCode.ILLEGAL_FUNCTION);
  }

  @Test
  void badQualityIsADeviceFailureOfThatRegisterOnly() throws Exception {
    String fault = addFault("{\"type\":\"BAD_QUALITY\",\"target\":\"PumpStation1.Pressure\"}");
    assertModbusError(() -> inputRegisters(4, 1), ExceptionCode.SLAVE_DEVICE_FAILURE);
    assertModbusError(() -> inputRegisters(0, 7), ExceptionCode.SLAVE_DEVICE_FAILURE);
    assertThat(inputRegisters(0, 4)).hasSize(4);

    removeFault(fault);
    assertThat(inputRegisters(0, 7)).hasSize(7);
  }

  @Test
  void aReplayIsServedAndRefusesWrites() throws Exception {
    String recording =
        recordWithFault(
            """
            {"type":"ALARM_FLOOD","target":"PumpStation1.Pressure",
             "parameters":{"threshold":300,"amplitude":0}}""");
    assertThat(inputRegisters(4, 1)[0]).isLessThan(30_000);

    startSlowReplay(recording);
    assertThat(inputRegisters(4, 1)).containsExactly(30_000);
    assertModbusError(
        () -> client.writeSingleCoil(UNIT, new WriteSingleCoilRequest(0, true)),
        ExceptionCode.SLAVE_DEVICE_BUSY);

    stopReplay();
    assertThat(inputRegisters(4, 1)[0]).isLessThan(30_000);
  }

  @Test
  void connectionDropCutsTheClientUntilItExpires() throws Exception {
    addFault("{\"type\":\"CONNECTION_DROP\",\"target\":\"MODBUS\",\"durationSeconds\":1.5}");
    await().until(() -> !client.isConnected());
    assertRefused(MODBUS_PORT);
    assertThatThrownBy(() -> inputRegisters(0, 1)).isInstanceOf(ModbusExecutionException.class);

    await().ignoreExceptions().until(() -> inputRegisters(0, 7).length == 7);
    assertThat(http("GET", "/api/faults", null).body().size()).isZero();
  }

  private static void assertModbusError(ThrowingCallable call, ExceptionCode expected) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            ModbusResponseException.class,
            e -> assertThat(e.getExceptionCode()).isEqualTo(expected.getCode()));
  }
}
