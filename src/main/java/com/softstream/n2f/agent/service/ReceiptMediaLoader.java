package com.softstream.n2f.agent.service;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;

/**
 * Prepare un justificatif pour le LLM : le format est deduit des octets (jamais du nom ou du Content-Type declare),
 * les photos sont reduites, les PDF textuels sont lus en texte et les PDF scannes rendus en images.
 */
final class ReceiptMediaLoader {

  static final MimeType WEBP = MimeType.valueOf("image/webp");

  record Image(MimeType mimeType, byte[] data) {}

  record Input(String text, List<Image> images, int pages) {}

  private ReceiptMediaLoader() {}

  static Input load(byte[] data, int maxPages, int pdfTextMinChars, int maxEdge) throws IOException {
    if (isPdf(data)) {
      return loadPdf(data, maxPages, pdfTextMinChars, maxEdge);
    }
    MimeType type = detectImage(data);
    if (type == null) {
      throw new IllegalArgumentException("Format non pris en charge : JPEG, PNG, WEBP ou PDF attendus.");
    }
    return new Input(null, List.of(normalize(data, type, maxEdge)), 1);
  }

  static boolean isPdf(byte[] d) {
    return d.length > 4 && d[0] == '%' && d[1] == 'P' && d[2] == 'D' && d[3] == 'F';
  }

  static MimeType detectImage(byte[] d) {
    if (d.length > 8 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') {
      return MimeTypeUtils.IMAGE_PNG;
    }
    if (d.length > 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) {
      return MimeTypeUtils.IMAGE_JPEG;
    }
    if (d.length > 12 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F'
        && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P') {
      return WEBP;
    }
    return null;
  }

  private static Input loadPdf(byte[] data, int maxPages, int minChars, int maxEdge) throws IOException {
    try (PDDocument doc = Loader.loadPDF(data)) {
      int pages = doc.getNumberOfPages();
      if (pages == 0) {
        throw new IllegalArgumentException("PDF vide.");
      }
      int used = Math.min(pages, maxPages);
      PDFTextStripper stripper = new PDFTextStripper();
      stripper.setStartPage(1);
      stripper.setEndPage(used);
      String text = stripper.getText(doc).strip();
      if (text.length() >= minChars) {
        return new Input(text, List.of(), pages);
      }
      PDFRenderer renderer = new PDFRenderer(doc);
      List<Image> images = new ArrayList<>();
      for (int i = 0; i < used; i++) {
        BufferedImage page = renderer.renderImageWithDPI(i, 150);
        images.add(new Image(MimeTypeUtils.IMAGE_JPEG, encodeJpeg(scale(page, maxEdge))));
      }
      return new Input(null, images, pages);
    }
  }

  private static Image normalize(byte[] data, MimeType type, int maxEdge) throws IOException {
    BufferedImage img = ImageIO.read(new ByteArrayInputStream(data));
    if (img == null) {
      return new Image(type, data); // ex. WEBP sans decodeur : transmis tel quel
    }
    boolean small = Math.max(img.getWidth(), img.getHeight()) <= maxEdge;
    if (small && MimeTypeUtils.IMAGE_JPEG.equals(type)) {
      return new Image(type, data);
    }
    return new Image(MimeTypeUtils.IMAGE_JPEG, encodeJpeg(scale(img, maxEdge)));
  }

  private static BufferedImage scale(BufferedImage src, int maxEdge) {
    double ratio = Math.min(1d, (double) maxEdge / Math.max(src.getWidth(), src.getHeight()));
    int w = Math.max(1, (int) Math.round(src.getWidth() * ratio));
    int h = Math.max(1, (int) Math.round(src.getHeight() * ratio));
    BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = out.createGraphics();
    try {
      g.setColor(Color.WHITE);
      g.fillRect(0, 0, w, h);
      g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
      g.drawImage(src, 0, 0, w, h, null);
    } finally {
      g.dispose();
    }
    return out;
  }

  private static byte[] encodeJpeg(BufferedImage img) throws IOException {
    ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
    try (ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
      ImageWriteParam param = writer.getDefaultWriteParam();
      param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
      param.setCompressionQuality(0.85f);
      writer.setOutput(ios);
      writer.write(null, new IIOImage(img, null, null), param);
      ios.flush();
      return out.toByteArray();
    } finally {
      writer.dispose();
    }
  }
}
