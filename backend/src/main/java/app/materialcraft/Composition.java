package app.materialcraft;

import static app.materialcraft.Models.*;

import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

// Owned by a single task. No intermediate images are published or shared across workers.
final class Composition {
  private static final int WIDTH = 1200, HEIGHT = 1500;
  private List<String> inputs;
  private final List<BufferedImage> photos = new ArrayList<>();
  private Design design;
  private BufferedImage canvas;
  private byte[] jpeg;

  private record Slot(int x, int y, int w, int h, int radius) {}

  private record Design(int paper, int accent, Slot... slots) {}

  void check(Media media, Task task, List<String> ids) {
    media.check(task.userId, media.template(task.templateId), ids, true);
    inputs = ids;
  }

  void prepare(Media media, String owner) throws IOException {
    for (String id : inputs) photos.add(media.prepare(owner, id));
  }

  void layout(String template) throws IOException {
    design =
        switch (template) {
          case "demo-postcard" ->
              new Design(
                  0xfff6e5,
                  0xd05b3f,
                  new Slot(60, 60, 1080, 795, 12),
                  new Slot(60, 885, 1080, 490, 12));
          case "demo-diary" ->
              new Design(
                  0xf5f0e8,
                  0x698873,
                  new Slot(48, 48, 1104, 726, 24),
                  new Slot(48, 798, 540, 582, 24),
                  new Slot(612, 798, 540, 582, 24));
          case "demo-frame" -> new Design(0xffefcf, 0xd39d5e, new Slot(90, 90, 1020, 1260, 120));
          case "demo-poster" -> new Design(0x15151b, 0xff7046, new Slot(0, 0, WIDTH, 1390, 0));
          case "demo-pet" -> new Design(0xe2dbff, 0x6c51b1, new Slot(60, 60, 1080, 1310, 520));
          case "demo-pair" ->
              new Design(
                  0xdcece9,
                  0x2a7869,
                  new Slot(54, 54, 1092, 644, 180),
                  new Slot(54, 728, 1092, 644, 180));
          default -> throw new IOException("Missing template layout");
        };
    if (design.slots.length != photos.size()) throw new IOException("Unexpected slot count");
  }

  void render() {
    canvas = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = canvas.createGraphics();
    try {
      g.setRenderingHint(
          RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      g.setColor(new Color(design.paper));
      g.fillRect(0, 0, WIDTH, HEIGHT);
      for (int i = 0; i < photos.size(); i++) {
        Slot s = design.slots[i];
        BufferedImage source = photos.get(i);
        double scale =
            Math.max((double) s.w / source.getWidth(), (double) s.h / source.getHeight());
        int w = (int) Math.ceil(source.getWidth() * scale);
        int h = (int) Math.ceil(source.getHeight() * scale);
        g.setClip(new RoundRectangle2D.Double(s.x, s.y, s.w, s.h, s.radius, s.radius));
        g.drawImage(source, s.x + (s.w - w) / 2, s.y + (s.h - h) / 2, w, h, null);
      }
      g.setClip(null);
      g.setColor(new Color(design.accent));
      g.fillRoundRect(60, 1438, 945, 4, 4, 4);
      for (int i = 0; i < 3; i++) g.fillOval(1040 + i * 40, 1430, 20, 20);
    } finally {
      g.dispose();
      photos.clear();
    }
  }

  void encode() throws IOException {
    var bytes = new ByteArrayOutputStream();
    if (!ImageIO.write(canvas, "jpeg", bytes)) throw new IOException("JPEG encoder unavailable");
    jpeg = bytes.toByteArray();
    canvas = null;
  }

  void verify() throws IOException {
    BufferedImage image = ImageIO.read(new ByteArrayInputStream(jpeg));
    if (image == null || image.getWidth() != WIDTH || image.getHeight() != HEIGHT)
      throw new IOException("Invalid result");
  }

  byte[] jpeg() {
    return jpeg;
  }
}
