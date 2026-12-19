package com.softstream.n2f.agent.telegram;

import com.softstream.n2f.agent.ai.ChatClients;
import com.softstream.n2f.agent.service.AssistantService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

/**
 * Agent du bot Telegram. Differences voulues avec {@link AssistantService} : aucun outil MCP generique (ils
 * permettraient de lire les notes d'un autre employe) ; seulement la recherche documentaire (PolicyTools, deja par
 * defaut dans le client) et {@link EmployeeExpenseTools}, lies a l'employe par le ToolContext.
 */
@Service
@TelegramEnabled
public class TelegramAssistantService {

  private static final Logger LOG = LoggerFactory.getLogger(TelegramAssistantService.class);
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE dd/MM/yyyy", Locale.FRENCH);

  private final ChatClients clients;
  private final ChatMemory chatMemory;
  private final EmployeeExpenseTools tools;
  private final String systemPrompt;

  public TelegramAssistantService(
      ChatClients clients,
      ChatMemory chatMemory,
      EmployeeExpenseTools tools,
      @Value("classpath:prompts/telegram-system.txt") Resource prompt)
      throws IOException {
    this.clients = clients;
    this.chatMemory = chatMemory;
    this.tools = tools;
    this.systemPrompt = prompt.getContentAsString(StandardCharsets.UTF_8);
  }

  public String reply(long employeeId, long telegramUserId, long chatId, String message) {
    String provider = clients.resolve(null);
    try {
      String answer =
          clients
              .assistant(provider)
              .prompt()
              .system(systemPrompt + "\n\nDate du jour : " + LocalDate.now().format(DATE) + " (JJ/MM/AAAA).")
              .user(u -> u.text("{question}").param("question", message))
              .tools(tools)
              .toolContext(
                  Map.<String, Object>of(
                      EmployeeExpenseTools.EMPLOYEE_ID, employeeId, EmployeeExpenseTools.CHAT_ID, chatId))
              .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, memoryId(telegramUserId, employeeId)))
              .call()
              .content();
      return answer == null || answer.isBlank() ? AssistantService.UNAVAILABLE : answer.trim();
    } catch (RuntimeException e) {
      LOG.error("Echec de l'agent Telegram (provider={})", provider, e);
      return AssistantService.UNAVAILABLE;
    }
  }

  public void reset(long telegramUserId, long employeeId) {
    chatMemory.clear(memoryId(telegramUserId, employeeId));
  }

  /** L'employe fait partie de la cle : si un compte Telegram est reassocie, l'historique de l'ancien employe disparait. */
  private static String memoryId(long telegramUserId, long employeeId) {
    return "tg-" + telegramUserId + "-" + employeeId;
  }
}
