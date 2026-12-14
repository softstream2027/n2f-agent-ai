package com.softstream.n2f.agent.model;

public record ScanResponse(
    ExpenseDraft draft,
    String provider,
    String filename,
    int pages,
    ExpenseCreation creation) {

  public ScanResponse(ExpenseDraft draft, String provider, String filename, int pages) {
    this(draft, provider, filename, pages, null);
  }
}
