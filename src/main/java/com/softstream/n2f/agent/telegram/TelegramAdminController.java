package com.softstream.n2f.agent.telegram;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Association Telegram ID <-> employe Axelor. Cle admin requise (voir le correctif d'ApiKeyFilter). */
@RestController
@TelegramEnabled
@RequestMapping("/api/v1/telegram/links")
public class TelegramAdminController {

  public record LinkRequest(
      @NotNull Long telegramUserId, @NotNull Long employeeId, @Size(max = 100) String label) {}

  private final TelegramLinkStore links;

  public TelegramAdminController(TelegramLinkStore links) {
    this.links = links;
  }

  @GetMapping
  public List<TelegramLinkStore.Link> list() {
    return links.list();
  }

  @PutMapping
  public ResponseEntity<Void> upsert(@Valid @RequestBody LinkRequest request) {
    links.upsert(request.telegramUserId(), request.employeeId(), request.label());
    return ResponseEntity.noContent().build();
  }

  @DeleteMapping("/{telegramUserId}")
  public ResponseEntity<Void> delete(@PathVariable long telegramUserId) {
    return links.delete(telegramUserId) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
  }
}
