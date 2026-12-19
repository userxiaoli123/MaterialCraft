package app.materialcraft;

import static app.materialcraft.Models.*;

import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
class Media {
  private final Path root;
  private final Store db;
  private final Semaphore decoders = new Semaphore(2);
  private static final Logger log = LoggerFactory.getLogger(Media.class);

  Media(@Value("${STORAGE_ROOT:/data/materialcraft}") String dir, Store db) throws IOException {
    root = Files.createDirectories(Path.of(dir)).toRealPath();
    this.db = db;
  }

  boolean writable() {
    return Files.isWritable(root) && root.toFile().getUsableSpace() > 16L * 1024 * 1024;
  }

  Template template(String id) {
    Template t = db.template(id);
    if (t == null) throw new Problem(404, "TEMPLATE_NOT_FOUND", "找不到这个模板");
    return t;
  }

  ClassPathResource bundled(String key) {
    return new ClassPathResource("demo/" + key);
  }

  private Path path(String key) throws IOException {
    Path p = root.resolve(key).normalize();
    if (!p.startsWith(root)) throw new IOException("Invalid key");
    for (Path part = p; !part.equals(root); part = part.getParent())
      if (Files.isSymbolicLink(part)) throw new IOException("Invalid link");
    return p;
  }

  // Never expose a partially written file, even when an upload is cancelled.
  private void publish(String key, byte[] data) throws IOException {
    if (!writable() || data.length == 0) throw new IOException("Volume unavailable");
    Path target = path(key);
    Files.createDirectories(target.getParent());
    Path temp = Files.createTempFile(root, "pending-", ".tmp");
    try {
      Files.write(temp, data);
      Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
    } finally {
      Files.deleteIfExists(temp);
    }
  }

  Asset upload(String owner, Template t, MultipartFile file) {
    if (file.isEmpty()) throw invalidImage();
    if (file.getSize() > t.maxFileSizeBytes()) throw new Problem(413, "FILE_TOO_LARGE", "图片超过大小限制");
    if (!decoders.tryAcquire()) throw new Problem(429, "RATE_LIMITED", "图片处理中，请稍后再试");
    try {
      byte[] data = file.getBytes();
      String mime = validate(data, file.getContentType(), t);
      String id = id();
      String key = "uploads/" + owner + "/" + id + (mime.equals("image/png") ? ".png" : ".jpg");
      publish(key, data);
      Asset asset = new Asset(id, owner, t.id(), key, mime, data.length);
      // On an ambiguous DB outcome leave the file for startup reconciliation.
      db.saveAsset(asset);
      return asset;
    } catch (IOException e) {
      throw new Problem(503, "STORAGE_UNAVAILABLE", "暂时无法保存图片");
    } finally {
      decoders.release();
    }
  }

  private Problem invalidImage() {
    return new Problem(400, "INVALID_IMAGE", "图片为空或已损坏");
  }

  private String validate(byte[] data, String declared, Template t) {
    try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
      var readers = ImageIO.getImageReaders(in);
      if (!readers.hasNext()) throw invalidImage();
      var reader = readers.next();
      try {
        String type = "image/" + reader.getFormatName().toLowerCase(Locale.ROOT);
        if (!type.equals(declared) || !t.acceptedMimeTypes().contains(type))
          throw new Problem(415, "UNSUPPORTED_TYPE", "图片格式与模板要求不符");
        reader.setInput(in, true, true);
        int width = reader.getWidth(0), height = reader.getHeight(0);
        if (width < 1
            || height < 1
            || Math.max(width, height) > t.maxImageSide()
            || (long) width * height > t.maxImagePixels())
          throw new Problem(400, "INVALID_IMAGE_DIMENSIONS", "单边最多 8192 像素，总像素不超过 2400 万");
        reader.addIIOReadWarningListener(
            (source, warning) -> {
              throw invalidImage();
            });
        reader.read(0).flush();
        return type;
      } finally {
        reader.dispose();
      }
    } catch (IOException | IllegalArgumentException e) {
      throw invalidImage();
    }
  }

  void check(String owner, Template template, List<String> ids, boolean checkFiles) {
    if (ids == null
        || ids.size() != template.requiredImageCount()
        || new HashSet<>(ids).size() != ids.size())
      throw new Problem(400, "INVALID_IMAGE_COUNT", "请按要求上传不同的图片");
    for (int i = 0; i < ids.size(); i++) {
      Asset a = db.asset(owner, ids.get(i));
      if (a == null
          || !a.templateId().equals(template.id())
          || !template.acceptedMimeTypes().contains(a.mimeType())
          || a.sizeBytes() > template.maxFileSizeBytes()
          || (checkFiles && !readable(a)))
        throw new Problem(
            422, "ASSET_INVALID", "第 " + (i + 1) + " 张素材不可用，请重新上传", "assetIds[" + i + "]");
    }
  }

  private boolean readable(Asset a) {
    try {
      Path file = path(a.storageKey());
      return Files.isReadable(file) && Files.size(file) == a.sizeBytes();
    } catch (IOException e) {
      return false;
    }
  }

  java.awt.image.BufferedImage prepare(String owner, String id) throws IOException {
    Asset a = db.asset(owner, id);
    if (a == null || !readable(a)) throw invalidImage();
    try (var stream = Files.newInputStream(path(a.storageKey()));
        var in = new MemoryCacheImageInputStream(stream)) {
      var readers = ImageIO.getImageReaders(in);
      if (!readers.hasNext()) throw invalidImage();
      var reader = readers.next();
      try {
        reader.setInput(in, true, true);
        int w = reader.getWidth(0), h = reader.getHeight(0);
        if (Math.max(w, h) > 8192 || (long) w * h > 24_000_000) throw invalidImage();
        var params = reader.getDefaultReadParam();
        int scale = Math.max(1, Math.max(w, h) / 1600);
        params.setSourceSubsampling(scale, scale, 0, 0);
        return reader.read(0, params);
      } finally {
        reader.dispose();
      }
    }
  }

  byte[] sample(String templateId) throws IOException {
    try (var stream = bundled(template(templateId).sampleKey()).getInputStream()) {
      return stream.readAllBytes();
    }
  }

  String finish(Task t, byte[] sample) throws IOException {
    String key = "results/" + t.userId + "/" + t.id + ".jpg";
    publish(key, sample);
    return key;
  }

  Path result(Task t) {
    if (t.status != Status.SUCCEEDED) throw new Problem(409, "RESULT_NOT_READY", "暂无可用结果");
    try {
      Path file = path(t.resultKey);
      if (Files.isRegularFile(file) && Files.isReadable(file)) return file;
    } catch (IOException ignored) {
    }
    log.warn("Result missing taskId={}", t.id);
    throw new Problem(404, "RESULT_NOT_FOUND", "暂时无法读取结果图片");
  }

  void reconcile() throws IOException {
    Instant cut = Instant.now().minus(Duration.ofDays(1));
    try (var files = Files.walk(root, 3)) {
      for (Path p : files.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).toList()) {
        if (!Files.getLastModifiedTime(p).toInstant().isBefore(cut)) continue;
        String key = root.relativize(p).toString();
        if (key.matches("pending-[0-9]+[.]tmp")
            || (key.matches("uploads/[a-f0-9-]{36}/[a-f0-9-]{36}[.](jpg|png)")
                && db.hasAsset(key) == 0)
            || (key.matches("results/[a-f0-9-]{36}/[a-f0-9-]{36}[.]jpg")
                && db.hasResult(key) == 0)) {
          Files.delete(p);
          log.info("Removed orphan file");
        }
      }
    }
  }
}
