package com.weavo.analysis.source.application;

import com.weavo.analysis.source.application.SourceCandidateGenerator.DetailField;
import com.weavo.analysis.source.application.SourceCandidateGenerator.DetailInput;
import com.weavo.analysis.source.application.SourceCandidateGenerator.DetailSample;
import com.weavo.analysis.source.application.SourceCandidateGenerator.DetailTarget;
import com.weavo.extraction.FieldExtractor;
import com.weavo.extraction.FieldValueProcessor;
import com.weavo.extraction.HtmlScope;
import com.weavo.siteaccess.BrowserList;
import com.weavo.siteaccess.BrowserSession;
import com.weavo.siteaccess.BrowserTab;
import com.weavo.siteaccess.BrowserTab.DetailSnapshot;
import com.weavo.siteaccess.ListNavigation;
import com.weavo.siteaccess.SiteAccess;
import com.weavo.siteaccess.SiteAccess.PageSnapshot;
import com.weavo.siteaccess.SiteAccessException;
import com.weavo.siteaccess.SiteSession;
import com.weavo.siteaccess.WorkBudget;
import com.weavo.siteaccess.rule.FieldConnector;
import com.weavo.siteaccess.rule.FieldConnector.DetailNavigation;
import com.weavo.siteaccess.rule.FieldConnector.DetailOpen;
import com.weavo.siteaccess.rule.FieldConnector.DetailReturn;
import com.weavo.siteaccess.rule.FieldConnector.ExtractType;
import com.weavo.siteaccess.rule.FieldConnector.Location;
import com.weavo.siteaccess.rule.FieldConnector.OpenType;
import com.weavo.siteaccess.rule.FieldConnector.Parser;
import com.weavo.siteaccess.rule.FieldConnector.ReturnType;
import com.weavo.siteaccess.rule.FieldConnector.Target;
import com.weavo.siteaccess.rule.Navigation;
import com.weavo.siteaccess.rule.Navigation.AccessMethod;
import com.weavo.siteaccess.rule.Navigation.PaginationType;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Function;
import org.jsoup.Jsoup;
import org.jsoup.select.Selector.SelectorParseException;

/** Generates a source candidate and proves it against the same browser rules used by collection. */
public final class SourceAnalyzer {
  private static final int DETAIL_SAMPLE_LIMIT = 3;

  private final SiteAccess sites;
  private final FieldValueProcessor fields;
  private final SourceCandidateGenerator generator;

  public SourceAnalyzer(
      SiteAccess sites, FieldValueProcessor fields, SourceCandidateGenerator generator) {
    this.sites = sites;
    this.fields = fields;
    this.generator = generator;
  }

  public Result analyze(String url, String purpose, WorkBudget budget) throws InterruptedException {
    Failure failure = null;
    Map<String, String> observedScreens = new LinkedHashMap<>();
    try (var browser = sites.open(budget).openBrowser();
        var tab = browser.newTab()) {
      var initial = tab.navigate(url);
      SourceCandidate previous = null;
      while (true) {
        budget.check();
        try {
          previous =
              generator.propose(
                  new SourceCandidateGenerator.Input(
                      url, purpose, initial.html(), previous, failure, Map.copyOf(observedScreens)),
                  budget);
          budget.check();
          if (previous == null) {
            return new Result(
                null,
                List.of(),
                failure == null ? new Failure("CANDIDATE", null, "NO_PROPOSAL") : failure);
          }
          var candidate = browserCandidate(previous, url);
          return validateDiscoveredCandidate(
              browser, tab, candidate, budget, observedScreens, purpose);
        } catch (SourceCandidateGenerator.Unavailable error) {
          return new Result(null, List.of(), new Failure("LLM_CALL", null, error.getMessage()));
        } catch (FieldValueProcessor.ParserUnavailable error) {
          return new Result(null, List.of(), new Failure("PARSER_CALL", null, error.getMessage()));
        } catch (SourceCandidateGenerator.InvalidPagination error) {
          failure = new Failure("LIST_NAVIGATION", null, error.getMessage());
        } catch (InvalidCandidate error) {
          failure = error.failure();
        } catch (CancellationException error) {
          throw error;
        } catch (IllegalArgumentException | IllegalStateException error) {
          failure = new Failure("CANDIDATE", null, "INVALID_CANDIDATE");
        } catch (SiteAccessException error) {
          if (!canCorrect(error.kind())) {
            return failed(error);
          }
          failure = new Failure("NAVIGATION", null, error.kind().name());
        }
      }
    } catch (SiteAccessException error) {
      if (error.kind() == SiteAccessException.Kind.WORK_LIMIT && failure != null) {
        return new Result(
            null, List.of(), new Failure("TIME_LIMIT", failure.candidateKey(), failure.reason()));
      }
      return failed(error);
    }
  }

  /** Proposes exactly one repair from the current browser and the previous failed proposal. */
  public SourceCandidate proposeRepair(
      SourceCandidate approved,
      SourceCandidate previous,
      Failure failure,
      String purpose,
      boolean sharedNavigation,
      WorkBudget budget)
      throws InterruptedException {
    var rule = approved.navigation();
    try (var browser = sites.open(budget).openBrowser();
        var tab = browser.newTab()) {
      var first = sharedNavigation ? tab.navigate(rule.listUrl()) : openList(tab, rule);
      return generator.propose(
          new SourceCandidateGenerator.Input(
              rule.listUrl(),
              purpose,
              first.html(),
              previous,
              failure,
              Map.of(),
              sharedNavigation ? "NAVIGATION" : "CONNECTOR"),
          budget);
    }
  }

  /** Replays mapped rules, records field evidence and then probes the optional HTTP list path. */
  public Verification verify(SourceCandidate configured, WorkBudget budget) {
    return inspect(configured, budget, null, null, null).verification();
  }

  public Verification verifyNavigationRepair(
      SourceCandidate configured, Function<Sample, RecoveryMatch> comparison, WorkBudget budget) {
    return inspect(configured, budget, null, null, comparison).verification();
  }

  public RepairCheck verifyRepair(
      SourceCandidate configured,
      WorkBudget budget,
      String purpose,
      Set<String> repairedFields,
      Function<Sample, RecoveryMatch> comparison) {
    return inspect(configured, budget, purpose, Set.copyOf(repairedFields), comparison);
  }

  private RepairCheck inspect(
      SourceCandidate configured,
      WorkBudget budget,
      String purpose,
      Set<String> repairedFields,
      Function<Sample, RecoveryMatch> comparison) {
    var candidate = browserCandidate(configured, configured.navigation().listUrl());
    var capture = new Capture(true);
    capture.repairFields = repairedFields;
    capture.comparison = comparison;
    var session = sites.open(budget);
    try (var browser = session.openBrowser();
        var tab = browser.newTab()) {
      candidate =
          validateWithRecapture(
                  browser, tab, candidate, budget, new LinkedHashMap<>(), capture, purpose)
              .candidate();
      var rule = candidate.navigation();
      if (httpEquivalent(session, rule, capture, budget)) {
        rule =
            new Navigation(
                rule.listUrl(),
                rule.initialActions(),
                new Navigation.ListAccess(AccessMethod.HTTP, null),
                rule.itemSelector(),
                rule.pagination());
      }
      return new RepairCheck(candidate, new Verification(rule, List.copyOf(capture.samples), null));
    } catch (InvalidCandidate error) {
      return new RepairCheck(
          null, new Verification(null, List.copyOf(capture.samples), error.failure()));
    } catch (FieldValueProcessor.ParserUnavailable error) {
      return new RepairCheck(
          null,
          new Verification(
              null,
              List.copyOf(capture.samples),
              new Failure("PARSER_CALL", null, error.getMessage())));
    } catch (SiteAccessException error) {
      var failure = failed(error).failure();
      return new RepairCheck(null, new Verification(null, List.copyOf(capture.samples), failure));
    } catch (IllegalArgumentException | IllegalStateException error) {
      return new RepairCheck(
          null,
          new Verification(
              null,
              List.copyOf(capture.samples),
              new Failure("CANDIDATE", null, "INVALID_CANDIDATE")));
    }
  }

  private boolean httpEquivalent(
      SiteSession session, Navigation rule, Capture capture, WorkBudget budget) {
    var probe = capture.httpProbe;
    if (probe == null) {
      return false;
    }
    try {
      var movement = new ListNavigation(rule.pagination());
      Map<ListFieldInput, FieldValueProcessor.Result> parsed = new HashMap<>();
      String url = rule.listUrl();
      int pageCount = capture.httpPages.size();
      for (int index = 0; index < pageCount; index++) {
        if (url == null) {
          return false;
        }
        var page = session.fetchHtml(url);
        var document = HtmlScope.parse(page.html(), page.url().toString());
        var actual = listEvidence(page.url(), document.select(rule.itemSelector()), probe);
        if (!sameList(capture.httpPages.get(index), actual, probe.fields(), parsed, budget)) {
          return false;
        }
        if (index + 1 < pageCount || pageCount == 1) {
          url = movement.nextUrl(document);
        }
      }
      return pageCount > 1 || url == null;
    } catch (SiteAccessException error) {
      if (error.kind() == SiteAccessException.Kind.CANCELLED) {
        throw new CancellationException("Final verification was cancelled");
      }
      if (error.kind() == SiteAccessException.Kind.ACCESS_BLOCKED
          || error.kind() == SiteAccessException.Kind.ROBOTS_DENIED
          || error.kind() == SiteAccessException.Kind.INVALID_URL) {
        throw error;
      }
      return false;
    } catch (InvalidCandidate | IllegalArgumentException failure) {
      return false;
    }
  }

  private boolean sameList(
      ListEvidence expected,
      ListEvidence actual,
      List<SourceCandidate.Field> listFields,
      Map<ListFieldInput, FieldValueProcessor.Result> parsed,
      WorkBudget budget) {
    if (!expected.url().equals(actual.url()) || expected.items().size() != actual.items().size()) {
      return false;
    }
    for (int index = 0; index < expected.items().size(); index++) {
      budget.check();
      var browser = expected.items().get(index);
      var http = actual.items().get(index);
      if (!browser.detailLinks().equals(http.detailLinks())
          || browser.detailLinks().stream().anyMatch(Objects::isNull)) {
        return false;
      }
      for (int fieldIndex = 0; fieldIndex < listFields.size(); fieldIndex++) {
        var field = listFields.get(fieldIndex);
        var before = probeValue(field, browser.extractions().get(fieldIndex), parsed);
        var after = probeValue(field, http.extractions().get(fieldIndex), parsed);
        if (before.failure() != null
            || after.failure() != null
            || !Objects.equals(before.value(), after.value())) {
          return false;
        }
      }
    }
    return true;
  }

  private FieldValueProcessor.Result probeValue(
      SourceCandidate.Field field,
      FieldExtractor.Result extraction,
      Map<ListFieldInput, FieldValueProcessor.Result> parsed) {
    // Both paths use the same deterministic parser for identical inputs during this probe.
    return parsed.computeIfAbsent(
        new ListFieldInput(field, extraction), key -> processField(key.field(), key.extraction()));
  }

  private static boolean canCorrect(SiteAccessException.Kind kind) {
    return switch (kind) {
      case INVALID_URL, BROWSER_FAILED, BROWSER_TIMEOUT, REDIRECT_LIMIT -> true;
      default -> false;
    };
  }

  private static Result failed(SiteAccessException error) {
    if (error.kind() == SiteAccessException.Kind.CANCELLED) {
      throw new CancellationException("Source analysis was cancelled");
    }
    String stage =
        switch (error.kind()) {
          case WORK_LIMIT -> "TIME_LIMIT";
          case LIST_CHANGED -> "DETAIL_RETURN";
          default -> "ACCESS";
        };
    return new Result(null, List.of(), new Failure(stage, null, error.kind().name()));
  }

  private static SourceCandidate browserCandidate(SourceCandidate generated, String requestedUrl) {
    var rule = generated.navigation();
    if (!Navigation.normalizedListUrl(requestedUrl)
        .equals(Navigation.normalizedListUrl(rule.listUrl()))) {
      throw invalid("LIST", null, "LIST_URL_CHANGED");
    }
    return new SourceCandidate(
        new Navigation(
            requestedUrl,
            rule.initialActions(),
            new Navigation.ListAccess(AccessMethod.BROWSER, rule.listAccess().waitSelector()),
            rule.itemSelector(),
            rule.pagination()),
        generated.fields());
  }

  private Result validateDiscoveredCandidate(
      BrowserSession browser,
      BrowserTab tab,
      SourceCandidate candidate,
      WorkBudget budget,
      Map<String, String> observedScreens,
      String purpose) {
    var preferred = preferNewDetailTabs(candidate);
    try {
      return validateWithRecapture(
          browser, tab, preferred, budget, observedScreens, new Capture(false), purpose);
    } catch (SiteAccessException failure) {
      if (preferred == candidate
          || (failure.kind() != SiteAccessException.Kind.BROWSER_FAILED
              && failure.kind() != SiteAccessException.Kind.BROWSER_TIMEOUT)
          || budget.remainingWhileWaiting().isZero()) {
        throw failure;
      }
      observedScreens.clear();
      return validateWithRecapture(
          browser, tab, candidate, budget, observedScreens, new Capture(false), purpose);
    }
  }

  private static SourceCandidate preferNewDetailTabs(SourceCandidate candidate) {
    var updated = new ArrayList<SourceCandidate.Field>();
    boolean changed = false;
    for (var field : candidate.fields()) {
      var connector = field.connector();
      var navigation = connector.detailNavigation();
      if (navigation == null
          || navigation.open().type() != OpenType.LINK
          || navigation.open().target() != Target.CURRENT_TAB) {
        updated.add(field);
        continue;
      }
      var open = navigation.open();
      var inNewTab =
          new DetailNavigation(
              navigation.access(),
              new DetailOpen(OpenType.LINK, open.selector(), open.urlAttribute(), Target.NEW_TAB),
              new DetailReturn(ReturnType.CLOSE_TAB, navigation.returnRule().waitSelector(), null));
      var connectorInNewTab =
          new FieldConnector(
              connector.fieldId(),
              connector.location(),
              connector.selector(),
              connector.extract(),
              connector.parser(),
              inNewTab);
      updated.add(
          new SourceCandidate.Field(
              field.name(), field.type(), field.nullable(), field.reason(), connectorInNewTab));
      changed = true;
    }
    return changed ? new SourceCandidate(candidate.navigation(), updated) : candidate;
  }

  private Result validateWithRecapture(
      BrowserSession browser,
      BrowserTab tab,
      SourceCandidate candidate,
      WorkBudget budget,
      Map<String, String> observedScreens,
      Capture capture,
      String purpose) {
    try {
      return validate(browser, tab, candidate, budget, observedScreens, capture, purpose);
    } catch (SiteAccessException changed) {
      if (changed.kind() != SiteAccessException.Kind.LIST_CHANGED) {
        throw changed;
      }
      capture.clear();
      // Recovery uses a stateful baseline. A fresh recovery attempt recreates its comparison.
      if (capture.comparison != null || budget.remainingWhileWaiting().isZero()) {
        throw changed;
      }
      observedScreens.clear();
      try {
        return validate(browser, tab, candidate, budget, observedScreens, capture, purpose);
      } catch (SiteAccessException retry) {
        if (retry.kind() == SiteAccessException.Kind.LIST_CHANGED) {
          capture.clear();
        }
        throw retry;
      }
    }
  }

  private Result validate(
      BrowserSession browser,
      BrowserTab tab,
      SourceCandidate candidate,
      WorkBudget budget,
      Map<String, String> observedScreens,
      Capture capture,
      String discoveryPurpose) {
    var rule = candidate.navigation();
    var firstPage = openList(tab, rule);
    var first = checkedList(tab, firstPage, rule.itemSelector());
    var firstItems = first.document().select(rule.itemSelector());
    if (firstItems.isEmpty()) {
      throw invalid("LIST", null, "NO_LIST_ITEMS");
    }

    if (rule.pagination().type() == PaginationType.URL_TEMPLATE) {
      verifyTemplateOrigin(browser, rule, first);
    }

    var detailFields = detailFields(candidate, null);
    var listFields = listConnectors(candidate);
    var detailRefinement =
        capture.repairFields == null ? detailFields : detailFields(candidate, capture.repairFields);
    if (capture.comparison == null && detailFields.size() > DETAIL_SAMPLE_LIMIT) {
      throw invalid("DETAIL_NAVIGATION", null, "DETAIL_SAMPLE_LIMIT_EXCEEDED");
    }
    int limit =
        capture.comparison != null
            ? firstItems.size()
            : Math.min(
                firstItems.size(),
                detailFields.isEmpty() ? 50 : DETAIL_SAMPLE_LIMIT / detailFields.size());
    var samples = new ArrayList<Map<String, Object>>();
    var current = first;
    for (int index = 0; index < limit; index++) {
      budget.check();
      var row = new RowEvidence();
      try {
        row.values.putAll(listValues(candidate, firstItems.get(index), row.fields));
        Map<DetailNavigation, DetailSnapshot> detailSamples = Map.of();
        if (index == 0 && discoveryPurpose != null && !detailRefinement.isEmpty()) {
          var refined =
              refineDetails(
                  tab,
                  candidate,
                  discoveryPurpose,
                  first,
                  detailRefinement,
                  listFields,
                  observedScreens,
                  budget);
          candidate = refined.candidate();
          detailFields = detailFields(candidate, null);
          detailSamples = refined.details();
          current = refined.list();
        }
        current =
            readDetails(
                tab,
                new ListRow(first, current, firstItems, index, rule.itemSelector()),
                detailFields,
                listFields,
                detailSamples,
                observedScreens,
                row);
        if (capture.comparison == null) {
          samples.add(Collections.unmodifiableMap(row.values));
        }
      } catch (InvalidCandidate failure) {
        if (!row.fields.isEmpty()) {
          capture.samples.add(row.sample(false));
        }
        throw failure;
      }
      capture.observe(row.sample(true));
      if (capture.recovered) {
        break;
      }
    }

    if (capture.verifyHttp) {
      capture.httpProbe = httpProbe(candidate);
      capture.observeList(firstPage.url(), firstItems);
    }
    verifyNextPage(
        tab,
        candidate,
        firstItems,
        current,
        budget,
        observedScreens,
        capture,
        discoveryPurpose == null || capture.repairFields != null);
    return new Result(candidate, List.copyOf(samples), null);
  }

  private BrowserList readDetails(
      BrowserTab tab,
      ListRow list,
      Map<DetailNavigation, List<SourceCandidate.Field>> detailFields,
      List<FieldConnector> listFields,
      Map<DetailNavigation, DetailSnapshot> opened,
      Map<String, String> observedScreens,
      RowEvidence row) {
    var current = list.current();
    for (var entry : detailFields.entrySet()) {
      var rule = entry.getKey();
      var detail = opened.get(rule);
      if (detail == null) {
        detail =
            tab.openDetail(
                current.reselect(list.selector(), list.index(), list.items(), rule, listFields),
                rule);
      }
      if (detail.directUrl() != null && !detail.directUrl().equals(list.original().page().url())) {
        row.links.add(detail.directUrl().toString());
      }
      observedScreens.put("DETAIL", detail.page().html());
      var scope = HtmlScope.parse(detail.page().html(), detail.page().url().toString());
      for (var field : entry.getValue()) {
        row.values.put(field.connector().fieldId(), extract(field, scope, row.fields));
      }
      if (!opened.containsKey(rule)) {
        current =
            restoreList(
                tab,
                list.original(),
                list.selector(),
                list.index(),
                list.items(),
                rule,
                listFields);
      }
    }
    return current;
  }

  private static List<FieldConnector> listConnectors(SourceCandidate candidate) {
    return candidate.fields().stream()
        .map(SourceCandidate.Field::connector)
        .filter(field -> field.location() == Location.LIST)
        .toList();
  }

  private static Map<DetailNavigation, List<SourceCandidate.Field>> detailFields(
      SourceCandidate candidate, Set<String> fieldIds) {
    Map<DetailNavigation, List<SourceCandidate.Field>> fields = new LinkedHashMap<>();
    for (var field : candidate.fields()) {
      if (field.connector().location() == Location.DETAIL
          && (fieldIds == null || fieldIds.contains(field.connector().fieldId()))) {
        fields
            .computeIfAbsent(field.connector().detailNavigation(), rule -> new ArrayList<>())
            .add(field);
      }
    }
    return fields;
  }

  private RefinedDetails refineDetails(
      BrowserTab tab,
      SourceCandidate candidate,
      String purpose,
      BrowserList first,
      Map<DetailNavigation, List<SourceCandidate.Field>> fields,
      List<FieldConnector> listFields,
      Map<String, String> observedScreens,
      WorkBudget budget) {
    String itemSelector = candidate.navigation().itemSelector();
    var firstItems = first.document().select(itemSelector);
    var samples = new ArrayList<DetailSample>();
    Map<DetailNavigation, DetailSnapshot> snapshots = new LinkedHashMap<>();
    var current = first;
    for (var entry : fields.entrySet()) {
      budget.check();
      var rule = entry.getKey();
      var detail =
          tab.openDetail(current.reselect(itemSelector, 0, firstItems, rule, listFields), rule);
      var html = detail.page().html();
      observedScreens.put("DETAIL", html);
      snapshots.put(rule, detail);
      samples.add(
          new DetailSample(
              html,
              entry.getValue().stream()
                  .map(field ->
                      new DetailTarget(
                          field.connector().fieldId(),
                          field.name(),
                          field.type().name(),
                          field.nullable(),
                          field.reason()))
                  .toList()));
      current = restoreList(tab, first, itemSelector, 0, firstItems, rule, listFields);
    }
    var proposals = generator.refineDetails(new DetailInput(purpose, List.copyOf(samples)), budget);
    budget.check();
    Map<String, DetailField> byId = new LinkedHashMap<>();
    for (var proposal : proposals) {
      if (byId.putIfAbsent(proposal.fieldId(), proposal) != null) {
        throw invalid("EXTRACTION", proposal.fieldId(), "DUPLICATE_DETAIL_FIELD");
      }
    }
    var updated = new ArrayList<SourceCandidate.Field>();
    for (var field : candidate.fields()) {
      var connector = field.connector();
      if (connector.location() != Location.DETAIL
          || fields.getOrDefault(connector.detailNavigation(), List.of()).stream()
              .noneMatch(target -> target.connector().fieldId().equals(connector.fieldId()))) {
        updated.add(field);
        continue;
      }
      var proposal = byId.remove(connector.fieldId());
      if (proposal == null) {
        throw invalid("EXTRACTION", connector.fieldId(), "DETAIL_FIELD_NOT_REFINED");
      }
      var scoped =
          new FieldConnector(
              connector.fieldId(),
              Location.DETAIL,
              proposal.selector(),
              proposal.extract(),
              proposal.parserCode() == null ? null : new Parser(proposal.parserCode()),
              connector.detailNavigation());
      var evidence = snapshots.get(connector.detailNavigation());
      if (scoped.extract().type() == ExtractType.TEXT
          && selectsPageRoot(evidence.page().html(), scoped.selector())) {
        throw invalid("EXTRACTION", connector.fieldId(), "DETAIL_SELECTOR_MATCHES_PAGE_ROOT");
      }
      updated.add(
          new SourceCandidate.Field(
              field.name(), field.type(), field.nullable(), field.reason(), scoped));
    }
    if (!byId.isEmpty()) {
      throw invalid("EXTRACTION", byId.keySet().iterator().next(), "UNKNOWN_DETAIL_FIELD");
    }
    return new RefinedDetails(
        new SourceCandidate(candidate.navigation(), updated), current, Map.copyOf(snapshots));
  }

  private static boolean selectsPageRoot(String html, String selector) {
    try {
      return Jsoup.parse(html).select(selector).stream()
          .anyMatch(element ->
              element.normalName().equals("html") || element.normalName().equals("body"));
    } catch (SelectorParseException ignored) {
      // The normal field extractor reports the invalid selector and captures its evidence.
      return false;
    }
  }

  private static BrowserList restoreList(
      BrowserTab tab,
      BrowserList first,
      String selector,
      int index,
      List<HtmlScope> items,
      DetailNavigation rule,
      List<FieldConnector> listFields) {
    var returned = tab.returnToList(rule);
    if (!first.page().url().equals(returned.url())) {
      throw invalid("DETAIL_RETURN", null, "LIST_URL_CHANGED");
    }
    var list = checkedList(tab, returned, selector);
    list.reselect(selector, index, items, rule, listFields);
    return list;
  }

  private static PageSnapshot openList(BrowserTab tab, Navigation rule) {
    String wait = rule.listAccess().waitSelector();
    var page = tab.navigate(rule.listUrl(), rule.initialActions().isEmpty() ? wait : null);
    for (var action : rule.initialActions()) {
      page = tab.clickList(action.selector(), action.waitSelector(), null);
    }
    return !rule.initialActions().isEmpty() && wait != null ? tab.awaitList(wait) : page;
  }

  private static BrowserList checkedList(BrowserTab tab, PageSnapshot page, String selector) {
    var list = BrowserList.capture(tab, page, selector);
    BrowserList.verifyItems(list.document().select(selector), list.markup());
    return list;
  }

  private static void verifyTemplateOrigin(
      BrowserSession browser, Navigation rule, BrowserList first) {
    var pagination = rule.pagination();
    String expanded = pagination.urlTemplate().replace("{value}", pagination.start().toString());
    String actual = Navigation.normalizedListUrl(first.page().url().toString());
    if (actual.equals(Navigation.normalizedListUrl(expanded))) {
      return;
    }
    try (var check = browser.newTab()) {
      var page = check.navigate(expanded, rule.listAccess().waitSelector());
      var equivalent = checkedList(check, page, rule.itemSelector());
      var expected =
          first.document().select(rule.itemSelector()).stream()
              .map(HtmlScope::markupFingerprint)
              .toList();
      var observed =
          equivalent.document().select(rule.itemSelector()).stream()
              .map(HtmlScope::markupFingerprint)
              .toList();
      if (!expected.equals(observed)) {
        throw invalid("LIST_NAVIGATION", null, "TEMPLATE_START_MISMATCH");
      }
    }
  }

  private void verifyNextPage(
      BrowserTab tab,
      SourceCandidate candidate,
      List<HtmlScope> firstItems,
      BrowserList first,
      WorkBudget budget,
      Map<String, String> observedScreens,
      Capture capture,
      boolean allowDisabledNext) {
    var rule = candidate.navigation();
    var type = rule.pagination().type();
    if (type == PaginationType.NONE) {
      return;
    }

    var movement = new ListNavigation(rule.pagination());
    boolean cumulative = type == PaginationType.SCROLL || type == PaginationType.LOAD_MORE;
    if (cumulative) {
      movement.observeCumulativeList(firstItems);
    } else {
      movement.observePage(firstItems);
    }

    var current = first;
    var details = detailFields(candidate, null);
    var listFields = listConnectors(candidate);
    int unchanged = 0;
    do {
      budget.check();
      var next = moveNext(tab, rule, current, movement);
      if (next == null) {
        if (capture.comparison != null
            || (allowDisabledNext
                && (type == PaginationType.NEXT_LINK
                    || movement.hasDisabledNextControl(current.document())))) {
          return;
        }
        throw invalid("LIST_NAVIGATION", null, "NEXT_SCREEN_NOT_REACHED");
      }
      observedScreens.put("NEXT_LIST", next.html());
      var nextList = checkedList(tab, next, rule.itemSelector());
      var nextItems = nextList.document().select(rule.itemSelector());
      capture.observeList(next.url(), nextItems);
      if (nextItems.isEmpty() && !cumulative) {
        if (capture.comparison != null && type != PaginationType.CLICK_NEXT) {
          return;
        }
        throw invalid("LIST_NAVIGATION", null, "NO_LIST_ITEMS");
      }
      List<Integer> indexes;
      if (cumulative) {
        indexes = movement.observeCumulativeList(nextItems);
        if (indexes.isEmpty() && capture.comparison == null) {
          throw invalid("LIST_NAVIGATION", null, "NO_NEW_LIST_ITEMS");
        }
        unchanged = indexes.isEmpty() ? unchanged + 1 : 0;
      } else {
        movement.observePage(nextItems);
        indexes = java.util.stream.IntStream.range(0, nextItems.size()).boxed().toList();
      }
      current = nextList;
      for (int index : indexes) {
        budget.check();
        var item = nextItems.get(index);
        if (capture.comparison == null || capture.recovered) {
          checkNextRow(candidate, item, capture);
          continue;
        }
        current =
            captureRecoveryRow(
                tab,
                candidate,
                details,
                listFields,
                observedScreens,
                capture,
                new ListRow(nextList, current, nextItems, index, rule.itemSelector()));
      }
    } while (capture.comparison != null && !capture.recovered && unchanged < 2);
  }

  private static PageSnapshot moveNext(
      BrowserTab tab, Navigation rule, BrowserList current, ListNavigation movement) {
    try {
      return movement.moveBrowser(tab, rule, current.document());
    } catch (SiteAccessException error) {
      if (error.kind() == SiteAccessException.Kind.BROWSER_FAILED
          || error.kind() == SiteAccessException.Kind.BROWSER_TIMEOUT) {
        throw invalid("LIST_NAVIGATION", null, error.kind().name());
      }
      throw error;
    }
  }

  private BrowserList captureRecoveryRow(
      BrowserTab tab,
      SourceCandidate candidate,
      Map<DetailNavigation, List<SourceCandidate.Field>> details,
      List<FieldConnector> listFields,
      Map<String, String> observedScreens,
      Capture capture,
      ListRow list) {
    var row = new RowEvidence();
    try {
      row.values.putAll(listValues(candidate, list.items().get(list.index()), row.fields));
      var current = readDetails(tab, list, details, listFields, Map.of(), observedScreens, row);
      capture.observe(row.sample(true));
      return current;
    } catch (InvalidCandidate error) {
      if (!row.fields.isEmpty()) {
        capture.samples.add(row.sample(false));
      }
      throw error;
    }
  }

  private static HttpListProbe httpProbe(SourceCandidate candidate) {
    var rule = candidate.navigation();
    if (!rule.initialActions().isEmpty()
        || !List.of(PaginationType.NONE, PaginationType.NEXT_LINK, PaginationType.URL_TEMPLATE)
            .contains(rule.pagination().type())) {
      return null;
    }
    var listFields =
        candidate.fields().stream()
            .filter(field -> field.connector().location() == Location.LIST)
            .toList();
    var detailLinks =
        detailFields(candidate, null).keySet().stream()
            .map(DetailNavigation::open)
            .distinct()
            .toList();
    if (detailLinks.stream().anyMatch(open -> open.type() != OpenType.LINK)
        || (listFields.isEmpty() && detailLinks.isEmpty())) {
      return null;
    }
    return new HttpListProbe(listFields, detailLinks);
  }

  private static ListEvidence listEvidence(URI url, List<HtmlScope> items, HttpListProbe probe) {
    return new ListEvidence(
        url,
        items.stream()
            .map(row ->
                new ListItemEvidence(
                    probe.fields().stream().map(field -> rawField(field.connector(), row)).toList(),
                    probe.links().stream().map(open -> detailLink(row, open)).toList()))
            .toList());
  }

  private static URI detailLink(HtmlScope row, DetailOpen open) {
    try {
      String link = row.uniqueLink(open.selector(), open.urlAttribute());
      return link == null ? null : SiteAccess.normalizeAddress(link);
    } catch (SelectorParseException | SiteAccessException invalidLink) {
      return null;
    }
  }

  private void checkNextRow(SourceCandidate candidate, HtmlScope row, Capture capture) {
    var observed = new ArrayList<FieldObservation>();
    try {
      listValues(candidate, row, observed);
    } catch (InvalidCandidate error) {
      if (!observed.isEmpty()) {
        capture.samples.add(new Sample(null, List.copyOf(observed), false));
      }
      throw error;
    }
  }

  private Map<String, Object> listValues(
      SourceCandidate candidate, HtmlScope scope, List<FieldObservation> observed) {
    Map<String, Object> values = new LinkedHashMap<>();
    for (var field : candidate.fields()) {
      if (field.connector().location() != Location.DETAIL) {
        values.put(field.connector().fieldId(), extract(field, scope, observed));
      }
    }
    return values;
  }

  private Object extract(
      SourceCandidate.Field field, HtmlScope scope, List<FieldObservation> observed) {
    var connector = field.connector();
    var result = processField(field, rawField(connector, scope));
    observed.add(new FieldObservation(connector.fieldId(), result));
    if (result.failure() != null) {
      throw invalid(
          result.failure().stage().name(), connector.fieldId(), result.failure().reason());
    }
    return result.value();
  }

  private static FieldExtractor.Result rawField(FieldConnector connector, HtmlScope scope) {
    if (connector.location() == Location.ABSENT) {
      return FieldExtractor.absent();
    }
    return switch (connector.extract().type()) {
      case TEXT -> FieldExtractor.extractText(scope, connector.selector());
      case ATTRIBUTE ->
          FieldExtractor.extractAttribute(
              scope, connector.selector(), connector.extract().attribute());
    };
  }

  private FieldValueProcessor.Result processField(
      SourceCandidate.Field field, FieldExtractor.Result extraction) {
    var parser = field.connector().parser();
    return fields.process(
        extraction, parser == null ? null : parser.code(), field.type(), field.nullable());
  }

  private static InvalidCandidate invalid(String stage, String field, String reason) {
    return new InvalidCandidate(new Failure(stage, field, reason));
  }

  private static final class InvalidCandidate extends RuntimeException {
    private final Failure failure;

    InvalidCandidate(Failure failure) {
      super(failure.reason());
      this.failure = failure;
    }

    Failure failure() {
      return failure;
    }
  }

  private static final class Capture {
    final boolean verifyHttp;
    HttpListProbe httpProbe;
    Set<String> repairFields;
    Function<Sample, RecoveryMatch> comparison;
    boolean recovered;
    final List<ListEvidence> httpPages = new ArrayList<>();
    final List<Sample> samples = new ArrayList<>();

    Capture(boolean verifyHttp) {
      this.verifyHttp = verifyHttp;
    }

    void clear() {
      httpProbe = null;
      recovered = false;
      httpPages.clear();
      samples.clear();
    }

    void observeList(URI url, List<HtmlScope> rows) {
      if (httpProbe != null) {
        httpPages.add(listEvidence(url, rows, httpProbe));
      }
    }

    void observe(Sample sample) {
      if (comparison == null) {
        samples.add(sample);
        return;
      }
      var match = comparison.apply(sample);
      if (samples.size() < 50 || match != RecoveryMatch.UNMATCHED) {
        samples.add(sample);
      }
      recovered = match == RecoveryMatch.COMPLETE;
    }
  }

  private record HttpListProbe(List<SourceCandidate.Field> fields, List<DetailOpen> links) {}

  private record ListEvidence(URI url, List<ListItemEvidence> items) {}

  private record ListItemEvidence(List<FieldExtractor.Result> extractions, List<URI> detailLinks) {}

  private record ListFieldInput(SourceCandidate.Field field, FieldExtractor.Result extraction) {}

  public enum RecoveryMatch {
    UNMATCHED,
    MATCHED,
    COMPLETE
  }

  private record ListRow(
      BrowserList original,
      BrowserList current,
      List<HtmlScope> items,
      int index,
      String selector) {}

  private static final class RowEvidence {
    final Map<String, Object> values = new LinkedHashMap<>();
    final List<FieldObservation> fields = new ArrayList<>();
    final Set<String> links = new LinkedHashSet<>();

    Sample sample(boolean complete) {
      return new Sample(
          links.size() == 1 ? links.iterator().next() : null, List.copyOf(fields), complete);
    }
  }

  private record RefinedDetails(
      SourceCandidate candidate, BrowserList list, Map<DetailNavigation, DetailSnapshot> details) {}

  public record FieldObservation(String fieldId, FieldValueProcessor.Result result) {}

  public record Sample(String sourceUrl, List<FieldObservation> fields, boolean complete) {}

  public record Verification(Navigation navigation, List<Sample> samples, Failure failure) {}

  public record RepairCheck(SourceCandidate candidate, Verification verification) {}

  public record Failure(String stage, String candidateKey, String reason) {}

  public record Result(
      SourceCandidate candidate, List<Map<String, Object>> samples, Failure failure) {}
}
