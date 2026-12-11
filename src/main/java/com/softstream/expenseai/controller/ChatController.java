package com.softstream.expenseai.controller;

import com.softstream.expenseai.service.ExpenseAiService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ChatController {

  public record ChatRequest(String message) {}

  public record ChatResponse(String response) {}

  private final ExpenseAiService service;

  public ChatController(ExpenseAiService service) {
    this.service = service;
  }

  @PostMapping("/chat")
  public ResponseEntity<ChatResponse> chat(@RequestBody ChatRequest request) {
    if (request == null || request.message() == null || request.message().isBlank()) {
      return ResponseEntity.badRequest().body(new ChatResponse("Le champ 'message' est obligatoire."));
    }
    return ResponseEntity.ok(new ChatResponse(service.answer(request.message())));
  }
}
