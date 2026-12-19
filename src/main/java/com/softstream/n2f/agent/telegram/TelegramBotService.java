package com.softstream.n2f.agent.telegram;

import jakarta.annotation.PreDestroy;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Traite les updates Telegram hors du thread HTTP : le webhook repond 200 tout de suite. */
@Service
@TelegramEnabled
public class TelegramBotService {

  private static final Logger LOG = LoggerFactory.getLogger(TelegramBotService.class);
  private static final int MAX_TEXT = 4000;
  private static final String HELP =
      """
      Je suis l'assistant notes de frais. Je peux :
      - lister les types de depense disponibles ;
      - consulter vos notes de frais sur une periode ;
      - vous envoyer le PDF d'une note ou de vos notes d'un mois ;
      - repondre aux questions sur la politique de remboursement.

      Exemples : "Quels types de depense existent ?", "Envoie mes notes de novembre".
      Commandes : /reset efface la conversation, /id affiche votre identifiant Telegram.
      """;

  private final TelegramClient telegram;
  private final TelegramLinkStore links;
  private final TelegramAssistantService assistant;
  private final int maxPerMinute;
  private final Map<Long, Deque<Long>> recent = new ConcurrentHashMap<>();
  private final ThreadPoolExecutor pool =
      new ThreadPoolExecutor(8, 8, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(100));

  public TelegramBotService(
      TelegramClient telegram,
      TelegramLinkStore links,
      TelegramAssistantService assistant,
      TelegramProperties props) {
    this.telegram = telegram;
    this.links = links;
    this.assistant = assistant;
    this.maxPerMinute = props.maxMessagesPerMinute();
    pool.allowCoreThreadTimeOut(true);
  }

  /** false si la file est saturee : le webhook repond alors 503 et Telegram renverra l'update plus tard. */
  public boolean submit(TelegramUpdate update) {
    try {
      pool.execute(() -> process(update));
      return true;
    } catch (RejectedExecutionException e) {
      LOG.warn("File Telegram saturee, update {} refuse", update.updateId());
      return false;
    }
  }

  @PreDestroy
  void shutdown() {
    pool.shutdown();
  }

  private void process(TelegramUpdate update) {
    try {
      handle(update);
    } catch (RuntimeException e) {
      LOG.error("Traitement de l'update Telegram {} echoue", update.updateId(), e);
    }
  }

  private void handle(TelegramUpdate update) {
    TelegramUpdate.Message m = update.message();
    // Messages prives d'un humain uniquement : groupes, canaux et bots sont ignores.
    if (m == null || m.chat() == null || m.from() == null || m.from().isBot() || !"private".equals(m.chat().type())) {
      return;
    }
    if (!links.firstDelivery(update.updateId())) {
      return;
    }
    long chatId = m.chat().id();
    long userId = m.from().id();
    String text = m.text() == null ? "" : m.text().trim();
    if (text.isEmpty()) {
      telegram.sendMessage(chatId, "Je ne traite que les messages texte.");
      return;
    }
    String cmd = command(text);
    if ("/id".equals(cmd)) {
      telegram.sendMessage(chatId, "Votre identifiant Telegram : " + userId);
      return;
    }
    Optional<TelegramLinkStore.Link> link = links.find(userId);
    if (link.isEmpty()) {
      telegram.sendMessage(
          chatId,
          "Votre compte Telegram n'est pas encore associe a un employe. "
              + "Communiquez cet identifiant a votre administrateur : " + userId);
      return;
    }
    if (!allow(userId)) {
      telegram.sendMessage(chatId, "Trop de messages. Veuillez patienter une minute.");
      return;
    }
    long employeeId = link.get().employeeId();
    if (cmd != null) {
      switch (cmd) {
        case "/start", "/help" -> telegram.sendMessage(chatId, HELP);
        case "/reset" -> {
          assistant.reset(userId, employeeId);
          telegram.sendMessage(chatId, "Conversation reinitialisee.");
        }
        default -> telegram.sendMessage(chatId, "Commande inconnue.\n\n" + HELP);
      }
      return;
    }
    if (text.length() > MAX_TEXT) {
      telegram.sendMessage(chatId, "Message trop long (" + MAX_TEXT + " caracteres maximum).");
      return;
    }
    telegram.sendChatAction(chatId, "typing");
    telegram.sendMessage(chatId, assistant.reply(employeeId, userId, chatId, text));
  }

  private static String command(String text) {
    if (!text.startsWith("/")) {
      return null;
    }
    String first = text.split("\\s+", 2)[0];
    int at = first.indexOf('@');
    return (at > 0 ? first.substring(0, at) : first).toLowerCase(Locale.ROOT);
  }

  private boolean allow(long userId) {
    long now = System.currentTimeMillis();
    Deque<Long> times = recent.computeIfAbsent(userId, k -> new ArrayDeque<>());
    synchronized (times) {
      while (!times.isEmpty() && now - times.peekFirst() > 60_000) {
        times.pollFirst();
      }
      if (times.size() >= maxPerMinute) {
        return false;
      }
      times.addLast(now);
      return true;
    }
  }
}
