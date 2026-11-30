package com.weavo.crawler.collection.application;

import com.weavo.extraction.HtmlScope;
import com.weavo.siteaccess.BrowserList;
import com.weavo.siteaccess.BrowserTab;
import com.weavo.siteaccess.SiteAccess.PageSnapshot;
import com.weavo.siteaccess.SiteAccessException;
import com.weavo.siteaccess.SiteAccessException.Kind;
import com.weavo.siteaccess.rule.FieldConnector;
import com.weavo.siteaccess.rule.FieldConnector.DetailNavigation;
import com.weavo.siteaccess.rule.FieldConnector.Target;
import java.util.List;

/** Opens details and verifies that each visit returns to the same list row. */
final class CollectionDetailVisit {
  private final BrowserTab tab;
  private final PageSnapshot originalPage;
  private final String selector;
  private final int index;
  private final List<HtmlScope> items;

  private BrowserList list;
  private boolean itemSelected;

  CollectionDetailVisit(
      BrowserTab tab,
      BrowserList list,
      PageSnapshot originalPage,
      String selector,
      int index,
      List<HtmlScope> items) {
    this.tab = tab;
    this.list = list;
    this.originalPage = originalPage;
    this.selector = selector;
    this.index = index;
    this.items = items;
  }

  BrowserTab.DetailSnapshot open(DetailNavigation rule, List<FieldConnector> fields) {
    itemSelected = false;
    var item = list.reselect(selector, index, items, rule, fields);
    itemSelected = true;
    return tab.openDetail(item, rule);
  }

  boolean itemSelected() {
    return itemSelected;
  }

  BrowserList list() {
    return list;
  }

  void returnToList(DetailNavigation rule, List<FieldConnector> fields) {
    var returned = tab.returnToList(rule);
    verifyReturn(returned, rule, fields);
  }

  void restoreList(DetailNavigation rule, List<FieldConnector> fields) {
    // A failed modal may still cover the list. Without a verified return this is a source failure.
    if (rule.open().target() == Target.MODAL) {
      throw new SiteAccessException(Kind.BROWSER_FAILED, "Could not confirm the modal return");
    }
    var observed = tab.awaitList(null);
    if (!observed.url().equals(originalPage.url()) && rule.open().target() == Target.CURRENT_TAB) {
      observed = tab.goBack(rule.returnRule().waitSelector());
    }
    verifyReturn(observed, rule, fields);
  }

  private void verifyReturn(
      PageSnapshot returned, DetailNavigation rule, List<FieldConnector> fields) {
    if (!returned.url().equals(originalPage.url())) {
      throw new SiteAccessException(Kind.BROWSER_FAILED, "Detail did not return to the list");
    }
    var verified = BrowserList.capture(tab, returned, selector);
    verified.reselect(selector, index, items, rule, fields);
    list = verified;
  }
}
