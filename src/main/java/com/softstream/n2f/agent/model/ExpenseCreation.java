package com.softstream.n2f.agent.model;

import java.util.List;

public record ExpenseCreation(
    boolean requested,
    boolean confirmed,
    boolean created,
    Long expenseLineId,
    Long expenseId,
    String status,
    String message,
    List<String> missingParameters) {}
