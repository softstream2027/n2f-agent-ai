package com.softstream.n2f.agent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class N2fAgentApplication {

  public static void main(String[] args) {
    SpringApplication.run(N2fAgentApplication.class, args);
  }
}
