package com.weavo.ingestion.collection.application;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.array;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.invalid;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.member;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.nonnegative;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.objectReference;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.positiveInt;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.text;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.timestamp;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.uuid;

import com.weavo.extraction.HtmlScope;
import com.weavo.ingestion.collection.domain.IngestRequest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 부모 수집 작업의 채택된 시도가 남긴 화면만 읽는다. 대상 출처가 참여한 항목만 반환한다. */
final class SnapshotReader {
  /** 참조나 manifest를 신뢰할 수 없다. 저장소 접속 장애는 여기에 해당하지 않는다. */
  static final class InvalidSnapshot extends RuntimeException {
    InvalidSnapshot(Throwable cause) {
      super(cause);
    }
  }

  record Page(String key, String url) {}

  /** failed는 Crawler가 이 출처에서 실패했다고 표시한 항목이다. */
  record Item(
      HtmlScope scope,
      Map<UUID, Page> details,
      String sourceUrl,
      String capturedAt,
      long sequence,
      boolean failed) {}

  private final ArtifactStore store;

  SnapshotReader(ArtifactStore store) {
    this.store = store;
  }

  List<Item> read(UUID collectionJob, IngestRequest request) {
    return guarded(() -> {
      var matched =
          Pattern.compile(
                  "(collections/"
                      + collectionJob
                      + "/attempts/([a-f0-9-]{36})/)(?:rewrites/[a-f0-9-]{36}/)?manifest[.]json")
              .matcher(request.snapshotKey());
      if (!store.bucket().equals(request.bucket()) || !matched.matches()) invalid("snapshot_ref");
      String folder = matched.group(1);
      var manifest = JsonMapper.shared().readTree(body(request.snapshotKey()));
      positiveInt(member(manifest, "format_version", "manifest", false), "format_version");
      if (manifest.get("format_version").intValue() != 1
          || !collectionJob.toString().equals(textOf(manifest, "collection_job_id"))
          || !matched.group(2).equals(textOf(manifest, "attempt_id"))
          || !request.source().toString().equals(textOf(manifest, "source_id"))) {
        invalid("manifest");
      }
      var items = new ArrayList<Item>();
      var sequences = new HashSet<Long>();
      for (var page : array(manifest.get("list_snapshots"), "list_snapshots")) {
        items.addAll(items(page, folder, request.projectSource().toString(), sequences));
      }
      items.sort(Comparator.comparingLong(Item::sequence));
      return items;
    });
  }

  HtmlScope open(Page page) {
    return guarded(() -> HtmlScope.parse(body(page.key()), page.url()));
  }

  private List<Item> items(JsonNode page, String folder, String source, HashSet<Long> sequences) {
    var items = new ArrayList<Item>();
    var indexes = new HashSet<Integer>();
    List<HtmlScope> rows = null;
    for (var item : array(page.get("items"), "items")) {
      var participation = participation(item, source);
      if (participation == null) continue;
      if (rows == null) {
        rows =
            open(page(page, folder + "lists/"))
                .select(text(page.get("item_selector"), "item_selector"));
      }
      var index = item.get("item_index");
      nonnegative(index, "item_index", false);
      var sequence = item.get("sequence_index");
      nonnegative(sequence, "sequence_index", false);
      if (index.longValue() >= rows.size()
          || !indexes.add(index.intValue())
          || !sequences.add(sequence.longValue())) invalid("item_index");
      var capturedAt = page.get("captured_at");
      timestamp(capturedAt, "captured_at", false);
      var url = participation.get("source_url");
      if (url != null && !url.isNull()) text(url, "source_url");
      items.add(
          new Item(
              rows.get(index.intValue()),
              details(item, folder, source),
              url == null || url.isNull() ? null : url.stringValue(),
              capturedAt.stringValue(),
              sequence.longValue(),
              failed(item, source)));
    }
    return items;
  }

  // 표시가 없으면 이 출처가 처리하지 않은 항목이다. URL이 null인 것과 다르다.
  private static JsonNode participation(JsonNode item, String source) {
    JsonNode found = null;
    for (var participant : array(item.get("source_urls"), "source_urls")) {
      uuid(participant.get("project_source_id"), "project_source_id", false);
      if (!source.equals(participant.get("project_source_id").stringValue())) continue;
      if (found != null) invalid("source_urls");
      found = participant;
    }
    return found;
  }

  private static boolean failed(JsonNode item, String source) {
    var failures = item.get("failed_project_source_ids");
    if (failures == null) return false;
    for (var id : array(failures, "failed_project_source_ids")) {
      uuid(id, "failed_project_source_ids", false);
      if (source.equals(id.stringValue())) return true;
    }
    return false;
  }

  private Map<UUID, Page> details(JsonNode item, String folder, String source) {
    var details = new HashMap<UUID, Page>();
    for (var detail : array(item.get("details"), "details")) {
      for (var consumer : array(detail.get("consumers"), "consumers")) {
        if (!source.equals(textOf(consumer, "project_source_id"))) continue;
        for (var field : array(consumer.get("field_ids"), "field_ids")) {
          uuid(field, "field_ids", false);
          var page = page(detail, folder + "details/");
          if (details.put(UUID.fromString(field.stringValue()), page) != null) invalid("consumers");
        }
      }
    }
    return details;
  }

  private static String textOf(JsonNode parent, String name) {
    return text(member(parent, name, "manifest", false), name);
  }

  private Page page(JsonNode page, String directory) {
    var ref = page.get("object_ref");
    objectReference(ref, "object_ref", false);
    String key = ref.get("key").stringValue();
    if (!store.bucket().equals(ref.get("bucket").stringValue())
        || !key.startsWith(directory)
        || !key.substring(directory.length()).matches("[A-Za-z0-9_-]+[.]html")) {
      invalid("object_ref");
    }
    return new Page(key, text(page.get("url"), "url"));
  }

  private String body(String key) {
    return store.read(key).orElseThrow(() -> new IllegalArgumentException("Missing object"));
  }

  private static <T> T guarded(Supplier<T> work) {
    try {
      return work.get();
    } catch (JacksonException | IllegalArgumentException | IllegalStateException failure) {
      // 선택자 문법 오류도 IllegalStateException이다.
      throw new InvalidSnapshot(failure);
    }
  }
}
