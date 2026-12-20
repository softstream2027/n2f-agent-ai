package com.softstream.n2f.receipt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class RawReceiptJsonTest {

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void parsesPlainJson() {
    var r = ReceiptExtractor.parseJson(mapper,
        "{\"merchant\":\"Café\",\"date\":\"2026-12-01\",\"totalInclTax\":\"12,50\",\"taxAmount\":null,"
            + "\"currency\":\"EUR\",\"suggestedProductId\":12,\"description\":\"déjeuner\"}");
    assertThat(r.merchant()).isEqualTo("Café");
    assertThat(r.suggestedProductId()).isEqualTo(12L);
    assertThat(r.taxAmount()).isNull();
  }

  @Test
  void ignoresReasoningBlocksFencesAndSurroundingText() {
    var r = ReceiptExtractor.parseJson(mapper,
        "<think>le total semble être {12}</think>Voici :\n```json\n{\"merchant\":\"Hôtel\",\"totalInclTax\":150.5}\n```\nFin.");
    assertThat(r.merchant()).isEqualTo("Hôtel");
    assertThat(r.totalInclTax()).isEqualTo("150.5"); // nombre JSON coercé en texte
  }

  @Test
  void ignoresUnknownFieldsAndStringProductId() {
    var r = ReceiptExtractor.parseJson(mapper, "{\"merchant\":\"X\",\"suggestedProductId\":\"7\",\"extra\":true}");
    assertThat(r.suggestedProductId()).isEqualTo(7L);
  }

  @Test
  void rejectsResponsesWithoutUsableJson() {
    assertThatThrownBy(() -> ReceiptExtractor.parseJson(mapper, null)).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> ReceiptExtractor.parseJson(mapper, "Désolé, je ne peux pas.")).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> ReceiptExtractor.parseJson(mapper, "{merchant: oups}")).isInstanceOf(IllegalStateException.class);
  }
}
