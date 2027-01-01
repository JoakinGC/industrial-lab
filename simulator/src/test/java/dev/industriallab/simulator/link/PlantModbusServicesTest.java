package dev.industriallab.simulator.link;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PlantModbusServicesTest {

  @ParameterizedTest
  @CsvSource({"50.126, 100, 5013", "0, 100, 0", "-3, 100, 0", "655.35, 100, 65535", "1e9, 10, 65535"})
  void scalesAndClampsToARegister(double value, int scale, int register) {
    assertThat(PlantModbusServices.toRegister(value, scale)).isEqualTo(register);
  }
}
