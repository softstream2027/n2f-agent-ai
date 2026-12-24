package com.softstream.n2f.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.softstream.n2f.auth.AxelorSession;
import com.softstream.n2f.auth.AxelorSessionService;
import com.softstream.n2f.chat.ChatService;
import com.softstream.n2f.chat.RateLimiter;
import com.softstream.n2f.receipt.ExpenseWriteClient.DraftResult;
import com.softstream.n2f.receipt.ExpenseWriteClient.Product;
import com.softstream.n2f.receipt.ReceiptExtractor.ReceiptForm;
import com.softstream.n2f.receipt.ReceiptService;
import com.softstream.n2f.receipt.ReceiptService.ConfirmRequest;
import com.softstream.n2f.receipt.ReceiptService.ScanResponse;
import com.softstream.n2f.telegram.TelegramLinkService.Link;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Robot Telegram : questions (même agent que le web), photo de justificatif (même analyse que le web, avec confirmation
 * par boutons avant toute écriture dans Axelor). Seuls les chats privés liés à un compte Axelor sont servis.
 */
@Component
@ConditionalOnProperty(name = "telegram.enabled", havingValue = "true")
public class TelegramBot {

  private static final Logger log = LoggerFactory.getLogger(TelegramBot.class);
  private static final long MAX_IMAGE = 4L * 1024 * 1024;
  private static final Duration SCAN_TTL = Duration.ofMinutes(15);

  static final String NOT_LINKED = "Votre compte n'est pas lié à Axelor. Dans Axelor, ouvrez l'assistant et cliquez sur ✈ "
      + "pour obtenir un lien, puis ouvrez-le ici.";
  static final String EXPIRED = "Votre session Axelor a expiré : la liaison avec ce compte est supprimée. Dans Axelor, "
      + "ouvrez l'assistant et cliquez sur ✈ pour la renouveler.";
  static final String HELP = "Je réponds à vos questions sur vos notes de frais (nombre, montant, statut, lignes) et je crée "
      + "une note à partir de la photo d'un justificatif.\nCommandes : /nouveau (nouvelle conversation), "
      + "/deconnexion (délier ce compte), /aide.";

  record TgScan(long chatId, ReceiptForm form, List<Product> products, List<String> warnings, Long productId,
                Instant expiresAt) {
    TgScan withProduct(long id) {
      return new TgScan(chatId, form, products, warnings, id, expiresAt);
    }
  }

  private final TelegramApi api;
  private final TelegramLinkService links;
  private final AxelorSessionService sessions;
  private final ChatService chat;
  private final ReceiptService receipts;

  private final RateLimiter chatLimiter = new RateLimiter(15); // par chat, y compris non lié
  private final Map<String, TgScan> scans = new ConcurrentHashMap<>();
  private final Map<Long, Boolean> seen = Collections.synchronizedMap(new LinkedHashMap<Long, Boolean>(16, 0.75f, false) {
    @Override
    protected boolean removeEldestEntry(Map.Entry<Long, Boolean> eldest) {
      return size() > 500;
    }
  });
  private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

  public TelegramBot(TelegramApi api, TelegramLinkService links, AxelorSessionService sessions,
                     ChatService chat, ReceiptService receipts) {
    this.api = api;
    this.links = links;
    this.sessions = sessions;
    this.chat = chat;
    this.receipts = receipts;
  }

  /** Appelé par le webhook : répond tout de suite à Telegram, traite en arrière-plan (un appel LLM peut durer 30 s). */
  public void submit(JsonNode update) {
    long id = update.path("update_id").asLong(-1);
    if (id >= 0 && seen.put(id, Boolean.TRUE) != null) {
      return; // Telegram renvoie parfois la même mise à jour
    }
    pool.submit(() -> {
      try {
        handle(update);
      } catch (RuntimeException e) {
        log.warn("Mise à jour Telegram non traitée : {}", e.getClass().getSimpleName());
      }
    });
  }

  void handle(JsonNode update) {
    JsonNode cb = update.get("callback_query");
    if (cb != null) {
      onCallback(cb);
      return;
    }
    JsonNode msg = update.get("message");
    if (msg != null) onMessage(msg);
  }

  // ---------------------------------------------------------------- messages

  private void onMessage(JsonNode msg) {
    JsonNode chatNode = msg.path("chat");
    if (!"private".equals(chatNode.path("type").asText())) return; // groupes et canaux ignorés
    long chatId = chatNode.path("id").asLong();

    if (!chatLimiter.tryAcquire(chatId)) {
      api.sendMessage(chatId, "Trop de messages, patientez un instant.", null);
      return;
    }
    String text = msg.path("text").asText("").trim();
    if (text.startsWith("/")) {
      onCommand(chatId, text);
      return;
    }

    Optional<Link> link = activeLink(chatId);
    if (link.isEmpty()) return;
    AxelorSession s = link.get().session();

    if (msg.has("photo")) {
      String fileId = null;
      for (JsonNode p : msg.get("photo")) { // tailles croissantes : on garde la plus grande acceptable
        long size = p.path("file_size").asLong(0);
        if (size == 0 || size <= MAX_IMAGE) fileId = p.path("file_id").asText(null);
      }
      scanFile(chatId, s, fileId);
      return;
    }
    JsonNode doc = msg.get("document");
    if (doc != null) {
      boolean image = doc.path("mime_type").asText("").startsWith("image/");
      long size = doc.path("file_size").asLong(0);
      if (image && size <= MAX_IMAGE) {
        scanFile(chatId, s, doc.path("file_id").asText(null));
      } else {
        api.sendMessage(chatId, "Envoyez le justificatif comme photo (JPEG, PNG ou WebP, 4 Mo maximum).", null);
      }
      return;
    }
    if (text.isEmpty()) {
      api.sendMessage(chatId, "Envoyez une question en texte ou la photo d'un justificatif.", null);
      return;
    }
    try {
      reply(chatId, chat.ask(s, "tg-" + chatId, text));
    } catch (ResponseStatusException e) {
      api.sendMessage(chatId, "❌ " + reason(e), null);
    }
  }

  private void onCommand(long chatId, String text) {
    String[] parts = text.split("\\s+", 2);
    String cmd = parts[0].toLowerCase(Locale.ROOT);
    int at = cmd.indexOf('@');
    if (at > 0) cmd = cmd.substring(0, at);
    String arg = parts.length > 1 ? parts[1].trim() : "";

    switch (cmd) {
      case "/start" -> onStart(chatId, arg);
      case "/aide", "/help" -> api.sendMessage(chatId, HELP, null);
      case "/nouveau" -> links.get(chatId).ifPresentOrElse(
          l -> {
            chat.reset(l.session(), "tg-" + chatId);
            api.sendMessage(chatId, "Nouvelle conversation démarrée.", null);
          },
          () -> api.sendMessage(chatId, NOT_LINKED, null));
      case "/deconnexion", "/logout" -> {
        links.unlink(chatId);
        api.sendMessage(chatId, "Compte Telegram délié. Vous pouvez le relier depuis Axelor (bouton ✈).", null);
      }
      default -> api.sendMessage(chatId, "Commande inconnue. Tapez /aide.", null);
    }
  }

  private void onStart(long chatId, String code) {
    if (!code.isEmpty()) {
      links.redeem(code, chatId).ifPresentOrElse(
          l -> api.sendMessage(chatId, "✅ Compte lié à " + l.session().login()
              + ". Posez une question ou envoyez la photo d'un justificatif. /aide pour l'aide.", null),
          () -> api.sendMessage(chatId, "Code invalide ou expiré. Dans Axelor, ouvrez l'assistant et cliquez sur ✈ "
              + "pour obtenir un nouveau lien.", null));
      return;
    }
    links.get(chatId).ifPresentOrElse(
        l -> api.sendMessage(chatId, "Bonjour " + l.session().login() + " ! " + HELP, null),
        () -> api.sendMessage(chatId, NOT_LINKED, null));
  }

  /** Lien actif ET session Axelor encore vivante ; sinon explique quoi faire et retourne vide. */
  private Optional<Link> activeLink(long chatId) {
    Optional<Link> l = links.get(chatId);
    if (l.isEmpty()) {
      api.sendMessage(chatId, NOT_LINKED, null);
      return Optional.empty();
    }
    if (!sessions.isAlive(l.get().session())) {
      links.unlink(chatId);
      api.sendMessage(chatId, EXPIRED, null);
      return Optional.empty();
    }
    return l;
  }

  // ---------------------------------------------------------------- justificatifs

  private void scanFile(long chatId, AxelorSession s, String fileId) {
    if (fileId == null) {
      api.sendMessage(chatId, "Image trop volumineuse ou illisible (4 Mo maximum).", null);
      return;
    }
    byte[] bytes;
    try {
      bytes = api.downloadFile(fileId, MAX_IMAGE);
    } catch (RuntimeException e) {
      log.warn("Téléchargement Telegram impossible : {}", e.getClass().getSimpleName());
      api.sendMessage(chatId, "❌ Impossible de récupérer l'image. Réessayez.", null);
      return;
    }

    api.sendMessage(chatId, "Analyse du justificatif…", null);
    ScanResponse r;
    try {
      r = receipts.scan(s, bytes);
    } catch (ResponseStatusException e) {
      api.sendMessage(chatId, "❌ " + reason(e), null);
      return;
    } catch (RuntimeException e) {
      log.warn("Analyse Telegram impossible : {}", e.getClass().getSimpleName());
      api.sendMessage(chatId, "❌ L'analyse a échoué. Réessayez dans un instant.", null);
      return;
    }

    ReceiptForm f = r.data();
    if (f == null || f.date() == null || f.totalInclTax() == null) {
      receipts.cancel(s, r.scanId());
      StringBuilder sb = new StringBuilder("Je n'ai pas pu lire la date ou le montant TTC de ce justificatif. "
          + "Envoyez une photo plus nette (à plat, bien éclairée) ou créez la note depuis l'assistant Axelor.");
      for (String w : r.warnings()) sb.append("\n⚠ ").append(w);
      api.sendMessage(chatId, sb.toString(), null);
      return;
    }
    scans.values().removeIf(x -> x.expiresAt().isBefore(Instant.now()));
    TgScan sc = new TgScan(chatId, f, r.products(), r.warnings(), f.productId(), Instant.now().plus(SCAN_TTL));
    scans.put(r.scanId(), sc);
    render(chatId, r.scanId(), sc);
  }

  private void render(long chatId, String scanId, TgScan sc) {
    ReceiptForm f = sc.form();
    String category = sc.productId() == null ? "— à choisir —"
        : sc.products().stream().filter(p -> p.id() == sc.productId()).map(Product::name).findFirst()
            .orElse("#" + sc.productId());

    StringBuilder t = new StringBuilder("🧾 Justificatif analysé\n");
    t.append("Fournisseur : ").append(f.merchant() == null || f.merchant().isBlank() ? "—" : f.merchant()).append('\n');
    t.append("Date : ").append(f.date()).append('\n');
    t.append("Total TTC : ").append(f.totalInclTax().toPlainString())
        .append(f.currency() == null ? "" : " " + f.currency()).append('\n');
    t.append("Dont TVA : ").append(f.taxAmount() == null ? "—" : f.taxAmount().toPlainString()).append('\n');
    t.append("Catégorie : ").append(category).append('\n');
    for (String w : sc.warnings()) t.append("⚠ ").append(w).append('\n');
    t.append(sc.productId() == null ? "\nChoisissez d'abord une catégorie." : "\nCréer la note de frais avec ces informations ?");

    List<List<Map<String, String>>> rows = new ArrayList<>();
    if (sc.productId() != null) rows.add(List.of(button("✅ Créer la note", "ok:" + scanId)));
    if (!sc.products().isEmpty()) rows.add(List.of(button("🏷 Catégorie", "cats:" + scanId)));
    rows.add(List.of(button("❌ Annuler", "no:" + scanId)));
    api.sendMessage(chatId, t.toString(), Map.of("inline_keyboard", rows));
  }

  private void onCallback(JsonNode cb) {
    String cbId = cb.path("id").asText();
    long chatId = cb.path("message").path("chat").path("id").asLong();
    long messageId = cb.path("message").path("message_id").asLong();
    String[] p = cb.path("data").asText("").split(":");
    String action = p[0];
    String scanId = p.length > 1 ? p[1] : "";
    api.answerCallback(cbId, null); // arrête l'indicateur de chargement du bouton

    Optional<Link> link = activeLink(chatId);
    if (link.isEmpty()) return;
    AxelorSession s = link.get().session();

    TgScan sc = scans.get(scanId);
    if (sc == null || sc.chatId() != chatId || sc.expiresAt().isBefore(Instant.now())) {
      api.clearKeyboard(chatId, messageId);
      api.sendMessage(chatId, "Ce justificatif a expiré : renvoyez la photo.", null);
      return;
    }

    switch (action) {
      case "no" -> {
        scans.remove(scanId);
        receipts.cancel(s, scanId);
        api.clearKeyboard(chatId, messageId);
        api.sendMessage(chatId, "Justificatif ignoré.", null);
      }
      case "cats" -> {
        api.clearKeyboard(chatId, messageId);
        List<List<Map<String, String>>> rows = new ArrayList<>();
        sc.products().stream().limit(12)
            .forEach(pr -> rows.add(List.of(button(pr.name(), "cat:" + scanId + ":" + pr.id()))));
        api.sendMessage(chatId, "Choisissez une catégorie :", Map.of("inline_keyboard", rows));
      }
      case "cat" -> {
        api.clearKeyboard(chatId, messageId);
        long pid;
        try {
          pid = Long.parseLong(p.length > 2 ? p[2] : "");
        } catch (NumberFormatException e) {
          return;
        }
        if (sc.products().stream().noneMatch(x -> x.id() == pid)) return;
        TgScan updated = sc.withProduct(pid);
        scans.put(scanId, updated);
        render(chatId, scanId, updated);
      }
      case "ok" -> {
        api.clearKeyboard(chatId, messageId);
        if (sc.productId() == null) {
          render(chatId, scanId, sc);
          return;
        }
        if (!scans.remove(scanId, sc)) return; // double clic : déjà en cours
        ReceiptForm f = sc.form();
        try {
          ConfirmRequest req = new ConfirmRequest(LocalDate.parse(f.date()), f.totalInclTax(), f.taxAmount(),
              sc.productId(), f.merchant(), f.description());
          DraftResult res = receipts.confirm(s, scanId, req);
          reply(chatId, "✅ " + res.message());
        } catch (ResponseStatusException e) {
          scans.put(scanId, sc); // permet de réessayer sans renvoyer la photo
          api.sendMessage(chatId, "❌ " + reason(e), null);
          render(chatId, scanId, sc);
        } catch (RuntimeException e) {
          scans.put(scanId, sc);
          log.warn("Création Telegram impossible : {}", e.getClass().getSimpleName());
          api.sendMessage(chatId, "❌ La création a échoué. Réessayez dans un instant.", null);
          render(chatId, scanId, sc);
        }
      }
      default -> { /* action inconnue : ignorée */ }
    }
  }

  // ---------------------------------------------------------------- utilitaires

  private static Map<String, String> button(String text, String data) {
    return Map.of("text", text, "callback_data", data);
  }

  private static String reason(ResponseStatusException e) {
    return e.getReason() == null || e.getReason().isBlank() ? "Erreur" : e.getReason();
  }

  /** Telegram n'affiche pas le Markdown de l'agent : on retire le gras ; messages limités à 4096 caractères. */
  private void reply(long chatId, String text) {
    String t = text == null || text.isBlank() ? "(réponse vide)" : text.replace("**", "");
    for (int i = 0; i < t.length(); i += 4000) {
      api.sendMessage(chatId, t.substring(i, Math.min(t.length(), i + 4000)), null);
    }
  }
}
