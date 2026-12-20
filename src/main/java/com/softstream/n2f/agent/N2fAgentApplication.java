package com.softstream.n2f.agent;

import com.softstream.n2f.agent.config.AgentProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(AgentProperties.class)
public class N2fAgentApplication {

  public static void main(String[] args) {
    SpringApplication.run(N2fAgentApplication.class, args);
  }
}
