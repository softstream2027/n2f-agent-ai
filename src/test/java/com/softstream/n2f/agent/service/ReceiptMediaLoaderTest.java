package com.softstream.n2f.agent.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.util.MimeTypeUtils;

class ReceiptMediaLoaderTest {

  @Test
  void detectsFormatsFromBytesNotFromNames() throws Exception {
    BufferedImage img = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
    ByteArrayOutputStream png = new ByteArrayOutputStream();
    ImageIO.write(img, "png", png);
    ByteArrayOutputStream jpg = new ByteArrayOutputStream();
    ImageIO.write(img, "jpg", jpg);

    assertEquals(MimeTypeUtils.IMAGE_PNG, ReceiptMediaLoader.detectImage(png.toByteArray()));
    assertEquals(MimeTypeUtils.IMAGE_JPEG, ReceiptMediaLoader.detectImage(jpg.toByteArray()));
    assertTrue(ReceiptMediaLoader.isPdf("%PDF-1.7 ...".getBytes()));
    assertNull(ReceiptMediaLoader.detectImage("MZ executable".getBytes()));
  }

  @Test
  void rejectsUnsupportedContent() {
    assertThrows(
        IllegalArgumentException.class,
        () -> ReceiptMediaLoader.load("not an image".getBytes(), 3, 80, 2000));
  }

  @Test
  void largePhotosAreDownscaled() throws Exception {
    BufferedImage big = new BufferedImage(4000, 3000, BufferedImage.TYPE_INT_RGB);
    ByteArrayOutputStream png = new ByteArrayOutputStream();
    ImageIO.write(big, "png", png);

    var input = ReceiptMediaLoader.load(png.toByteArray(), 3, 80, 2000);
    var out = ImageIO.read(new java.io.ByteArrayInputStream(input.images().get(0).data()));
    assertEquals(2000, out.getWidth());
    assertEquals(1500, out.getHeight());
  }
}
