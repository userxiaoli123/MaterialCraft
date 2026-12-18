package app.materialcraft;

import static app.materialcraft.Models.*;

import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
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

  @GetMapping(value = "/tasks/{id}/result", produces = "image/jpeg")
  Resource result(HttpServletRequest req, @PathVariable String id) {
    return new FileSystemResource(media.result(tasks.owned(identity.owner(req), id)));
  }
}
