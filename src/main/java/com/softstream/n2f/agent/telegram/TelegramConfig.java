package com.softstream.n2f.agent.telegram;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@TelegramEnabled
@EnableConfigurationProperties(TelegramProperties.class)
public class TelegramConfig {}
