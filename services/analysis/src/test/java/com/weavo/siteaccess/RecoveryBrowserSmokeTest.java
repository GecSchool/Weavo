package com.weavo.siteaccess;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.weavo.analysis.approval.application.FinalAnalysis;
import com.weavo.analysis.approval.application.RecoveryAnalysis;
import com.weavo.analysis.job.infrastructure.messaging.Messages.*;
import com.weavo.analysis.joint.application.AnalysisArtifacts;
import com.weavo.analysis.source.application.SourceCandidate;
import com.weavo.analysis.source.application.SourceCandidateGenerator;
import com.weavo.analysis.source.application.SourceDiscovery;
import com.weavo.extraction.FieldValueProcessor;
import com.weavo.extraction.JavaFieldParser;
import com.weavo.siteaccess.SourceAnalysisBrowserSmokeTest.TestSite;
import com.weavo.siteaccess.rule.FieldConnector;
import com.weavo.siteaccess.rule.FieldConnector.Location;
import com.weavo.siteaccess.rule.Navigation;
import com.weavo.siteaccess.rule.Navigation.AccessMethod;
import com.weavo.siteaccess.rule.Navigation.ListAccess;
import com.weavo.siteaccess.rule.Navigation.Pagination;
import com.weavo.siteaccess.rule.Navigation.PaginationType;
import com.weavo.worker.application.AttemptContext;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@EnabledIfSystemProperty(named = "weavo.browser.smoke", matches = "true")
class RecoveryBrowserSmokeTest {
  @ParameterizedTest
  @ValueSource(strings = {"normal", "empty", "field-rule", "parser-down"})
  void rechecksOnlyTheApprovedRuleAndDistinguishesFailures(String scenario) throws Exception {
    try (var site = new TestSite(false)) {
      var generator =
          new SourceCandidateGenerator() {
            @Override
            public SourceCandidate propose(Input input, WorkBudget budget) {
              throw new AssertionError("Recheck uses only approved settings");
            }

            @Override
            public List<DetailField> refineDetails(DetailInput input, WorkBudget budget) {
              throw new AssertionError("Recheck uses only approved settings");
            }
          };
      var discovery =
          new SourceDiscovery(
              site.access(),
              generator,
              (code, raw, budget) -> {
                throw new FieldValueProcessor.ParserUnavailable("EXECUTOR_UNAVAILABLE");
              });
      String url = site.url("/briefs");
      String project = id();
      String source = id();
      String field = id();
      var schema = schema(field);
      var rule =
          new SourceConfig(
              source,
              navigation(url, scenario.equals("empty") ? ".missing" : "article.notice-card"),
              2L,
              List.of(
                  connector(
                      field,
                      scenario.equals("field-rule") ? ".missing" : "h2.notice-title",
                      scenario.equals("parser-down") ? "return rawValues.getFirst();" : null)));
      var candidate = new Candidate(schema, List.of(rule), List.of(), List.of());
      var request =
          new AnalysisExecute(
              id(),
              project,
              "RECHECK_SOURCE",
              2L,
              null,
              20,
              List.of(new AnalysisSource(source, null, url)),
              candidate,
              null,
              failure(project, source, field, "EMPTY_EXTRACTION"),
              null);
      var storage = new LinkedHashMap<String, byte[]>();
      var finalAnalysis = new FinalAnalysis(null, discovery::verify, artifacts(storage));
      var result = finalAnalysis.execute(id(), request, attempt());
      assertThat(result.purpose()).isEqualTo("RECHECK_SOURCE");
      assertThat(result.candidate().sourceConfigs()).containsExactly(rule);
      var observation = result.sourceResults().getFirst();
      if (scenario.equals("normal")) {
        assertThat(result.status()).isEqualTo("SUCCEEDED");
        assertThat(observation.sampleRef()).isNotNull();
      } else {
        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(observation.error().code())
            .isEqualTo(
                switch (scenario) {
                  case "empty" -> "EMPTY_LIST";
                  case "field-rule" -> "FIELD_EXTRACTION_FAILED";
                  default -> "TECHNICAL_FAILURE";
                });
        if (scenario.equals("parser-down")) {
          assertThat(observation.sampleRef()).isNull();
          assertThat(observation.validationStatus()).isEqualTo("UNVERIFIABLE");
        }
      }
    }
  }

  @Test
  void testsANewSharedListRuleAgainstTheRealPage() throws Exception {
    try (var site = new TestSite(false)) {
      String url = site.url("/briefs");
      String source = id();
      String project = id();
      String field = id();
      var schema = schema(field);
      var config =
          new SourceConfig(
              source,
              navigation(url, ".removed-list"),
              3L,
              List.of(connector(field, "h2.notice-title", null)));
      var generator =
          new SourceCandidateGenerator() {
            @Override
            public SourceCandidate propose(Input input, WorkBudget budget) {
              assertThat(input.repairScope()).isEqualTo("NAVIGATION");
              assertThat(input.firstListDom()).contains("Club fair");
              assertThat(input.previousCandidate().navigation()).isEqualTo(config.navigation());
              return new SourceCandidate(
                  navigation(url, "article.notice-card"), input.previousCandidate().fields());
            }

            @Override
            public List<DetailField> refineDetails(DetailInput input, WorkBudget budget) {
              throw new AssertionError("The shared repair may change only the list rule");
            }
          };
      var parser = new JavaFieldParser();
      var discovery =
          new SourceDiscovery(
              site.access(), generator, (code, raw, budget) -> parser.parse(code, raw));
      var storage = new LinkedHashMap<String, byte[]>();
      var repair =
          new RecoveryAnalysis(
              discovery::proposeRepair,
              discovery::verifyNavigationRepair,
              discovery::verifyRepair,
              artifacts(storage));
      var baseline =
          new RecoveryBaseline(
              project,
              source,
              1L,
              3L,
              List.of(
                  new LatestRecord(Map.of(field, "Club fair")),
                  new LatestRecord(Map.of(field, "Campus shuttle"))),
              null,
              schema,
              config.fieldConnectors());
      var request =
          new AnalysisExecute(
              id(),
              null,
              "REPAIR_NAVIGATION",
              2L,
              null,
              20,
              null,
              new Candidate(null, List.of(config), List.of(), List.of()),
              List.of(baseline),
              new FailureContext(
                  id(),
                  "SOURCE",
                  id(),
                  null,
                  null,
                  List.of(),
                  new MessageError(
                      "NAVIGATION_FAILED",
                      "LIST_NAVIGATION",
                      "Observed issue",
                      Map.of(),
                      null,
                      null)),
              null);
      var result = repair.execute(id(), request, attempt());
      assertThat(result.status()).isEqualTo("SUCCEEDED");
      assertThat(result.candidate().sourceConfigs().getFirst().navigation().itemSelector())
          .isEqualTo("article.notice-card");
      assertThat(result.candidate().sourceConfigs().getFirst().fieldConnectors())
          .isEqualTo(config.fieldConnectors());
      assertThat(storage).containsKey(result.sourceResults().getFirst().sampleRef().key());
    }
  }

  private static Schema schema(String field) {
    return new Schema(
        List.of(new SchemaField(field, "title", "Title", null, 0, "string", false, null)));
  }

  private static FieldConnector connector(String field, String selector, String code) {
    return new FieldConnector(
        field,
        Location.LIST,
        selector,
        new FieldConnector.Extract(FieldConnector.ExtractType.TEXT, null),
        code == null ? null : new FieldConnector.Parser(code),
        null);
  }

  private static Navigation navigation(String url, String selector) {
    return new Navigation(
        url,
        List.of(),
        new ListAccess(AccessMethod.BROWSER, null),
        selector,
        new Pagination(PaginationType.NONE, null, null, null, null, null, null, null));
  }

  private static FailureContext failure(String project, String source, String field, String code) {
    return new FailureContext(
        id(),
        "PROJECT_SOURCE",
        null,
        project,
        source,
        List.of(field),
        new MessageError(code, "EXTRACTION", "Observed issue", Map.of(), null, null));
  }

  private static AnalysisArtifacts artifacts(Map<String, byte[]> storage) {
    return new AnalysisArtifacts(
        "test-bucket", storage::get, (key, mime, bytes) -> storage.put(key, bytes));
  }

  private static AttemptContext attempt() {
    var attempt = mock(AttemptContext.class);
    when(attempt.id()).thenReturn(UUID.randomUUID());
    when(attempt.now()).thenAnswer(call -> Instant.now());
    when(attempt.workDeadline()).thenReturn(Instant.now().plusSeconds(20));
    return attempt;
  }

  private static String id() {
    return UUID.randomUUID().toString();
  }

  @Test
  void connectorRepairShouldReturnTheApprovedHttpListRule() throws Exception {
    try (var site = new TestSite(false)) {
      String url = site.url("/briefs");
      String source = id(), project = id(), field = id();
      var old =
          new Navigation(
              url,
              List.of(),
              new ListAccess(AccessMethod.HTTP, null),
              "article.notice-card",
              navigation(url, "article.notice-card").pagination());
      var config = new SourceConfig(source, old, 3L, List.of(connector(field, ".removed", null)));
      var schema = schema(field);
      var generator =
          new SourceCandidateGenerator() {
            @Override
            public SourceCandidate propose(Input input, WorkBudget budget) {
              return new SourceCandidate(
                  old,
                  List.of(
                      new SourceCandidate.Field(
                          "Title",
                          com.weavo.extraction.FieldValueConverter.Type.STRING,
                          false,
                          "Visible title",
                          connector(field, "h2.notice-title", null))));
            }

            @Override
            public List<DetailField> refineDetails(DetailInput input, WorkBudget budget) {
              throw new AssertionError("No detail fields");
            }
          };
      var discovery =
          new SourceDiscovery(
              site.access(),
              generator,
              (code, fields, budget) -> {
                throw new AssertionError("No parser");
              });
      var repair =
          new RecoveryAnalysis(
              discovery::proposeRepair,
              discovery::verifyNavigationRepair,
              discovery::verifyRepair,
              artifacts(new LinkedHashMap<>()));
      var baseline =
          new RecoveryBaseline(
              project,
              source,
              1L,
              3L,
              List.of(new LatestRecord(Map.of(field, "Club fair"))),
              null,
              schema,
              config.fieldConnectors());
      var request =
          new AnalysisExecute(
              id(),
              project,
              "REPAIR_CONNECTOR",
              2L,
              null,
              20,
              null,
              new Candidate(schema, List.of(config), List.of(), List.of()),
              List.of(baseline),
              failure(project, source, field, "FIELD_EXTRACTION_FAILED"),
              null);
      var result = repair.execute(id(), request, attempt());
      assertThat(result.status()).isEqualTo("SUCCEEDED");
      assertThat(result.candidate().sourceConfigs().getFirst().navigation().listAccess().method())
          .isEqualTo(AccessMethod.HTTP);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void usesRecordsFromTheNextPageForSharedRecovery(boolean withDetail) throws Exception {
    try (var site = new TestSite(false)) {
      String url = site.url("/bulletins");
      String source = id(), project = id(), field = id();
      String body = id();
      var paging =
          new Pagination(PaginationType.NEXT_LINK, "a.next", "href", null, null, null, null, null);
      var old =
          new Navigation(
              url, List.of(), new ListAccess(AccessMethod.BROWSER, null), ".removed-list", paging);
      var updated = new Navigation(url, List.of(), old.listAccess(), "article.notice-card", paging);
      var titleRule = connector(field, "h2.notice-title", null);
      var definitions = new java.util.ArrayList<>(schema(field).fields());
      var fieldRules = new java.util.ArrayList<>(List.of(titleRule));
      if (withDetail) {
        definitions.add(new SchemaField(body, "body", "Body", null, 1, "string", false, null));
        var detail =
            new FieldConnector.DetailNavigation(
                new FieldConnector.DetailAccess(FieldConnector.DetailAccessMethod.BROWSER, ".body"),
                new FieldConnector.DetailOpen(
                    FieldConnector.OpenType.LINK,
                    "a.notice-details",
                    "href",
                    FieldConnector.Target.CURRENT_TAB),
                new FieldConnector.DetailReturn(
                    FieldConnector.ReturnType.HISTORY_BACK, "main", null));
        fieldRules.add(
            new FieldConnector(body, Location.DETAIL, ".body", titleRule.extract(), null, detail));
      }
      var config = new SourceConfig(source, old, 3L, fieldRules);
      var schema = new Schema(definitions);
      var generator =
          new SourceCandidateGenerator() {
            @Override
            public SourceCandidate propose(Input input, WorkBudget budget) {
              return new SourceCandidate(updated, input.previousCandidate().fields());
            }

            @Override
            public List<DetailField> refineDetails(DetailInput input, WorkBudget budget) {
              throw new AssertionError("No detail fields");
            }
          };
      var discovery =
          new SourceDiscovery(
              site.access(),
              generator,
              (code, fields, budget) -> {
                throw new AssertionError("No parser");
              });
      var repair =
          new RecoveryAnalysis(
              discovery::proposeRepair,
              discovery::verifyNavigationRepair,
              discovery::verifyRepair,
              artifacts(new LinkedHashMap<>()));
      var records =
          withDetail
              ? List.of(
                  new LatestRecord(Map.of(field, "Scholarship applications", body, "Body 1")),
                  new LatestRecord(Map.of(field, "Library hours", body, "Body 2")),
                  new LatestRecord(Map.of(field, "Exam timetable", body, "Body 5")))
              : List.of(
                  new LatestRecord(Map.of(field, "Scholarship applications")),
                  new LatestRecord(Map.of(field, "Library hours")),
                  new LatestRecord(Map.of(field, "Exam timetable")));
      var baseline =
          new RecoveryBaseline(
              project, source, 1L, 3L, records, null, schema, config.fieldConnectors());
      var request =
          new AnalysisExecute(
              id(),
              null,
              "REPAIR_NAVIGATION",
              2L,
              null,
              20,
              null,
              new Candidate(null, List.of(config), List.of(), List.of()),
              List.of(baseline),
              new FailureContext(
                  id(),
                  "SOURCE",
                  id(),
                  null,
                  null,
                  List.of(),
                  new MessageError(
                      "NAVIGATION_FAILED", "LIST_NAVIGATION", "Issue", Map.of(), null, null)),
              null);
      var result = repair.execute(id(), request, attempt());
      assertThat(site.nextRequests()).isPositive();
      assertThat(result.status()).as(String.valueOf(result.error())).isEqualTo("SUCCEEDED");
    }
  }

  @Test
  void onePageWithNoNextLinkIsANormalSuccessfulRecheck() throws Exception {
    try (var site = new TestSite(false)) {
      String url = site.url("/briefs");
      var nav =
          new Navigation(
              url,
              List.of(),
              new ListAccess(AccessMethod.HTTP, null),
              "article.notice-card",
              new Pagination(
                  PaginationType.NEXT_LINK, "a.next", "href", null, null, null, null, null));
      var result = recheck(site, nav, null, noParser());
      assertThat(result.status()).as(String.valueOf(result.error())).isEqualTo("SUCCEEDED");
    }
  }

  @Test
  void parserOutageDuringHttpProbeIsStillTechnicalFailure() throws Exception {
    try (var site = new TestSite(false)) {
      String url = site.url("/briefs");
      var nav =
          new Navigation(
              url,
              List.of(),
              new ListAccess(AccessMethod.HTTP, null),
              "article.notice-card",
              navigation(url, "article.notice-card").pagination());
      var calls = new java.util.concurrent.atomic.AtomicInteger();
      var parser = new JavaFieldParser();
      var result =
          recheck(
              site,
              nav,
              "return rawValues.getFirst();",
              (code, raw, budget) -> {
                if (calls.incrementAndGet() > 2) {
                  throw new FieldValueProcessor.ParserUnavailable(
                      "TEST_EXECUTOR_DOWN_DURING_HTTP_CHECK");
                }
                return parser.parse(code, raw);
              });
      assertThat(calls.get()).isGreaterThan(2);
      assertThat(result.sourceResults().getFirst().error().code()).isEqualTo("TECHNICAL_FAILURE");
      assertThat(result.sourceResults().getFirst().error().stage()).isEqualTo("PARSER_CALL");
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void sharedRecoveryFindsAllRecordsAndStopsBeforeTheFourthSegment(boolean cumulative)
      throws Exception {
    var addr = java.net.InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
    var server =
        com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress(addr, 0), 0);
    var pageThreeVisits = new java.util.concurrent.atomic.AtomicInteger();
    var pageFourVisits = new java.util.concurrent.atomic.AtomicInteger();
    server.createContext(
        "/",
        ex -> {
          try (ex) {
            String path = ex.getRequestURI().getPath();
            if (path.equals("/robots.txt")) {
              ex.sendResponseHeaders(404, -1);
              return;
            }
            int page = Integer.parseInt(path.substring("/page-".length()));
            if (page == 3) pageThreeVisits.incrementAndGet();
            if (page == 4) pageFourVisits.incrementAndGet();
            String next = page < 4 ? "<a class=next href=/page-" + (page + 1) + ">Next</a>" : "";
            if (cumulative && page == 1) {
              next =
                  """
                  <button class=next onclick="
                    const n = document.querySelectorAll('article').length + 1;
                    document.querySelector('main').insertAdjacentHTML('afterbegin',
                      '<article><h2>Record ' + n + '</h2></article>');
                    if (n === 4) this.remove();
                  ">More</button>
                  """;
            }
            String document =
                "<main><article><h2>Record " + page + "</h2></article>" + next + "</main>";
            var bytes = document.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "text/html;charset=utf-8");
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
          }
        });
    server.start();
    try {
      String url = "http://fixture.example:" + server.getAddress().getPort() + "/page-1";
      String project = id(), source = id(), field = id();
      var paging =
          cumulative
              ? new Pagination(
                  PaginationType.LOAD_MORE, "button.next", null, "article", null, null, null, null)
              : new Pagination(
                  PaginationType.NEXT_LINK, "a.next", "href", null, null, null, null, null);
      var access = new ListAccess(AccessMethod.BROWSER, null);
      var old = new Navigation(url, List.of(), access, ".removed", paging);
      var repaired = new Navigation(url, List.of(), access, "article", paging);
      var config = new SourceConfig(source, old, 3L, List.of(connector(field, "h2", null)));
      var baseline =
          new RecoveryBaseline(
              project,
              source,
              1L,
              3L,
              java.util.stream.IntStream.rangeClosed(1, 3)
                  .mapToObj(n -> new LatestRecord(Map.of(field, (Object) ("Record " + n))))
                  .toList(),
              null,
              schema(field),
              config.fieldConnectors());
      var site = new SiteAccess((uri, budget) -> () -> {}, host -> List.of(addr));
      var discovery = new SourceDiscovery(site, mock(SourceCandidateGenerator.class), noParser());
      var storage = new LinkedHashMap<String, byte[]>();
      var recovery =
          new RecoveryAnalysis(
              (approved, previous, failure, purpose, shared, attempt) ->
                  new SourceCandidate(repaired, approved.fields()),
              discovery::verifyNavigationRepair,
              discovery::verifyRepair,
              artifacts(storage));
      var context =
          new FailureContext(
              id(),
              "SOURCE",
              id(),
              null,
              null,
              List.of(),
              new MessageError(
                  "NAVIGATION_FAILED", "LIST_NAVIGATION", "Observed", Map.of(), null, null));
      var request =
          new AnalysisExecute(
              id(),
              null,
              "REPAIR_NAVIGATION",
              2L,
              null,
              20,
              null,
              new Candidate(null, List.of(config), List.of(), List.of()),
              List.of(baseline),
              context,
              null);
      var result = recovery.execute(id(), request, attempt());
      assertThat(result.status())
          .as("Page three requests=%s; error=%s", pageThreeVisits.get(), result.error())
          .isEqualTo("SUCCEEDED");
      if (cumulative) {
        var sample = result.sourceResults().getFirst().sampleRef();
        assertThat(sample).isNotNull();
        assertThat(new String(storage.get(sample.key()), java.nio.charset.StandardCharsets.UTF_8))
            .contains("Record 3")
            .doesNotContain("Record 4");
      } else {
        assertThat(pageThreeVisits.get()).isPositive();
        assertThat(pageFourVisits.get()).isZero();
      }
    } finally {
      server.stop(0);
    }
  }

  private static AnalysisCompleted recheck(
      TestSite site, Navigation nav, String parser, SourceDiscovery.ParserExecutor runner)
      throws Exception {
    String project = id(), source = id(), field = id();
    var config =
        new SourceConfig(source, nav, 1L, List.of(connector(field, "h2.notice-title", parser)));
    var request =
        new AnalysisExecute(
            id(),
            project,
            "RECHECK_SOURCE",
            1L,
            null,
            20,
            List.of(new AnalysisSource(source, null, nav.listUrl())),
            new Candidate(schema(field), List.of(config), List.of(), List.of()),
            null,
            failure(project, source, field, "EMPTY_EXTRACTION"),
            null);
    var discovery =
        new SourceDiscovery(site.access(), mock(SourceCandidateGenerator.class), runner);
    var finalAnalysis =
        new FinalAnalysis(null, discovery::verify, artifacts(new LinkedHashMap<>()));
    return finalAnalysis.execute(id(), request, attempt());
  }

  private static SourceDiscovery.ParserExecutor noParser() {
    return (code, values, budget) -> {
      throw new AssertionError("No parser requested");
    };
  }
}
