package app.materialcraft;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

final class Models {
  static String id() {
    return UUID.randomUUID().toString();
  }

  static byte[] hash(String text) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  record Person(String id, Instant expiresAt, String username, String displayName, boolean demo) {}

  record Account(
      String userId,
      String username,
      String displayName,
      byte[] salt,
      byte[] passwordHash,
      boolean demo) {}

  record Stats(Instant joinedAt, long total, long succeeded, long failed, long active) {}

  record Category(String id, String name) {}

  record Template(
      String id,
      String categoryId,
      String title,
      String description,
      @JsonIgnore String coverKey,
      @JsonIgnore String sampleKey,
      int requiredImageCount,
      @JsonIgnore String types,
      long maxFileSizeBytes) {
    @JsonProperty
    public String coverUrl() {
      return "/api/v1/covers/" + id;
    }

    @JsonProperty
    public int maxImagePixels() {
      return 24_000_000;
    }

    @JsonProperty
    public int maxImageSide() {
      return 8192;
    }

    @JsonProperty
    public List<String> acceptedMimeTypes() {
      try {
        return List.of(JSON.readValue(types, String[].class));
      } catch (java.io.IOException e) {
        throw new IllegalStateException(e);
      }
    }
  }

  static final JsonMapper JSON = new JsonMapper();

  record Asset(
      String id,
      @JsonIgnore String userId,
      String templateId,
      @JsonIgnore String storageKey,
      String mimeType,
      long sizeBytes) {}

  record Order(String templateId, List<String> assetIds) {}

  record Failure(String code, String message) {}

  enum Status {
    QUEUED,
    RUNNING,
    SUCCEEDED,
    FAILED
  }

  enum Stage {
    CHECK,
    PREPARE,
    LAYOUT,
    GENERATE,
    ENCODE,
    VERIFY,
    FINALIZE;

    Stage next() {
      return this == FINALIZE ? null : values()[ordinal() + 1];
    }
  }

  record Event(int version, Status status, Stage stage, Instant occurredAt) {}

  record Snapshot(
      String id,
      String templateId,
      String templateTitle,
      Status status,
      Stage stage,
      int version,
      int stepMs,
      Integer ahead,
      Instant createdAt,
      Instant updatedAt,
      Instant finishedAt,
      Failure failure,
      String resultUrl) {}

  static final class Task {
    public String id,
        userId,
        templateId,
        templateTitle,
        idempotencyKey,
        resultKey,
        failureCode,
        failureMessage;
    public byte[] requestHash;
    public int version, stepMs;
    public Integer ahead;
    public Status status;
    public Stage stage, failAt;
    public Instant createdAt, updatedAt, finishedAt;

    Snapshot view() {
      return new Snapshot(
          id,
          templateId,
          templateTitle,
          status,
          stage,
          version,
          stepMs,
          ahead,
          createdAt,
          updatedAt,
          finishedAt,
          failureCode == null ? null : new Failure(failureCode, failureMessage),
          status == Status.SUCCEEDED ? "/api/v1/tasks/" + id + "/result" : null);
    }
  }
}
