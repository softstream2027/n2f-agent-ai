package com.softstream.n2f.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.softstream.n2f.auth.AxelorSession;
import com.softstream.n2f.auth.AxelorSessionService;
import com.softstream.n2f.chat.ChatService;
import com.softstream.n2f.receipt.ExpenseWriteClient.DraftResult;
import com.softstream.n2f.receipt.ExpenseWriteClient.Product;
import com.softstream.n2f.receipt.ReceiptExtractor.ReceiptForm;
import com.softstream.n2f.receipt.ReceiptService;
import com.softstream.n2f.receipt.ReceiptService.ConfirmRequest;
import com.softstream.n2f.receipt.ReceiptService.ScanResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TelegramBotTest {

  private static final ObjectMapper M = new ObjectMapper();
  private static final String SCAN_ID = "11111111-2222-3333-4444-555555555555";

  private final AxelorSession session = new AxelorSession(5, "jdoe", "abc", "tok");
  private final TelegramApi api = mock(TelegramApi.class);
  private final AxelorSessionService sessions = mock(AxelorSessionService.class);
  private final ChatService chat = mock(ChatService.class);
  private final ReceiptService receipts = mock(ReceiptService.class);
  private TelegramLinkService links;
  private TelegramBot bot;

  @BeforeEach
  void setUp() {
    when(sessions.isAlive(any())).thenReturn(true);
    links = new TelegramLinkService(sessions, 24);
    bot = new TelegramBot(api, links, sessions, chat, receipts);
  }

  private static JsonNode json(String s) throws Exception {
    return M.readTree(s);
  }

  private static String text(long chatId, String type, String text) {
    return "{\"update_id\":1,\"message\":{\"chat\":{\"id\":" + chatId + ",\"type\":\"" + type + "\"},\"text\":\"" + text + "\"}}";
  }

  private void link(long chatId) {
    links.redeem(links.createCode(session), chatId);
  }

  private ReceiptForm form(Long productId) {
    return new ReceiptForm("Café Central", LocalDate.now().toString(), new BigDecimal("93.85"),
        new BigDecimal("15.64"), "EUR", productId, "déjeuner");
  }

  private String photoUpdate() {
    return "{\"update_id\":2,\"message\":{\"chat\":{\"id\":5,\"type\":\"private\"},\"photo\":["
        + "{\"file_id\":\"S\",\"file_size\":1000},{\"file_id\":\"L\",\"file_size\":50000}]}}";
  }

  private static String callback(String data) {
    return "{\"update_id\":3,\"callback_query\":{\"id\":\"cb1\",\"data\":\"" + data
        + "\",\"message\":{\"message_id\":77,\"chat\":{\"id\":5,\"type\":\"private\"}}}}";
  }

  @Test
  void unlinkedChatIsToldHowToLinkItsAccount() throws Exception {
    bot.handle(json(text(5, "private", "Bonjour")));

    verify(api).sendMessage(eq(5L), contains("pas lié"), isNull());
    verifyNoInteractions(chat);
  }

  @Test
  void startWithAValidCodeLinksTheChat() throws Exception {
    String code = links.createCode(session);

    bot.handle(json(text(5, "private", "/start " + code)));

    verify(api).sendMessage(eq(5L), contains("Compte lié à jdoe"), isNull());
    assertThat(links.get(5)).isPresent();
  }

  @Test
  void startWithAnInvalidCodeIsRejected() throws Exception {
    bot.handle(json(text(5, "private", "/start ZZZZZZZZ")));

    verify(api).sendMessage(eq(5L), contains("invalide ou expiré"), isNull());
    assertThat(links.get(5)).isEmpty();
  }

  @Test
  void groupChatsAreIgnored() throws Exception {
    bot.handle(json(text(-100, "group", "Bonjour")));

    verifyNoInteractions(api, chat);
  }

  @Test
  void aLinkedQuestionGoesToTheAgentAndTheMarkdownBoldIsRemoved() throws Exception {
    link(5);
    when(chat.ask(session, "tg-5", "Combien de notes ?")).thenReturn("Vous avez **3** notes.");

    bot.handle(json(text(5, "private", "Combien de notes ?")));

    verify(api).sendMessage(eq(5L), eq("Vous avez 3 notes."), isNull());
  }

  @Test
  void anExpiredAxelorSessionRemovesTheLinkAndAsksToRelink() throws Exception {
    link(5);
    when(sessions.isAlive(any())).thenReturn(false);

    bot.handle(json(text(5, "private", "Bonjour")));

    verify(api).sendMessage(eq(5L), contains("expiré"), isNull());
    assertThat(links.get(5)).isEmpty();
    verifyNoInteractions(chat);
  }

  @Test
  void logoutUnlinksTheChat() throws Exception {
    link(5);
    bot.handle(json(text(5, "private", "/deconnexion")));

    assertThat(links.get(5)).isEmpty();
    verify(api).sendMessage(eq(5L), contains("délié"), isNull());
  }

  @Test
  void photoIsScannedThenCreatedOnlyAfterTheUserTapsConfirm() throws Exception {
    link(5);
    byte[] image = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1};
    when(api.downloadFile("L", 4L * 1024 * 1024)).thenReturn(image); // la plus grande taille acceptable
    when(receipts.scan(session, image)).thenReturn(new ScanResponse(SCAN_ID, form(12L),
        List.of(new Product(12, "Restaurant")), List.of("Devise détectée : EUR."), 900));

    bot.handle(json(photoUpdate()));

    ArgumentCaptor<String> texts = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object> markups = ArgumentCaptor.forClass(Object.class);
    verify(api, atLeastOnce()).sendMessage(eq(5L), texts.capture(), markups.capture());
    int summary = texts.getAllValues().stream().filter(t -> t.contains("Justificatif analysé")).findFirst()
        .map(texts.getAllValues()::indexOf).orElseThrow();
    assertThat(texts.getAllValues().get(summary)).contains("Café Central").contains("93.85").contains("Restaurant")
        .contains("⚠ Devise détectée");
    assertThat(markups.getAllValues().get(summary).toString()).contains("ok:" + SCAN_ID).contains("no:" + SCAN_ID);
    verify(receipts, never()).confirm(any(), any(), any()); // rien n'est écrit avant la confirmation

    when(receipts.confirm(eq(session), eq(SCAN_ID), any()))
        .thenReturn(new DraftResult(false, 123L, true, null, "Note de frais n°123 créée dans Axelor."));
    bot.handle(json(callback("ok:" + SCAN_ID)));

    ArgumentCaptor<ConfirmRequest> req = ArgumentCaptor.forClass(ConfirmRequest.class);
    verify(receipts).confirm(eq(session), eq(SCAN_ID), req.capture());
    assertThat(req.getValue().productId()).isEqualTo(12L);
    assertThat(req.getValue().totalInclTax()).isEqualByComparingTo("93.85");
    assertThat(req.getValue().date()).isEqualTo(LocalDate.now());
    verify(api).clearKeyboard(5L, 77L);
    verify(api).sendMessage(eq(5L), contains("n°123"), isNull());

    bot.handle(json(callback("ok:" + SCAN_ID)));          // double clic : plus rien à confirmer
    verify(receipts).confirm(any(), any(), any());
  }

  @Test
  void withoutACategoryTheUserMustPickOneBeforeCreating() throws Exception {
    link(5);
    byte[] image = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 2};
    when(api.downloadFile("L", 4L * 1024 * 1024)).thenReturn(image);
    when(receipts.scan(session, image)).thenReturn(new ScanResponse(SCAN_ID, form(null),
        List.of(new Product(12, "Restaurant"), new Product(13, "Carburant")), List.of(), 900));
    bot.handle(json(photoUpdate()));

    ArgumentCaptor<Object> markups = ArgumentCaptor.forClass(Object.class);
    verify(api, atLeastOnce()).sendMessage(eq(5L), any(), markups.capture());
    assertThat(markups.getAllValues().stream().filter(m -> m != null).map(Object::toString).toList())
        .noneMatch(m -> m.contains("ok:" + SCAN_ID));    // pas de bouton « Créer » sans catégorie

    bot.handle(json(callback("cat:" + SCAN_ID + ":13")));

    ArgumentCaptor<Object> after = ArgumentCaptor.forClass(Object.class);
    verify(api, atLeastOnce()).sendMessage(eq(5L), any(), after.capture());
    assertThat(after.getAllValues().stream().filter(m -> m != null).map(Object::toString).toList())
        .anyMatch(m -> m.contains("ok:" + SCAN_ID));     // le bouton apparaît une fois la catégorie choisie
  }

  @Test
  void anUnreadableReceiptIsCancelledWithAClearMessage() throws Exception {
    link(5);
    byte[] image = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 3};
    when(api.downloadFile("L", 4L * 1024 * 1024)).thenReturn(image);
    when(receipts.scan(session, image)).thenReturn(new ScanResponse(SCAN_ID,
        new ReceiptForm(null, null, null, null, null, null, null), List.of(), List.of("Le montant TTC n'a pas pu être lu."), 900));

    bot.handle(json(photoUpdate()));

    verify(receipts).cancel(session, SCAN_ID);
    verify(api).sendMessage(eq(5L), contains("montant TTC"), isNull());
  }

  @Test
  void aCallbackOnAnUnknownScanOnlyAsksToResend() throws Exception {
    link(5);

    bot.handle(json(callback("ok:" + SCAN_ID)));

    verify(api).sendMessage(eq(5L), contains("expiré"), isNull());
    verify(receipts, never()).confirm(any(), any(), any());
  }
}
