package app.materialcraft;

import static app.materialcraft.Models.*;
import static app.materialcraft.Models.Status.*;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@Service
class Worker implements ApplicationRunner {
  private final Store db;
  private final Media media;
  private final TransactionTemplate tx;
  private static final Logger log = LoggerFactory.getLogger(Worker.class);
  private final ExecutorService steps =
      Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("craft-step").factory());
  private volatile boolean initialized, blocked, closing;
  private final AtomicBoolean executing = new AtomicBoolean();

  @Value("${craft.scan:true}")
  boolean scan;

  Worker(Store db, Media media, PlatformTransactionManager manager) {
    this.db = db;
    this.media = media;
    this.tx = new TransactionTemplate(manager);
  }

  @Override
  public void run(ApplicationArguments args) throws IOException {
    for (Template t : db.templates(null)) {
      if (!media.bundled(t.coverKey()).exists() || !media.bundled(t.sampleKey()).exists())
        throw new IOException("Missing bundled images for " + t.id());
    }
    for (Task t : db.active(null)) {
      move(t, FAILED, t.stage, null, new Failure("INTERRUPTED", "服务中断，制作未完成"));
      if (blocked) throw new IllegalStateException("Cannot reconcile unfinished tasks");
    }
    media.reconcile();
    initialized = true;
  }

  boolean available() {
    return initialized && !blocked && !closing;
  }

  @Scheduled(fixedDelay = 500)
  void tick() {
    if (!scan || !available()) return;
    Task task = db.first();
    if (task != null) process(task);
  }

  @Scheduled(fixedDelay = 60000)
  void metrics() {
    if (!initialized) return;
    List<Task> active = db.active(null);
    log.info(
        "active={} oldest={} workerReady={} storageWritable={}",
        active.size(),
        active.isEmpty() ? "-" : active.getLast().createdAt,
        available(),
        media.writable());
  }

  void process(Task queued) {
    if (queued.status != QUEUED) return;
    Task task = move(queued, RUNNING, Stage.CHECK, null, null);
    byte[] sample = null;
    while (task != null && task.status == RUNNING) {
      if (closing) return;
      final Task current = task;
      final byte[] input = sample;
      Future<Output> work =
          steps.submit(
              () -> {
                executing.set(true);
                try {
                  return execute(current, input);
                } finally {
                  executing.set(false);
                }
              });
      long started = System.nanoTime();
      Output output;
      try {
        output = work.get(task.stepMs + 10000L, TimeUnit.MILLISECONDS);
      } catch (InterruptedException e) {
        work.cancel(true);
        Thread.currentThread().interrupt();
        return;
      } catch (TimeoutException e) {
        work.cancel(true);
        move(task, FAILED, task.stage, null, new Failure("STEP_TIMEOUT", "处理步骤超时"));
        if (executing.get()) blocked = true;
        return;
      } catch (ExecutionException e) {
        log.warn(
            "taskId={} step={} error={}",
            task.id,
            task.stage,
            e.getCause().getClass().getSimpleName());
        move(task, FAILED, task.stage, null, new Failure("INTERNAL_ERROR", "后台处理异常"));
        return;
      }
      log.info(
          "taskId={} stage={} durationMs={}",
          task.id,
          task.stage,
          (System.nanoTime() - started) / 1000000);
      if (output.failure() != null) {
        move(task, FAILED, task.stage, null, output.failure());
        return;
      }
      sample = output.sample();
      task =
          switch (task.stage) {
            case CHECK -> move(task, RUNNING, Stage.GENERATE, null, null);
            case GENERATE -> move(task, RUNNING, Stage.FINALIZE, null, null);
            case FINALIZE -> move(task, SUCCEEDED, Stage.FINALIZE, output.result(), null);
          };
    }
  }

  record Output(byte[] sample, String result, Failure failure) {
    static Output failed(String code, String message) {
      return new Output(null, null, new Failure(code, message));
    }
  }

  Output execute(Task task, byte[] sample) throws InterruptedException {
    Thread.sleep(task.stepMs);
    if (task.stage == task.failAt) return Output.failed("SIMULATED_FAILURE", "已触发指定阶段的模拟失败");
    try {
      return switch (task.stage) {
        case CHECK -> {
          media.check(task.userId, media.template(task.templateId), db.inputs(task.id), true);
          yield new Output(null, null, null);
        }
        case GENERATE -> new Output(media.sample(task.templateId), null, null);
        case FINALIZE -> new Output(null, media.finish(task, sample), null);
      };
    } catch (Problem e) {
      return Output.failed("INPUT_UNAVAILABLE", "上传素材已不可用");
    } catch (IOException e) {
      return task.stage == Stage.GENERATE
          ? Output.failed("SAMPLE_UNAVAILABLE", "示例图片不可用")
          : Output.failed("RESULT_WRITE_FAILED", "无法保存结果图片");
    }
  }

  // Keep the output of the step while resolving a lost commit acknowledgement.
  // Only the short state/event transaction may be repeated.
  Task move(Task old, Status status, Stage stage, String result, Failure failure) {
    if (old.status == SUCCEEDED || old.status == FAILED) return null;
    boolean allowed =
        switch (status) {
          case QUEUED -> false;
          case RUNNING ->
              stage
                      == (old.status == QUEUED
                          ? Stage.CHECK
                          : old.stage == Stage.CHECK ? Stage.GENERATE : Stage.FINALIZE)
                  && old.stage != Stage.FINALIZE;
          case FAILED ->
              stage == old.stage
                  && failure != null
                  && (old.status == RUNNING || failure.code().equals("INTERRUPTED"));
          case SUCCEEDED ->
              old.status == RUNNING
                  && old.stage == Stage.FINALIZE
                  && stage == old.stage
                  && result != null;
        };
    if (!allowed) throw new IllegalArgumentException("Illegal transition");
    String code = failure == null ? null : failure.code();
    String message = failure == null ? null : failure.message();
    long start = System.nanoTime();
    for (int attempt = 0; !closing; attempt++) {
      try {
        if (attempt > 0) {
          Task actual = db.get(old.id);
          if (actual == null || db.consistent(old.id) != 1) {
            log.error("Inconsistent task event taskId={}", old.id);
            blocked = true;
            return null;
          }
          if (actual.version != old.version) {
            blocked = false;
            return actual.version == old.version + 1
                    && actual.stage == stage
                    && actual.status == status
                    && Objects.equals(actual.resultKey, result)
                    && Objects.equals(actual.failureCode, code)
                ? actual
                : null;
          }
        }
        Task next =
            tx.execute(
                t -> {
                  if (db.transition(old, status, stage, result, code, message) != 1) return null;
                  if (db.event(old.id) != 1) throw new IllegalStateException("Missing event");
                  return db.get(old.id);
                });
        blocked = false;
        if (next != null)
          log.info(
              "taskId={} version={} status={} stage={} error={} writeMs={}",
              old.id,
              next.version,
              status,
              stage,
              code,
              (System.nanoTime() - start) / 1000000);
        return next;
      } catch (RuntimeException e) {
        blocked = true;
        log.error(
            "Cannot confirm taskId={} version={} attempt={} error={}",
            old.id,
            old.version,
            attempt,
            e.getClass().getSimpleName());
        if (attempt >= 4) {
          log.error("Suspending worker after unresolved transaction taskId={}", old.id);
          return null;
        }
        try {
          Thread.sleep(1000);
        } catch (InterruptedException stop) {
          Thread.currentThread().interrupt();
          return null;
        }
      }
    }
    return null;
  }

  @PreDestroy
  void stop() {
    closing = true;
    steps.shutdownNow();
  }
}

@RestController
class Health {
  private final Worker worker;
  private final Media media;
  private final Store db;
  private final RateLimits limits;

  Health(Worker worker, Media media, Store db, RateLimits limits) {
    this.worker = worker;
    this.media = media;
    this.db = db;
    this.limits = limits;
  }

  @GetMapping("/internal/live")
  String live() {
    return "live";
  }

  @GetMapping("/internal/ready")
  ResponseEntity<String> ready() {
    if (worker.available() && media.writable() && limits.available() && !db.categories().isEmpty())
      return ResponseEntity.ok("ready");
    return ResponseEntity.status(503).body("unavailable");
  }
}
