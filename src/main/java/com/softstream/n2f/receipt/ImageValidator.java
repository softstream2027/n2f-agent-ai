package com.softstream.n2f.receipt;

/** Détection du type réel par signature : on ne se fie jamais au Content-Type annoncé par le client. */
public final class ImageValidator {

  private ImageValidator() {}

  /** Retourne image/jpeg, image/png, image/webp ou application/pdf, ou null si le contenu est refusé. */
  public static String detectMime(byte[] b) {
    if (b == null) return null;
    if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
      return "image/jpeg";
    }
    if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
      return "image/png";
    }
    if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
        && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
      return "image/webp";
    }
    if (b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-') {
      return "application/pdf";
    }
    return null;
  }
}