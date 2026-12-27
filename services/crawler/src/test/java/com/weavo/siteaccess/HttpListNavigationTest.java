package com.weavo.siteaccess;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import com.weavo.crawler.collection.application.CollectionJobHandlers;
import com.weavo.crawler.collection.application.FixedCollection;
import com.weavo.crawler.collection.infrastructure.messaging.CollectionJobProcessor;
import com.weavo.crawler.collection.infrastructure.messaging.ContractJson;
import com.weavo.crawler.collection.infrastructure.messaging.Messages.CollectionCompleted;
import com.weavo.crawler.collection.infrastructure.messaging.Messages.CollectionExecute;
import com.weavo.crawler.collection.infrastructure.messaging.Messages.CollectionProject;
import com.weavo.crawler.collection.infrastructure.messaging.Messages.JobIssueDetected;
import com.weavo.crawler.collection.infrastructure.messaging.Messages.LatestRecord;
import com.weavo.crawler.collection.infrastructure.messaging.Messages.Schema;
import com.weavo.crawler.collection.infrastructure.messaging.Messages.SchemaField;
import com.weavo.extraction.FieldExtractor;
import com.weavo.extraction.FieldValueProcessor;
import com.weavo.extraction.HtmlScope;
import com.weavo.extraction.JavaFieldParser;
import com.weavo.extraction.infrastructure.IsolatedParserClient;
import com.weavo.siteaccess.rule.FieldConnector;
import com.weavo.siteaccess.rule.Navigation;
import com.weavo.siteaccess.rule.Navigation.Pagination;
import com.weavo.siteaccess.rule.Navigation.PaginationType;
import com.weavo.worker.application.AttemptContext;
import com.weavo.worker.application.JobProcessor.Job;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

public class HttpListNavigationTest {
  public static Object backoff(tools.jackson.databind.JsonNode in) throws Exception {
    var codes = in.path("siteResponses");
    var times = new java.util.concurrent.CopyOnWriteArrayList<Long>();
    try (var site = new TestSite(Map.of("/list", page("A", "")), codes, times)) {
      var budget = new WorkBudget(Instant.now().plusSeconds(20), () -> false, deadline -> {});
      site.access((uri, work) -> () -> {}).open(budget).fetchHtml(site.url("/list"));
      var delays = new java.util.ArrayList<Long>();
      for (int i = 1; i < times.size(); i++) {
        double seconds = (times.get(i) - times.get(i - 1)) / 1e9;
        assertThat(seconds).isGreaterThanOrEqualTo(i == 1 ? 2 : 5);
        delays.add(Math.round(seconds));
      }
      return Map.of("delaysSeconds", delays, "requests", site.requests.size());
    }
  }

  public static Object nullSkip(tools.jackson.databind.JsonNode in) throws Exception {
    try (var site = new TestSite(Map.of("/list", page("미기재", "") + page("금액42", "")))) {
      var url = site.url("/list");
      var stored = new HashMap<String, byte[]>();
      var reason = in.path("reason").stringValue();
      var first = jobWithNullableAmount(url, reason, false, 42);
      var optional = jobWithNullableAmount(url, reason, true, 42);
      var task =
          withProjects(
              first,
              reason,
              first.payload().projects().getFirst(),
              optional.payload().projects().getFirst());
      var result = collector(site, stored).execute(task, attempt());
      var projects = result.projectResults();
      var skipped = projects.getFirst();
      assertThat(skipped.canIngest()).isFalse();
      assertThat(result.stopReason()).isEqualTo("NO_CHANGE");
      var items =
          JsonMapper.shared()
              .readTree(stored.get(result.snapshotRef().key()))
              .at("/list_snapshots/0/items");
      assertThat(items.get(0).at("/failed_project_source_ids/0").stringValue())
          .isEqualTo(skipped.projectSourceId());
      return Map.of(
          "normal",
          projects.stream().map(p -> p.normalExtractedRecordCount()).toList(),
          "skipped",
          projects.stream()
              .map(p -> p.nullSkippedRecordCount() == null ? 0L : p.nullSkippedRecordCount())
              .toList(),
          "invalidCompared",
          skipped.canIngest());
    }
  }

  public static Object mixed(tools.jackson.databind.JsonNode in) throws Exception {
    var pages = new HashMap<String, String>();
    for (int i = 1; i <= in.path("pages").intValue(); i++) {
      pages.put(
          i == 1 ? "/list" : "/list?page=" + i,
          page(
              "Title " + i,
              i < in.path("pages").intValue()
                  ? "<a class=next href='?page=" + (i + 1) + "'>다음</a>"
                  : ""));
    }
    try (var site = new TestSite(pages)) {
      var base = job(site.url("/list"), nextLink());
      var other = job(site.url("/list"), nextLink()).payload().projects().getFirst();
      var task =
          withProjects(base, incremental(other, "Title 1"), base.payload().projects().getFirst());
      var result = collector(site, new HashMap<>()).execute(task, attempt());
      assertThat(site.requests).hasSize(pages.size());
      return Map.of(
          "participation",
          result.projectResults().stream().map(p -> p.normalExtractedRecordCount()).toList());
    }
  }

  public static Object timeout(tools.jackson.databind.JsonNode in) throws Exception {
    try (var site = new TestSite(Map.of("/list", page("A", "") + page("B", NEXT)))) {
      var base = job(site.url("/list"), nextLink());
      var stored = new HashMap<String, byte[]>();
      var full = job(site.url("/list"), nextLink()).payload().projects().getFirst();
      var access =
          site.access((uri, budget) -> {
            if (uri.getQuery() != null)
              throw new SiteAccessException(SiteAccessException.Kind.WORK_LIMIT, "expired");
            return () -> {};
          });
      var result =
          collector(access, stored)
              .execute(
                  withProjects(
                      base, incremental(base.payload().projects().getFirst(), "A", "B", "C"), full),
                  attempt());
      assertThat(result.projectResults().getFirst().normalExtractedRecordCount())
          .isEqualTo(in.path("normal").longValue());
      return Map.of(
          "stopReason",
          result.stopReason(),
          "manifestCount",
          stored.keySet().stream().filter(k -> k.endsWith("/manifest.json")).count());
    }
  }

  public static Object noMore(tools.jackson.databind.JsonNode in) throws Exception {
    try (var site = new TestSite(Map.of("/list", page("A", "") + page("B", "")))) {
      var base = job(site.url("/list"), nextLink());
      var result =
          collector(site, new HashMap<>())
              .execute(
                  withProjects(
                      base, incremental(base.payload().projects().getFirst(), "A", "B", "C")),
                  attempt());
      return Map.of("stopReason", result.stopReason());
    }
  }

  private static final String NEXT = "<a class=next href='?page=2'>다음</a>";
  private static final String FIELD_ID = "95f7d7de-ec00-4fbe-b430-fa3a79763c18";

  @ParameterizedTest
  @ValueSource(strings = {"INITIAL", "REVISION", "SCHEDULED"})
  @EnabledIfEnvironmentVariable(named = "WEAVO_PARSER_TEST_URL", matches = ".+")
  void validatesCrawledValuesThroughTheIsolatedExecutor(String reason) throws Exception {
    try (var site = new TestSite(Map.of("/list", page("금액42", "")))) {
      var parser =
          new IsolatedParserClient(
              URI.create(System.getenv("WEAVO_PARSER_TEST_URL")),
              System.getenv("WEAVO_PARSER_TEST_TOKEN"));
      var stored = new HashMap<String, byte[]>();
      var result =
          remoteCollector(site, stored, parser)
              .execute(jobWithParser(site.url("/list"), reason), attempt());

      assertThat(result.status()).isEqualTo("SUCCEEDED");
      assertThat(result.projectResults().getFirst().normalExtractedRecordCount()).isEqualTo(1);
      if ("SCHEDULED".equals(reason)) {
        assertThat(result.stopReason()).isEqualTo("NO_CHANGE");
        assertThat(result.snapshotRef()).isNull();
        assertThat(stored).isEmpty();
      } else {
        assertThat(stored).containsKey(result.snapshotRef().key());
      }
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {401, 503})
  void classifiesExecutorFailureWithoutTreatingTheRecordAsEmpty(int httpStatus) throws Exception {
    var calls = new AtomicInteger();
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/internal/v1/parser:execute",
        exchange -> {
          try (exchange) {
            calls.incrementAndGet();
            exchange.sendResponseHeaders(httpStatus, -1);
          }
        });
    server.start();
    try (var site = new TestSite(Map.of("/list", page("금액42", "")))) {
      var parser =
          new IsolatedParserClient(
              URI.create("http://localhost:" + server.getAddress().getPort()), "fixture-token");
      var stored = new HashMap<String, byte[]>();
      var result =
          remoteCollector(site, stored, parser)
              .execute(jobWithParser(site.url("/list"), "INITIAL"), attempt());

      assertThat(result.error().code()).isEqualTo("TECHNICAL_FAILURE");
      assertThat(result.error().stage()).isEqualTo("PARSER_CALL");
      assertThat(result.projectResults().getFirst().normalExtractedRecordCount()).isNull();
      assertThat(result.snapshotRef()).isNull();
      assertThat(stored).isEmpty();
      assertThat(calls.get()).isEqualTo(httpStatus == 503 ? 2 : 1);
    } finally {
      server.stop(0);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"SCHEDULED", "MANUAL", "INITIAL", "REVISION", "RECOVERY"})
  void keepsEarlierVerifiedRecordsOnlyForOrdinaryCollection(String reason) throws Exception {
    try (var site =
        new TestSite(
            Map.of(
                "/list", page("42", NEXT),
                "/list?page=2", page("unavailable", "")))) {
      var stored = new HashMap<String, byte[]>();
      var base = job(site.url("/list"), nextLink());
      var numeric = failingNumberProject(base);
      boolean ordinary = List.of("SCHEDULED", "MANUAL").contains(reason);
      var target =
          new CollectionProject(
              numeric.projectId(),
              numeric.projectSourceId(),
              numeric.schemaVersion(),
              numeric.connectorRevision(),
              ordinary ? "INCREMENTAL" : "FULL",
              numeric.schema(),
              numeric.fieldConnectors(),
              ordinary ? List.of(new LatestRecord(Map.of(FIELD_ID, 99))) : List.of());
      var contract = new ContractJson();
      var messages =
          new CollectionJobProcessor(contract, CollectionJobHandlers.using(collector(site, stored)))
              .execute(withProjects(base, reason, target), attempt());
      var result =
          contract.eventPayload(contract.readEvent(messages.body()), CollectionCompleted.class);
      var project = result.projectResults().getFirst();

      assertThat(project.normalExtractedRecordCount()).isEqualTo(1L);
      assertThat(messages.notices())
          .singleElement()
          .satisfies(notice -> {
            var issue = contract.eventPayload(contract.readEvent(notice), JobIssueDetected.class);
            assertThat(issue.projectSourceId()).isEqualTo(target.projectSourceId());
            assertThat(issue.error()).isEqualTo(project.error());
          });
      assertThat(project.error().code()).isEqualTo("TYPE_CONVERSION_FAILED");
      assertThat(project.canIngest()).isEqualTo(ordinary);
      assertThat(project.status()).isEqualTo(ordinary ? "PARTIAL" : "FAILED");
      assertThat(result.status()).isEqualTo(project.status());

      if (!ordinary) {
        assertThat(result.snapshotRef()).isNull();
        return;
      }
      var lists =
          JsonMapper.shared()
              .readTree(stored.get(result.snapshotRef().key()))
              .path("list_snapshots");
      assertThat(lists.at("/0/items/0/failed_project_source_ids").size()).isZero();
      var failed = lists.at("/1/items/0");
      assertThat(failed.at("/source_urls/0/project_source_id").asText())
          .isEqualTo(target.projectSourceId());
      assertThat(failed.at("/failed_project_source_ids/0").asText())
          .isEqualTo(target.projectSourceId());
    }
  }

  @Test
  void classifiesStalledParserAsTechnicalFailureWhenTheJobDeadlineIsReached() throws Exception {
    var entered = new AtomicInteger();
    var finished = new java.util.concurrent.CountDownLatch(1);
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/internal/v1/parser:execute",
        exchange -> {
          try (exchange) {
            entered.incrementAndGet();
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            try {
              finished.await(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
              Thread.currentThread().interrupt();
            }
          }
        });
    server.start();
    try (var site = new TestSite(Map.of("/list", page("금액42", "")))) {
      var parser =
          new IsolatedParserClient(
              URI.create("http://localhost:" + server.getAddress().getPort()), "fixture-token");
      var ctx = attempt();
      when(ctx.workDeadline()).thenReturn(Instant.now().plusSeconds(3));
      var result =
          remoteCollector(site, new HashMap<>(), parser)
              .execute(jobWithParser(site.url("/list"), "INITIAL"), ctx);
      assertThat(entered.get()).isPositive();
      assertThat(result.error().stage())
          .withFailMessage("Lost parser failure. Result was %s", result)
          .isEqualTo("PARSER_CALL");
    } finally {
      finished.countDown();
      server.stop(0);
    }
  }

  private static FixedCollection remoteCollector(
      TestSite site, Map<String, byte[]> stored, IsolatedParserClient parser) {
    return new FixedCollection(
        site.access((uri, budget) -> () -> {}),
        budget ->
            new FieldValueProcessor((code, values) ->
                parser.parse(code, values, budget::beforeRequest, budget::remainingWhileWaiting)),
        "artifacts",
        (key, type, bytes) -> stored.put(key, bytes));
  }

  private static Job<CollectionExecute> jobWithParser(String url, String reason) {
    var base = job(url, nextLink());
    var payload = base.payload();
    var target = payload.projects().getFirst();
    var schema =
        new Schema(
            List.of(new SchemaField(FIELD_ID, "price", null, null, null, "number", false, null)));
    var connector =
        new FieldConnector(
            FIELD_ID,
            FieldConnector.Location.LIST,
            "h2",
            new FieldConnector.Extract(FieldConnector.ExtractType.TEXT, null),
            new FieldConnector.Parser("return rawValues.getFirst().substring(2);"),
            null);
    var project =
        new CollectionProject(
            target.projectId(),
            target.projectSourceId(),
            target.schemaVersion(),
            target.connectorRevision(),
            "SCHEDULED".equals(reason) ? "INCREMENTAL" : "FULL",
            schema,
            List.of(connector),
            "SCHEDULED".equals(reason)
                ? List.of(new LatestRecord(Map.of(FIELD_ID, 42)))
                : List.of());
    return new Job<>(
        base.id(),
        base.expiresAt(),
        base.workBudget(),
        new CollectionExecute(
            payload.sourceId(),
            reason,
            payload.maxDurationSeconds(),
            payload.navigationRevision(),
            payload.navigation(),
            List.of(project)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "<a class=next aria-disabled=true href='?page=3'>다음</a>"})
  void followsRelativeLinksAndStoresEachListsReplayableIndices(String endControl) throws Exception {
    try (var site =
        new TestSite(
            Map.of("/list", page("첫 글", NEXT), "/list?page=2", page("둘째 글", endControl)))) {
      var stored = new HashMap<String, byte[]>();
      var result = collector(site, stored).execute(job(site.url("/list"), nextLink()), attempt());

      assertThat(result.status()).isEqualTo("SUCCEEDED");
      assertThat(result.stopReason()).isEqualTo("END_OF_LIST");
      assertThat(result.listItemCount()).isEqualTo(2);
      assertThat(site.requests).containsExactly("/list", "/list?page=2");
      var manifest = JsonMapper.shared().readTree(stored.get(result.snapshotRef().key()));
      var lists = manifest.path("list_snapshots");
      assertThat(lists).hasSize(2);
      for (int index = 0; index < lists.size(); index++) {
        var list = lists.get(index);
        var item = list.path("items").get(0);
        assertThat(item.path("sequence_index").asInt()).isEqualTo(index);
        assertThat(item.path("item_index").asInt()).isZero();
        assertThat(item.path("record_key").asString())
            .startsWith(list.path("snapshot_id").asString());
        var scope =
            HtmlScope.parse(
                    new String(
                        stored.get(list.path("object_ref").path("key").asString()),
                        StandardCharsets.UTF_8))
                .selectItem(list.path("item_selector").asString(), item.path("item_index").asInt());
        assertThat(FieldExtractor.extractText(scope, "h2").rawValues())
            .containsExactly(index == 0 ? "첫 글" : "둘째 글");
      }
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"/list?page=", "/pages/"})
  void expandsTemplateFromTheApprovedStartAndEndsAtAnEmptyPage(String prefix) throws Exception {
    try (var site =
        new TestSite(
            Map.of(
                prefix + "4", page("네 번째", ""),
                prefix + "6", page("여섯 번째", ""),
                prefix + "8", "<main></main>"))) {
      var stored = new HashMap<String, byte[]>();
      var rule =
          new Pagination(
              PaginationType.URL_TEMPLATE,
              null,
              null,
              null,
              site.url(prefix + "{value}"),
              4,
              2,
              null);
      var result = collector(site, stored).execute(job(site.url(prefix + "4"), rule), attempt());

      assertThat(site.requests).containsExactly(prefix + "4", prefix + "6", prefix + "8");
      assertThat(result.stopReason()).isEqualTo("END_OF_LIST");
      assertThat(result.listItemCount()).isEqualTo(2);
      assertThat(stored).hasSize(3);
    }
  }

  @Test
  void noneDoesNotFollowAnUnconfiguredLink() throws Exception {
    try (var site = new TestSite(Map.of("/list", page("첫 글", NEXT)))) {
      var rule = new Pagination(PaginationType.NONE, null, null, null, null, null, null, null);
      var result =
          collector(site, new HashMap<>()).execute(job(site.url("/list"), rule), attempt());

      assertThat(result.stopReason()).isEqualTo("END_OF_LIST");
      assertThat(site.requests).containsExactly("/list");
    }
  }

  @Test
  void recognizesRepeatedItemsAtDifferentAddresses() throws Exception {
    try (var site =
        new TestSite(Map.of("/list", page("동일 글", NEXT), "/list?page=2", page("동일 글", "")))) {
      var stored = new HashMap<String, byte[]>();
      var result = collector(site, stored).execute(job(site.url("/list"), nextLink()), attempt());

      assertThat(result.status()).isEqualTo("FAILED");
      assertThat(result.stopReason()).isEqualTo("NAVIGATION_FAILED");
      assertThat(result.snapshotRef()).isNull();
      assertThat(stored).isEmpty();
    }
  }

  @Test
  void identicalRelativeMarkupCanPointToDifferentItemsOnDifferentPaths() throws Exception {
    String row = "<article><h2>공지</h2><a href='detail'>본문</a></article>";
    try (var site =
        new TestSite(
            Map.of("/first/", row + "<a class=next href='/second/'>다음</a>", "/second/", row))) {
      var result =
          collector(site, new HashMap<>()).execute(job(site.url("/first/"), nextLink()), attempt());

      assertThat(result.status()).isEqualTo("SUCCEEDED");
      assertThat(result.listItemCount()).isEqualTo(2);
      assertThat(site.requests).containsExactly("/first/", "/second/");
    }
  }

  @Test
  void disabledParentEndsPaginationButAnActiveControlWithoutDestinationFails() throws Exception {
    try (var site =
        new TestSite(
            Map.of(
                "/disabled",
                    page(
                        "첫 글",
                        "<span aria-disabled=true><a class=next href='/ignored'>다음</a></span>"),
                "/broken", page("첫 글", "<a class=next>다음</a>")))) {
      var collector = collector(site, new HashMap<>());
      assertThat(collector.execute(job(site.url("/disabled"), nextLink()), attempt()).stopReason())
          .isEqualTo("END_OF_LIST");
      assertThat(collector.execute(job(site.url("/broken"), nextLink()), attempt()).stopReason())
          .isEqualTo("NAVIGATION_FAILED");
      assertThat(site.requests).containsExactly("/disabled", "/broken");
    }
  }

  @Test
  void missingDestinationResponseRemainsAFailure() throws Exception {
    try (var site = new TestSite(Map.of("/list", page("첫 글", NEXT)))) {
      var result =
          collector(site, new HashMap<>()).execute(job(site.url("/list"), nextLink()), attempt());

      assertThat(site.requests).containsExactly("/list", "/list?page=2");
      assertThat(result.status()).isEqualTo("FAILED");
      assertThat(result.error().code()).isEqualTo("SITE_UNAVAILABLE");
      assertThat(result.snapshotRef()).isNull();
    }
  }

  @Test
  void blocksTheSecondRequestWhenOwnershipHasBeenLost() throws Exception {
    try (var site =
        new TestSite(Map.of("/list", page("첫 글", NEXT), "/list?page=2", page("둘째 글", "")))) {
      var stored = new HashMap<String, byte[]>();
      var sites =
          site.access((uri, budget) -> {
            if (uri.getQuery() != null) {
              throw new SiteAccessException(SiteAccessException.Kind.CANCELLED, "attempt ended");
            }
            return () -> {};
          });

      assertThatThrownBy(
              () -> collector(sites, stored).execute(job(site.url("/list"), nextLink()), attempt()))
          .isInstanceOf(CancellationException.class);
      assertThat(site.requests).containsExactly("/list");
      assertThat(stored).isEmpty();
    }
  }

  @Test
  void retainsTheCompletedPageWhenTheNextRequestExceedsTheWorkBudget() throws Exception {
    try (var site =
        new TestSite(Map.of("/list", page("첫 글", NEXT), "/list?page=2", page("둘째 글", "")))) {
      var stored = new HashMap<String, byte[]>();
      var sites =
          site.access((uri, budget) -> {
            if (uri.getQuery() != null) {
              throw new SiteAccessException(
                  SiteAccessException.Kind.WORK_LIMIT, "work budget expired");
            }
            return () -> {};
          });

      var result = collector(sites, stored).execute(job(site.url("/list"), nextLink()), attempt());

      assertThat(result.stopReason()).isEqualTo("TIME_LIMIT");
      assertThat(result.status()).isEqualTo("SUCCEEDED");
      assertThat(result.listItemCount()).isEqualTo(1);
      assertThat(
              JsonMapper.shared()
                  .readTree(stored.get(result.snapshotRef().key()))
                  .path("list_snapshots"))
          .hasSize(1);
    }
  }

  @Test
  void twoOfThreeDistinctOccurrencesKeepEntireNextPageAndItsNewValues() throws Exception {
    try (var site =
        new TestSite(
            Map.of(
                "/list", page("같은 값", "") + page("다른 기준", NEXT),
                "/list?page=2",
                    page("같은 값", "") + page("새 값", "<a class=next href='?page=3'>다음</a>")))) {
      var base = job(site.url("/list"), nextLink());
      var full = base.payload().projects().getFirst();
      var stored = new HashMap<String, byte[]>();
      var result =
          collector(site, stored)
              .execute(withProjects(base, incremental(full, "같은 값", "같은 값", "다른 기준")), attempt());

      assertThat(result.stopReason()).isEqualTo("NO_CHANGE");
      assertThat(site.requests).containsExactly("/list", "/list?page=2");
      assertThat(result.projectResults().getFirst().normalExtractedRecordCount()).isEqualTo(4);
      assertThat(result.projectResults().getFirst().canIngest()).isTrue();
      var manifest = JsonMapper.shared().readTree(stored.get(result.snapshotRef().key()));
      assertThat(manifest.path("list_snapshots").get(1).path("items")).hasSize(2);
    }
  }

  @Test
  void normalizesStoredDatetimeBeforeComparison() throws Exception {
    try (var site =
        new TestSite(
            Map.of(
                "/list", page("2026-11-23T00:00:00Z", NEXT),
                "/list?page=2", page("2026-11-24T00:00:00Z", "")))) {
      var base = job(site.url("/list"), nextLink());
      var first = base.payload().projects().getFirst();
      var project =
          new CollectionProject(
              first.projectId(),
              first.projectSourceId(),
              1L,
              1L,
              "INCREMENTAL",
              new Schema(
                  List.of(
                      new SchemaField(
                          FIELD_ID, "date", null, null, null, "datetime", false, null))),
              first.fieldConnectors(),
              List.of(new LatestRecord(Map.of(FIELD_ID, "2026-11-23T09:00:00+09:00"))));
      var stored = new HashMap<String, byte[]>();
      var result = collector(site, stored).execute(withProjects(base, project), attempt());
      assertThat(result.stopReason())
          .withFailMessage(
              "actual=%s, visited=%s, candidate=%s",
              result.stopReason(), site.requests, result.projectResults().getFirst().canIngest())
          .isEqualTo("NO_CHANGE");
      assertThat(site.requests).containsExactly("/list");
      assertThat(result.snapshotRef()).isNull();
    }
  }

  @Test
  void repeatedKnownValuesDoNotBecomeIngestionCandidates() throws Exception {
    try (var site =
        new TestSite(Map.of("/list", page("A", "") + page("B", "") + page("A", NEXT)))) {
      var base = job(site.url("/list"), nextLink());
      var stored = new HashMap<String, byte[]>();
      var result =
          collector(site, stored)
              .execute(
                  withProjects(base, incremental(base.payload().projects().getFirst(), "A", "B")),
                  attempt());

      assertThat(result.stopReason()).isEqualTo("NO_CHANGE");
      assertThat(result.snapshotRef()).isNull();
      assertThat(result.projectResults().getFirst().normalExtractedRecordCount()).isEqualTo(3);
      assertThat(result.projectResults().getFirst().canIngest()).isFalse();
      assertThat(site.requests).containsExactly("/list");
      assertThat(stored).isEmpty();
    }
  }

  @Test
  void fullProjectContinuesAfterIncrementalProjectFinishes() throws Exception {
    try (var site = new TestSite(Map.of("/list", page("A", NEXT), "/list?page=2", page("B", "")))) {
      var base = job(site.url("/list"), nextLink());
      var full = base.payload().projects().getFirst();
      var other = job(site.url("/list"), nextLink()).payload().projects().getFirst();
      var incremental = incremental(other, "A");
      var stored = new HashMap<String, byte[]>();
      var result =
          collector(site, stored).execute(withProjects(base, incremental, full), attempt());

      assertThat(result.stopReason()).isEqualTo("END_OF_LIST");
      assertThat(result.projectResults())
          .extracting(project -> project.normalExtractedRecordCount())
          .containsExactly(1L, 2L);
      assertThat(result.projectResults())
          .extracting(project -> project.canIngest())
          .containsExactly(false, true);
      var manifest = JsonMapper.shared().readTree(stored.get(result.snapshotRef().key()));
      var lastUrls =
          manifest.path("list_snapshots").get(1).path("items").get(0).path("source_urls");
      assertThat(lastUrls).hasSize(1);
      assertThat(lastUrls.get(0).path("project_source_id").asString())
          .isEqualTo(full.projectSourceId());
    }
  }

  @Test
  void reportsEndOfListWhenTheRequestedExtraPageDoesNotExist() throws Exception {
    try (var site = new TestSite(Map.of("/list", page("A", "") + page("B", "")))) {
      var base = job(site.url("/list"), nextLink());
      var result =
          collector(site, new HashMap<>())
              .execute(
                  withProjects(
                      base, incremental(base.payload().projects().getFirst(), "A", "B", "C")),
                  attempt());
      assertThat(result.stopReason()).isEqualTo("END_OF_LIST");
      assertThat(result.snapshotRef()).isNull();
    }
  }

  @Test
  void reportsOneProjectImmediatelyAndContinuesTheSharedSource() throws Exception {
    try (var site =
        new TestSite(Map.of("/list", page("원문", NEXT), "/list?page=2", page("다음", "")))) {
      var base = job(site.url("/list"), nextLink());
      var healthy = base.payload().projects().getFirst();
      var failing = failingNumberProject(base);
      var stored = new HashMap<String, byte[]>();
      var emitted = new ArrayList<String>();
      var attempt = attempt();
      when(attempt.publishNotice(anyString()))
          .thenAnswer(invocation -> {
            assertThat(site.requests).containsExactly("/list");
            assertThat(stored.keySet()).singleElement().asString().startsWith("failures/CRAWLER/");
            emitted.add(invocation.getArgument(0));
            return true;
          });
      var contract = new ContractJson();
      var handler = collector(site, stored);
      var result =
          new CollectionJobProcessor(contract, CollectionJobHandlers.using(handler))
              .execute(withProjects(base, failing, healthy), attempt);

      assertThat(result.notices()).isEmpty();
      assertThat(emitted).hasSize(1);
      assertThat(emitted.getFirst()).doesNotContain("원문");
      var notice =
          contract.eventPayload(contract.readEvent(emitted.getFirst()), JobIssueDetected.class);
      var completed =
          contract.eventPayload(contract.readEvent(result.body()), CollectionCompleted.class);
      assertThat(notice.scope()).isEqualTo("PROJECT_SOURCE");
      assertThat(notice.projectSourceId()).isEqualTo(failing.projectSourceId());
      assertThat(completed.status()).isEqualTo("PARTIAL");
      var failed = completed.projectResults().getFirst();
      assertThat(failed.error()).isEqualTo(notice.error());
      assertThat(failed.canIngest()).isFalse();
      assertThat(failed.normalExtractedRecordCount()).isZero();
      assertThat(completed.projectResults().getLast().canIngest()).isTrue();
      assertThat(completed.projectResults().getLast().normalExtractedRecordCount()).isEqualTo(2);
      var evidence = failed.error().failureEvidence().getFirst();
      var sidecar = JsonMapper.shared().readTree(stored.get(evidence.ref().key()));
      assertThat(sidecar.path("raw_values").get(0).asString()).isEqualTo("원문");
      assertThat(
              Duration.between(
                  Instant.parse(sidecar.path("observed_at").asString()),
                  Instant.parse(evidence.expiresAt())))
          .isEqualTo(Duration.ofDays(7));
      assertThat(site.requests).containsExactly("/list", "/list?page=2");
      var pages =
          JsonMapper.shared()
              .readTree(stored.get(completed.snapshotRef().key()))
              .path("list_snapshots");
      assertThat(pages.get(0).path("items").get(0).path("source_urls")).hasSize(2);
      assertThat(pages.get(1).path("items").get(0).path("source_urls")).hasSize(1);
    }
  }

  @Test
  void leavesTheAttemptUnacknowledgedWhenRequiredSidecarCannotBeStored() throws Exception {
    try (var site = new TestSite(Map.of("/list", page("원문", NEXT)))) {
      var base = job(site.url("/list"), nextLink());
      var attempt = attempt();
      var processor =
          new CollectionJobProcessor(
              new ContractJson(),
              CollectionJobHandlers.using(
                  new FixedCollection(
                      site.access((uri, budget) -> () -> {}),
                      new FieldValueProcessor(new JavaFieldParser()),
                      "artifacts",
                      (key, mime, body) -> {
                        throw new IllegalStateException("S3 unavailable");
                      })));
      assertThatThrownBy(
              () -> processor.execute(withProjects(base, failingNumberProject(base)), attempt))
          .isInstanceOf(RuntimeException.class)
          .hasMessage("Could not store a snapshot object");
      org.mockito.Mockito.verify(attempt, org.mockito.Mockito.never()).publishNotice(anyString());
      assertThat(site.requests).containsExactly("/list");
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"SCHEDULED", "MANUAL"})
  void skipsNullRowsAndKeepsTwoOfThreeMatchesUntilTheExtraPage(String reason) throws Exception {
    try (var site =
        new TestSite(
            Map.of(
                "/list", page("금액42", "") + page("미기재", "") + page("금액43", NEXT),
                "/list?page=2", page("금액90", "<a class=next href='?page=3'>다음</a>"),
                "/list?page=3", page("금액91", "")))) {
      var stored = new HashMap<String, byte[]>();
      var job = jobWithNullableAmount(site.url("/list"), reason, false, 42, 43, 44);
      var contract = new ContractJson();
      var messages =
          new CollectionJobProcessor(contract, CollectionJobHandlers.using(collector(site, stored)))
              .execute(job, attempt());
      var result =
          contract.eventPayload(contract.readEvent(messages.body()), CollectionCompleted.class);
      var project = result.projectResults().getFirst();

      assertThat(site.requests).containsExactly("/list", "/list?page=2");
      assertThat(result.stopReason()).isEqualTo("NO_CHANGE");
      assertThat(project.status()).isEqualTo("SUCCEEDED");
      assertThat(project.canIngest()).isTrue();
      assertThat(project.normalExtractedRecordCount()).isEqualTo(3L);
      assertThat(project.nullSkippedRecordCount()).isEqualTo(1L);
      assertThat(messages.notices()).isEmpty();
      var lists =
          JsonMapper.shared()
              .readTree(stored.get(result.snapshotRef().key()))
              .path("list_snapshots");
      assertThat(lists.at("/0/items/1/failed_project_source_ids/0").asString())
          .isEqualTo(project.projectSourceId());
      assertThat(lists.at("/1/items/0/source_urls/0/project_source_id").asString())
          .isEqualTo(project.projectSourceId());
    }
  }

  @Test
  void skippingRowsWithOnlyKnownValuesNeedsNeitherASnapshotNorAZeroCountIssue() throws Exception {
    try (var site = new TestSite(Map.of("/list", page("미기재", "") + page("금액42", NEXT)))) {
      var stored = new HashMap<String, byte[]>();
      var job = jobWithNullableAmount(site.url("/list"), "SCHEDULED", false, 42);
      var contract = new ContractJson();
      var messages =
          new CollectionJobProcessor(contract, CollectionJobHandlers.using(collector(site, stored)))
              .execute(job, attempt());
      var result =
          contract.eventPayload(contract.readEvent(messages.body()), CollectionCompleted.class);

      assertThat(result.stopReason()).isEqualTo("NO_CHANGE");
      assertThat(result.status()).isEqualTo("SUCCEEDED");
      assertThat(result.projectResults().getFirst().normalExtractedRecordCount()).isEqualTo(1);
      assertThat(result.projectResults().getFirst().nullSkippedRecordCount()).isEqualTo(1);
      assertThat(result.projectResults().getFirst().canIngest()).isFalse();
      assertThat(messages.notices()).isEmpty();
      assertThat(stored).isEmpty();
      assertThat(site.requests).containsExactly("/list");
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void reportsOneScopedEmptyExtractionWhenAllRowsHaveMissingRequiredValues(boolean shared)
      throws Exception {
    try (var site =
        new TestSite(Map.of("/list", page("미기재", NEXT), "/list?page=2", page("미기재 2", "")))) {
      var stored = new HashMap<String, byte[]>();
      String url = site.url("/list");
      var base = jobWithNullableAmount(url, "SCHEDULED", false);
      var required = base.payload().projects().getFirst();
      var optional = jobWithNullableAmount(url, "SCHEDULED", true).payload().projects().getFirst();
      var job = shared ? withProjects(base, required, optional) : base;
      var contract = new ContractJson();
      var messages =
          new CollectionJobProcessor(contract, CollectionJobHandlers.using(collector(site, stored)))
              .execute(job, attempt());
      var result =
          contract.eventPayload(contract.readEvent(messages.body()), CollectionCompleted.class);
      var project = result.projectResults().getFirst();

      assertThat(site.requests).containsExactly("/list", "/list?page=2");
      assertThat(result.stopReason()).isEqualTo("END_OF_LIST");
      assertThat(result.status()).isEqualTo(shared ? "PARTIAL" : "FAILED");
      assertThat(project.status()).isEqualTo("FAILED");
      assertThat(project.canIngest()).isFalse();
      assertThat(project.normalExtractedRecordCount()).isZero();
      assertThat(project.nullSkippedRecordCount()).isEqualTo(2L);
      assertThat(project.error().code()).isEqualTo("EMPTY_EXTRACTION");
      assertThat(project.error().details()).containsEntry("reason", "NULL_NOT_ALLOWED");
      assertThat(messages.notices())
          .singleElement()
          .satisfies(notice -> {
            var issue = contract.eventPayload(contract.readEvent(notice), JobIssueDetected.class);
            assertThat(issue.scope()).isEqualTo("PROJECT_SOURCE");
            assertThat(issue.projectSourceId()).isEqualTo(required.projectSourceId());
            assertThat(issue.error()).isEqualTo(project.error());
          });
      if (shared) {
        assertThat(result.projectResults().get(1).normalExtractedRecordCount()).isEqualTo(2);
        assertThat(result.projectResults().get(1).canIngest()).isTrue();
        var lists =
            JsonMapper.shared()
                .readTree(stored.get(result.snapshotRef().key()))
                .path("list_snapshots");
        assertThat(lists.at("/1/items/0/failed_project_source_ids"))
            .singleElement()
            .satisfies(id -> assertThat(id.asString()).isEqualTo(required.projectSourceId()));
      } else {
        assertThat(result.snapshotRef()).isNull();
        assertThat(stored).isEmpty();
      }
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"INITIAL", "REVISION", "RECOVERY"})
  void keepsTheExistingFailureForRequiredNullDuringApprovedCollection(String reason)
      throws Exception {
    try (var site =
        new TestSite(Map.of("/list", page("미기재", NEXT), "/list?page=2", page("금액42", "")))) {
      var result =
          collector(site, new HashMap<>())
              .execute(jobWithNullableAmount(site.url("/list"), reason, false), attempt());

      assertThat(site.requests).containsExactly("/list");
      assertThat(result.status()).isEqualTo("FAILED");
      var project = result.projectResults().getFirst();
      assertThat(project.canIngest()).isFalse();
      assertThat(project.nullSkippedRecordCount()).isNull();
      assertThat(project.error().code()).isEqualTo("TYPE_CONVERSION_FAILED");
      assertThat(project.error().details()).containsEntry("reason", "NULL_NOT_ALLOWED");
    }
  }

  private static Job<CollectionExecute> jobWithNullableAmount(
      String url, String reason, boolean nullable, Integer... latest) {
    var base = job(url, nextLink());
    var original = base.payload().projects().getFirst();
    var previous = original.fieldConnectors().getFirst();
    var connector =
        new FieldConnector(
            previous.fieldId(),
            previous.location(),
            previous.selector(),
            previous.extract(),
            new FieldConnector.Parser(
                "String value = rawValues.getFirst(); return value.startsWith(\"미기재\") ? null : value.substring(2);"),
            null);
    var schema =
        new Schema(
            List.of(
                new SchemaField(FIELD_ID, "price", null, null, null, "number", nullable, null)));
    var target =
        new CollectionProject(
            original.projectId(),
            original.projectSourceId(),
            1L,
            1L,
            latest.length == 0 ? "FULL" : "INCREMENTAL",
            schema,
            List.of(connector),
            java.util.Arrays.stream(latest)
                .map(value -> new LatestRecord(Map.of(FIELD_ID, value)))
                .toList());
    return withProjects(base, reason, target);
  }

  private static CollectionProject failingNumberProject(Job<CollectionExecute> base) {
    var model = base.payload().projects().getFirst();
    return new CollectionProject(
        UUID.randomUUID().toString(),
        UUID.randomUUID().toString(),
        1L,
        1L,
        "FULL",
        new Schema(
            List.of(new SchemaField(FIELD_ID, "price", null, null, null, "number", false, null))),
        model.fieldConnectors(),
        List.of());
  }

  private static CollectionProject incremental(CollectionProject base, String... values) {
    return new CollectionProject(
        base.projectId(),
        base.projectSourceId(),
        base.schemaVersion(),
        base.connectorRevision(),
        "INCREMENTAL",
        base.schema(),
        base.fieldConnectors(),
        java.util.Arrays.stream(values)
            .map(value -> new LatestRecord(Map.of(FIELD_ID, value)))
            .toList());
  }

  private static Job<CollectionExecute> withProjects(
      Job<CollectionExecute> base, CollectionProject... targets) {
    return withProjects(base, "SCHEDULED", targets);
  }

  private static Job<CollectionExecute> withProjects(
      Job<CollectionExecute> base, String reason, CollectionProject... targets) {
    var payload = base.payload();
    return new Job<>(
        base.id(),
        base.expiresAt(),
        base.workBudget(),
        new CollectionExecute(
            payload.sourceId(),
            reason,
            payload.maxDurationSeconds(),
            payload.navigationRevision(),
            payload.navigation(),
            List.of(targets)));
  }

  private static FixedCollection collector(TestSite site, Map<String, byte[]> stored) {
    return collector(site.access((uri, budget) -> () -> {}), stored);
  }

  private static FixedCollection collector(SiteAccess site, Map<String, byte[]> stored) {
    return new FixedCollection(
        site,
        new FieldValueProcessor(new JavaFieldParser()),
        "artifacts",
        (key, type, bytes) -> stored.put(key, bytes));
  }

  private static String page(String title, String controls) {
    return "<article><h2>" + title + "</h2></article>" + controls;
  }

  private static Pagination nextLink() {
    return new Pagination(PaginationType.NEXT_LINK, ".next", "href", null, null, null, null, null);
  }

  private static Job<CollectionExecute> job(String url, Pagination pagination) {
    var navigation =
        new Navigation(
            url,
            List.of(),
            new Navigation.ListAccess(Navigation.AccessMethod.HTTP, null),
            "article",
            pagination);
    var schema =
        new Schema(
            List.of(new SchemaField(FIELD_ID, "title", null, null, null, "string", false, null)));
    var connector =
        new FieldConnector(
            FIELD_ID,
            FieldConnector.Location.LIST,
            "h2",
            new FieldConnector.Extract(FieldConnector.ExtractType.TEXT, null),
            null,
            null);
    var project =
        new CollectionProject(
            UUID.randomUUID().toString(),
            UUID.randomUUID().toString(),
            1L,
            1L,
            "FULL",
            schema,
            List.of(connector),
            List.of());
    var payload =
        new CollectionExecute(
            UUID.randomUUID().toString(), "INITIAL", 20, 1L, navigation, List.of(project));
    return new Job<>(
        UUID.randomUUID(),
        Instant.now().plusSeconds(30).toString(),
        Duration.ofSeconds(20),
        payload);
  }

  private static AttemptContext attempt() {
    var attempt = mock(AttemptContext.class);
    var started = Instant.now();
    when(attempt.id()).thenReturn(UUID.randomUUID());
    when(attempt.startedAt()).thenReturn(started);
    when(attempt.workDeadline()).thenReturn(started.plusSeconds(20));
    when(attempt.now()).thenAnswer(invocation -> Instant.now());
    return attempt;
  }

  private static final class TestSite implements AutoCloseable {
    private static final String HOST = "fixture.example";
    private final HttpServer server;
    private final InetAddress local;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    private TestSite(Map<String, String> pages) throws IOException {
      this(pages, null, null);
    }

    private TestSite(
        Map<String, String> pages, tools.jackson.databind.JsonNode codes, List<Long> times)
        throws IOException {
      local = InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
      server = HttpServer.create(new InetSocketAddress(local, 0), 0);
      server.createContext(
          "/",
          exchange -> {
            try (exchange) {
              String path = exchange.getRequestURI().toString();
              if (!path.equals("/robots.txt")) {
                requests.add(path);
                if (codes != null) {
                  times.add(System.nanoTime());
                  var code = codes.get(times.size() - 1).intValue();
                  if (code != 200) {
                    exchange.sendResponseHeaders(code, -1);
                    return;
                  }
                }
              }
              String body = pages.get(path);
              if (body == null) {
                exchange.sendResponseHeaders(404, -1);
                return;
              }
              byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
              exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
              exchange.sendResponseHeaders(200, bytes.length);
              exchange.getResponseBody().write(bytes);
            }
          });
      server.start();
    }

    String url(String path) {
      return "http://" + HOST + ":" + server.getAddress().getPort() + path;
    }

    SiteAccess access(RequestCoordinator coordinator) {
      return new SiteAccess(
          coordinator,
          host ->
              host.equals(HOST)
                  ? List.of(local)
                  : PublicUrls.resolvePublic(host, ignored -> List.of(local)));
    }

    @Override
    public void close() {
      server.stop(0);
    }
  }
}
