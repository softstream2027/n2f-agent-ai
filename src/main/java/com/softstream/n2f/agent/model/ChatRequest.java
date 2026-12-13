package com.softstream.n2f.agent.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChatRequest(
    @NotBlank @Size(max = 4000) String message,
    @Size(max = 100) String conversationId,
    @Size(max = 30) String provider) {}
