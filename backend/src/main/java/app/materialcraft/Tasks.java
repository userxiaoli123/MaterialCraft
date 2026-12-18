package app.materialcraft;

import static app.materialcraft.Models.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class Tasks {
  private final Store db;
  private final Media media;
  private final TransactionTemplate admission;
  private final Worker worker;
  private static final Logger log = LoggerFactory.getLogger(Tasks.class);

  @Value("${ACTIVE_LIMIT_PER_USER:8}")
  int perUser;

  @Value("${ACTIVE_LIMIT_GLOBAL:64}")
  int global;

  @Value("${DEMO_ENABLED:false}")
  boolean demo;

  @Value("${DEMO_STEP_MS:3000}")
  int delay;

  Tasks(Store db, Media media, PlatformTransactionManager tx, Worker worker) {
    this.db = db;
    this.media = media;
    this.worker = worker;
    admission = new TransactionTemplate(tx);
    admission.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    admission.setTimeout(6);
  }

  record Accepted(boolean created, Snapshot task) {}

  private Accepted replay(Task task, byte[] digest) {
    if (task == null || !Arrays.equals(task.requestHash, digest))
      throw new Problem(409, "IDEMPOTENCY_CONFLICT", "原提交与本次内容不一致");
    return new Accepted(false, task.view());
  }

  Accepted submit(String owner, String key, Order order, String fail, String ms) {
    if (key == null
        || !key.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"))
      throw new Problem(400, "INVALID_IDEMPOTENCY_KEY", "提交标识无效");
    if (order.templateId() == null
        || order.assetIds() == null
        || order.assetIds().stream().anyMatch(Objects::isNull)) throw Problem.invalid();
    Task t = new Task();
    t.id = id();
    t.userId = owner;
    t.templateId = order.templateId();
    t.idempotencyKey = key;
    try {
      t.requestHash =
          hash(
              JSON.writeValueAsString(
                  new Object[] {order.templateId(), order.assetIds(), fail, ms}));
    } catch (java.io.IOException e) {
      throw Problem.invalid();
    }
    Task existing = db.byKey(owner, key);
    if (existing != null) return replay(existing, t.requestHash);
    if (!demo && (fail != null || ms != null)) throw new Problem(403, "DEMO_DISABLED", "模拟选项未开启");
    try {
      t.failAt = fail == null ? null : Stage.valueOf(fail);
      if (ms != null && !ms.matches("[0-9]{1,5}")) throw new IllegalArgumentException();
      t.stepMs = ms == null ? delay : Integer.parseInt(ms);
      if (t.stepMs < 0 || t.stepMs > 30000) throw new IllegalArgumentException();
    } catch (IllegalArgumentException e) {
      throw new Problem(400, "INVALID_DEMO_OPTION", "请检查模拟参数");
    }
    media.check(owner, media.template(t.templateId), order.assetIds(), true);
    if (!worker.available() || !media.writable())
      throw new Problem(503, "SERVICE_UNAVAILABLE", "制作服务暂不可用");
    try {
      Accepted accepted =
          admission.execute(
              tx -> {
                db.guard();
                Task match = db.byKey(owner, key);
                if (match != null) return replay(match, t.requestHash);
                Template template = media.template(t.templateId);
                media.check(owner, template, order.assetIds(), false);
                if (db.count(owner) >= perUser) throw new Problem(429, "ACTIVE_LIMIT", "请等待已有任务完成");
                if (db.count(null) >= global) throw new Problem(503, "QUEUE_FULL", "制作队列已满");
                t.templateTitle = template.title();
                db.enqueue(t);
                for (int i = 0; i < order.assetIds().size(); i++)
                  db.attach(t.id, i + 1, order.assetIds().get(i));
                if (db.event(t.id) != 1) throw new IllegalStateException();
                return new Accepted(true, db.get(t.id).view());
              });
      log.info("taskId={} created={}", accepted.task().id(), accepted.created());
      return accepted;
    } catch (DuplicateKeyException e) {
      Task other = db.byKey(owner, key);
      if (other == null) throw e;
      return replay(other, t.requestHash);
    }
  }

  Task owned(String owner, String taskId) {
    Task t = db.owned(owner, taskId);
    if (t == null) throw new Problem(404, "TASK_NOT_FOUND", "任务不存在");
    return t;
  }

  record Page(List<Snapshot> items, String nextCursor, List<Snapshot> activeItems) {}

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Page history(String owner, int limit, String cursor) {
    if (limit < 1 || limit > 50) throw Problem.invalid();
    Instant time = null;
    String last = null;
    if (cursor != null) {
      try {
        String decoded = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
        String[] parts = decoded.split("/", -1);
        if (parts.length != 2) throw new IllegalArgumentException();
        time = Instant.ofEpochMilli(Long.parseLong(parts[0]));
        last = UUID.fromString(parts[1]).toString();
      } catch (IllegalArgumentException e) {
        throw new Problem(400, "INVALID_CURSOR", "请重新加载记录");
      }
    }
    List<Task> items = db.page(owner, time, last, limit + 1);
    String next = null;
    if (items.size() > limit) {
      Task tail = items.get(limit - 1);
      next =
          Base64.getUrlEncoder()
              .withoutPadding()
              .encodeToString(
                  (tail.createdAt.toEpochMilli() + "/" + tail.id).getBytes(StandardCharsets.UTF_8));
    }
    return new Page(
        items.stream().limit(limit).map(Task::view).toList(),
        next,
        cursor == null ? db.active(owner).stream().map(Task::view).toList() : null);
  }
}
