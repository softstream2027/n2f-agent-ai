package com.softstream.n2f.agent.web;

import com.softstream.n2f.agent.ai.ChatClients;
import com.softstream.n2f.agent.model.ChatRequest;
import com.softstream.n2f.agent.model.ChatResponse;
import com.softstream.n2f.agent.service.AssistantService;
import jakarta.validation.Valid;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/api/v1")
public class ChatController {

  private final AssistantService assistant;
  private final ChatClients clients;

  public ChatController(AssistantService assistant, ChatClients clients) {
    this.assistant = assistant;
    this.clients = clients;
  }

  @PostMapping("/chat")
  public ChatResponse chat(
      @Valid @RequestBody ChatRequest request,
      @RequestHeader(value = "X-User-Id", required = false) String userId) {
    return assistant.chat(request, userId);
  }

  @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public Flux<String> stream(
      @Valid @RequestBody ChatRequest request,
      @RequestHeader(value = "X-User-Id", required = false) String userId) {
    return assistant.stream(request, userId);
  }

  @DeleteMapping("/chat/{conversationId}")
  public ResponseEntity<Void> clear(
      @PathVariable String conversationId, @RequestHeader(value = "X-User-Id", required = false) String userId) {
    assistant.clear(conversationId, userId);
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/providers")
  public Set<String> providers() {
    return clients.providers();
  }
}
