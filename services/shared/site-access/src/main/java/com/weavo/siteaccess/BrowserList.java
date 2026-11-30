package com.weavo.siteaccess;

import com.weavo.extraction.FieldExtractor;
import com.weavo.extraction.HtmlScope;
import com.weavo.siteaccess.SiteAccess.PageSnapshot;
import com.weavo.siteaccess.SiteAccessException.Kind;
import com.weavo.siteaccess.rule.FieldConnector;
import com.weavo.siteaccess.rule.FieldConnector.DetailNavigation;
import com.weavo.siteaccess.rule.FieldConnector.ExtractType;
import com.weavo.siteaccess.rule.FieldConnector.Location;
import com.weavo.siteaccess.rule.FieldConnector.OpenType;
import com.weavo.siteaccess.rule.FieldConnector.Target;
import java.net.URI;
import java.util.HashSet;
import java.util.List;

/** Pairs replayable list HTML with the browser's ordered rows for the same selector. */
public record BrowserList(PageSnapshot page, HtmlScope document, List<String> markup) {

  public static void verifyItems(List<HtmlScope> items, List<String> browserItems) {
    if (items.size() != browserItems.size()) {
      throw new SiteAccessException(
          Kind.BROWSER_FAILED, "Browser and stored list item counts differ");
    }
    for (int index = 0; index < items.size(); index++) {
      if (!items.get(index).matchesMarkup(browserItems.get(index))) {
        throw new SiteAccessException(Kind.BROWSER_FAILED, "Browser and stored list items differ");
      }
    }
  }

  public static BrowserList capture(BrowserTab tab, PageSnapshot page, String selector) {
    return new BrowserList(
        page, HtmlScope.parse(page.html(), page.url().toString()), tab.itemHtml(selector));
  }

  public BrowserTab.Item reselect(
      String selector,
      int index,
      List<HtmlScope> original,
      DetailNavigation rule,
      List<FieldConnector> listFields) {
    try {
      var rows = document.select(selector);
      var expected = keys(original, rule, listFields);
      var observed = keys(rows, rule, listFields);
      if (!expected.equals(observed)) {
        throw new SiteAccessException(Kind.LIST_CHANGED, "The ordered list of items changed");
      }
      String actualMarkup = markup.get(index);
      if (rows.get(index).matchesMarkup(actualMarkup)) {
        return new BrowserTab.Item(page.url().toString(), selector, index, actualMarkup);
      }
    } catch (IllegalArgumentException | IllegalStateException | IndexOutOfBoundsException failure) {
      throw unverifiedItem();
    }
    throw unverifiedItem();
  }

  private static List<RowKey> keys(
      List<HtmlScope> rows, DetailNavigation rule, List<FieldConnector> listFields) {
    var keys = rows.stream().map(row -> key(row, rule, listFields)).toList();
    if (new HashSet<>(keys).size() != keys.size()) {
      throw new SiteAccessException(
          Kind.LIST_CHANGED, "The list contains ambiguous item identities");
    }
    return keys;
  }

  private static RowKey key(HtmlScope row, DetailNavigation rule, List<FieldConnector> listFields) {
    var open = rule.open();
    if (open.type() == OpenType.LINK && open.target() != Target.MODAL) {
      String link = row.uniqueLink(open.selector(), open.urlAttribute());
      if (link != null) {
        try {
          return new RowKey(SiteAccess.normalizeAddress(link), List.of(), null);
        } catch (SiteAccessException invalidLink) {
          // The detail action still validates its configured link before opening it.
        }
      }
    }

    var values =
        listFields.stream()
            .filter(field -> field.location() == Location.LIST)
            .map(field -> listValues(row, field))
            .toList();
    if (values.stream().anyMatch(value -> !value.isEmpty())) {
      return new RowKey(null, values, null);
    }
    // Detail-only projects can still prove that the original HTML never changed.
    return new RowKey(null, List.of(), row.markupFingerprint());
  }

  private static List<String> listValues(HtmlScope row, FieldConnector field) {
    var result =
        field.extract().type() == ExtractType.TEXT
            ? FieldExtractor.extractText(row, field.selector())
            : FieldExtractor.extractAttribute(row, field.selector(), field.extract().attribute());
    if (result.status() != FieldExtractor.Status.SUCCESS
        || result.rawValues().stream().allMatch(String::isBlank)) {
      return List.of();
    }
    return result.rawValues();
  }

  private record RowKey(URI link, List<List<String>> values, String unchangedMarkup) {}

  private static SiteAccessException unverifiedItem() {
    return new SiteAccessException(
        Kind.BROWSER_FAILED, "Could not reselect the original list item");
  }
}
