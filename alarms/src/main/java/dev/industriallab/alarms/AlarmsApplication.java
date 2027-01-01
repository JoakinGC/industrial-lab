package dev.industriallab.alarms;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AlarmsApplication {

  public static void main(String[] args) {
    SpringApplication.run(AlarmsApplication.class, args);
  }
}
