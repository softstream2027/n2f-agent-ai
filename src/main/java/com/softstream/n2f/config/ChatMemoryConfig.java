package com.softstream.n2f.config;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ChatMemoryConfig {

  /**
   * Fenêtre glissante des N derniers messages. Stockage en mémoire pour le socle :
   * remplacer par JdbcChatMemoryRepository (PostgreSQL) pour survivre aux redémarrages.
   */
  @Bean
  ChatMemory chatMemory(@Value("${agent.memory.max-messages:20}") int maxMessages) {
    return MessageWindowChatMemory.builder()
        .chatMemoryRepository(new InMemoryChatMemoryRepository())
        .maxMessages(maxMessages)
        .build();
  }
}
