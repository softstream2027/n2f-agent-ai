package com.softstream.n2f.receipt;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class ReceiptExtractorParsingTest {

  @Test
  void parsesAmountsInCommonFormats() {
    assertThat(ReceiptExtractor.parseAmount("12,50 €")).isEqualByComparingTo(new BigDecimal("12.50"));
    assertThat(ReceiptExtractor.parseAmount("1 234,56")).isEqualByComparingTo(new BigDecimal("1234.56"));
    assertThat(ReceiptExtractor.parseAmount("1.234,56")).isEqualByComparingTo(new BigDecimal("1234.56"));
    assertThat(ReceiptExtractor.parseAmount("1,234.56")).isEqualByComparingTo(new BigDecimal("1234.56"));
    assertThat(ReceiptExtractor.parseAmount("12.5")).isEqualByComparingTo(new BigDecimal("12.5"));
    assertThat(ReceiptExtractor.parseAmount("TND 12,500")).isEqualByComparingTo(new BigDecimal("12.500"));
    assertThat(ReceiptExtractor.parseAmount("abc")).isNull();
    assertThat(ReceiptExtractor.parseAmount(null)).isNull();
  }

  @Test
  void parsesDates() {
    assertThat(ReceiptExtractor.parseDate("2026-12-01")).isEqualTo(LocalDate.of(2026, 12, 1));
    assertThat(ReceiptExtractor.parseDate("01/12/2026")).isEqualTo(LocalDate.of(2026, 12, 1));
    assertThat(ReceiptExtractor.parseDate("hier")).isNull();
    assertThat(ReceiptExtractor.parseDate(" ")).isNull();
  }

  @Test
  void cleanNeutralisesMarkupAndControlChars() {
    assertThat(ReceiptExtractor.clean("<script>alert(1)</script>\nCafé")).doesNotContain("<").doesNotContain(">").doesNotContain("\n");
    assertThat(ReceiptExtractor.clean(null)).isNull();
  }
}
