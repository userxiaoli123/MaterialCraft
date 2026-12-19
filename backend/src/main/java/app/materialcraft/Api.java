package app.materialcraft;

import static app.materialcraft.Models.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.springframework.core.io.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartHttpServletRequest;

@RestController
@RequestMapping("/api/v1")
class Api {
  private final Store db;
  private final Identity identity;
  private final Tasks tasks;
  private final Media media;

  Api(Store db, Identity identity, Tasks tasks, Media media) {
    this.db = db;
    this.identity = identity;
    this.tasks = tasks;
    this.media = media;
  }

  @GetMapping("/categories")
  Object categories() {
    return Map.of("items", db.categories());
  }

  @GetMapping("/templates")
  Object templates(@RequestParam(required = false) String categoryId) {
    return Map.of("items", db.templates(categoryId));
  }

  @GetMapping("/templates/{id}")
  Template template(@PathVariable String id) {
    return media.template(id);
  }

  @GetMapping(value = "/covers/{id}", produces = "image/jpeg")
  Resource cover(@PathVariable String id) {
    return media.bundled(template(id).coverKey());
  }

  @PostMapping(value = "/assets", consumes = "multipart/form-data")
  @ResponseStatus(HttpStatus.CREATED)
  Asset upload(MultipartHttpServletRequest req) {
    String owner = identity.owner(req);
    if (req.getMultiFileMap().size() != 1
        || req.getFiles("file").size() != 1
        || req.getParameterMap().size() != 1
        || req.getParameterValues("templateId") == null
        || req.getParameterValues("templateId").length != 1) throw Problem.invalid();
    return media.upload(owner, template(req.getParameter("templateId")), req.getFile("file"));
  }

  @PostMapping("/tasks")
  ResponseEntity<Snapshot> submit(HttpServletRequest req, @RequestBody Order order) {
    var response =
        tasks.submit(
            identity.owner(req),
            req.getHeader("Idempotency-Key"),
            order,
            req.getHeader("X-Demo-Fail-At"),
            req.getHeader("X-Demo-Step-Ms"));
    return ResponseEntity.status(response.created() ? 202 : 200).body(response.task());
  }

  @GetMapping("/tasks")
  Tasks.Page history(
      HttpServletRequest req,
      @RequestParam(defaultValue = "20") int limit,
      @RequestParam(required = false) String cursor) {
    return tasks.history(identity.owner(req), limit, cursor);
  }

  @GetMapping("/tasks/{id}")
  Snapshot task(HttpServletRequest req, @PathVariable String id) {
    return tasks.owned(identity.owner(req), id).view();
  }

  @GetMapping("/tasks/{id}/events")
  List<Event> timeline(HttpServletRequest req, @PathVariable String id) {
    List<Event> events = db.events(identity.owner(req), id);
    if (events.isEmpty()) throw new Problem(404, "TASK_NOT_FOUND", "任务不存在");
    return events;
  }

  @GetMapping(value = "/tasks/{id}/result", produces = "image/jpeg")
  Resource result(
      HttpServletRequest req,
      HttpServletResponse res,
      @PathVariable String id,
      @RequestParam(defaultValue = "false") boolean download) {
    Task task = tasks.owned(identity.owner(req), id);
    var resource = new FileSystemResource(media.result(task));
    if (download)
      res.setHeader("Content-Disposition", "attachment; filename=material-" + task.id + ".jpg");
    return resource;
  }

  record Selection(List<String> taskIds) {}

  @PostMapping("/tasks/archive")
  void archive(HttpServletRequest req, HttpServletResponse res, @RequestBody Selection selection)
      throws IOException {
    String owner = identity.owner(req);
    List<String> ids = selection.taskIds();
    if (ids == null
        || ids.isEmpty()
        || ids.size() > 20
        || new HashSet<>(ids).size() != ids.size()
        || ids.stream().anyMatch(id -> id == null || !id.matches("[0-9a-f-]{36}")))
      throw new Problem(400, "INVALID_SELECTION", "请选择 1 至 20 个不同的成品");
    List<Task> rows = db.selected(owner, ids);
    if (rows.size() != ids.size()) throw new Problem(404, "TASK_NOT_FOUND", "所选任务不存在");
    Map<String, Path> files = new HashMap<>();
    long size = 0;
    for (Task task : rows) {
      Path file = media.result(task);
      size += Files.size(file);
      if (size > 64L * 1024 * 1024) throw new Problem(413, "ARCHIVE_LIMIT", "请分批下载，单批最多 64 MiB");
      files.put(task.id, file);
    }
    // Authorize the entire selection before committing any response bytes.
    res.setContentType("application/zip");
    res.setHeader("Content-Disposition", "attachment; filename=MaterialCraft.zip");
    try (var zip = new ZipOutputStream(res.getOutputStream())) {
      zip.setLevel(Deflater.NO_COMPRESSION);
      for (String id : ids) {
        zip.putNextEntry(new ZipEntry("material-" + id + ".jpg"));
        Files.copy(files.get(id), zip);
        zip.closeEntry();
      }
    }
  }
}
