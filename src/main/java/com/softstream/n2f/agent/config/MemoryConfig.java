package com.softstream.n2f.agent.config;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Memoire de conversation persistante (JDBC), fenetre glissante par conversation. */
@Configuration
public class MemoryConfig {

  @Bean
  ChatMemory chatMemory(ChatMemoryRepository repository, AgentProperties props) {
    return MessageWindowChatMemory.builder()
        .chatMemoryRepository(repository)
        .maxMessages(props.memory().maxMessages())
        .build();
  }
}
