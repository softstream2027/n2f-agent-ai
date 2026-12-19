package com.softstream.n2f.agent.telegram;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/** Active un composant uniquement si agent.telegram.enabled=true (desactive par defaut). */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnProperty(prefix = "agent.telegram", name = "enabled", havingValue = "true")
public @interface TelegramEnabled {}
