package com.softstream.n2f.receipt;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Prépare l'image destinée au modèle vision : première page d'un PDF, ou image réduite. */
final class ReceiptImagePreparer {

  /** 3 Mo bruts font environ 4 Mo en base64. */
  private static final int MAX_MODEL_BYTES = 3 * 1024 * 1024;
  private static final int MAX_SIDE = 2000;

  record Prepared(byte[] bytes, String mime, int pages) {}

  private ReceiptImagePreparer() {}

  static Prepared prepare(byte[] file, String mime) {
    try {
      if ("application/pdf".equals(mime)) {
        try (PDDocument doc = Loader.loadPDF(file)) {
          if (doc.getNumberOfPages() == 0) throw unreadable();
          PDRectangle box = doc.getPage(0).getCropBox();
          float scale = Math.min(150f / 72f, MAX_SIDE / Math.max(box.getWidth(), box.getHeight()));
          BufferedImage page = new PDFRenderer(doc).renderImage(0, scale, ImageType.RGB);
          return new Prepared(jpeg(page), "image/jpeg", doc.getNumberOfPages());
        }
      }
      if (file.length <= MAX_MODEL_BYTES) return new Prepared(file, mime, 1);
      return new Prepared(jpeg(readReduced(file)), "image/jpeg", 1);
    } catch (IOException e) {
      throw unreadable();
    }
  }

  /** Décode en sous-échantillonnant, pour ne pas saturer la mémoire avec une très grande image. */
  private static BufferedImage readReduced(byte[] file) throws IOException {
    try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(file))) {
      var readers = ImageIO.getImageReaders(in);
      // Java ne sait pas décoder le WebP sans bibliothèque supplémentaire
      if (!readers.hasNext()) throw unreadable();
      ImageReader reader = readers.next();
      try {
        reader.setInput(in);
        int side = Math.max(reader.getWidth(0), reader.getHeight(0));
        ImageReadParam param = reader.getDefaultReadParam();
        int step = Math.max(1, side / MAX_SIDE);
        param.setSourceSubsampling(step, step, 0, 0);
        return reader.read(0, param);
      } finally {
        reader.dispose();
      }
    }
  }

  private static byte[] jpeg(BufferedImage source) throws IOException {
    double ratio = Math.min(1.0, (double) MAX_SIDE / Math.max(source.getWidth(), source.getHeight()));
    int w = Math.max(1, (int) (source.getWidth() * ratio));
    int h = Math.max(1, (int) (source.getHeight() * ratio));
    BufferedImage target = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = target.createGraphics();
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
    g.drawImage(source, 0, 0, w, h, Color.WHITE, null);
    g.dispose();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageIO.write(target, "jpg", out);
    return out.toByteArray();
  }

  private static ResponseStatusException unreadable() {
    return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Fichier illisible ou protégé");
  }
}
