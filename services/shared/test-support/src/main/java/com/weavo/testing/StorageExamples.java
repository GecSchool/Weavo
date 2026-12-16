package com.weavo.testing;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** S3 저장 명세의 JSON 본문을 그대로 읽는다. 예제별 항목 수나 schema는 서로 다를 수 있다. */
public final class StorageExamples {
  private StorageExamples() {}

  private static final Pattern FENCE = Pattern.compile("(?ms)^```json\\R(.*?)^```");
  private static final List<ObjectNode> DOCUMENT = load();

  private static List<ObjectNode> load() {
    try (var in = StorageExamples.class.getResourceAsStream("/weavo/s3-storage-contract.md")) {
      if (in == null) throw new IllegalStateException("Missing S3 contract");
      var matcher = FENCE.matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
      var result = new ArrayList<ObjectNode>();
      while (matcher.find())
        result.add((ObjectNode) JsonMapper.shared().readTree(matcher.group(1)));
      return List.copyOf(result);
    } catch (IOException ex) {
      throw new UncheckedIOException(ex);
    }
  }

  public static List<ObjectNode> samples() {
    return DOCUMENT.stream().filter(it -> it.has("samples")).map(ObjectNode::deepCopy).toList();
  }

  public static ObjectNode intermediate() {
    return unique("detail_candidates");
  }

  public static ObjectNode manifest() {
    return unique("list_snapshots");
  }

  public static ObjectNode failure() {
    return unique("failure_index");
  }

  public static ObjectNode failureReferences() {
    return unique("failure_evidence");
  }

  private static ObjectNode unique(String key) {
    var found = DOCUMENT.stream().filter(it -> it.has(key)).toList();
    if (found.size() != 1) throw new IllegalStateException("Expected one S3 example for " + key);
    return found.getFirst().deepCopy();
  }
}
