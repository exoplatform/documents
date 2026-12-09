/*
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.exoplatform.documents.storage.jcr.model;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import org.exoplatform.commons.utils.PropertyManager;
import org.exoplatform.documents.model.DownloadTooLargeException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

class DownloadBudgetTest {

  // the documented names, written out: a renamed constant must not rename the setting
  private static final String MAX_ITEMS   = "exo.documents.download.maxItems";

  private static final String MAX_SIZE_MB = "exo.documents.download.maxSizeMb";

  private static final long   MB          = 1024L * 1024L;

  @AfterEach
  void resetLimits() {
    // a platform property cannot be removed: an empty value is no number, so the default applies
    PropertyManager.setProperty(MAX_ITEMS, "");
    PropertyManager.setProperty(MAX_SIZE_MB, "");
  }

  @Test
  void theDefaultItemLimitIsOneHundredThousandNodes() {
    assertItemLimit(100_000);
  }

  @Test
  void theDefaultSizeLimitIsTenGigabytes() {
    assertSizeLimit(10_240 * MB);
  }

  @Test
  void thePropertiesSetTheLimits() {
    PropertyManager.setProperty(MAX_ITEMS, "3");
    PropertyManager.setProperty(MAX_SIZE_MB, "2");

    assertItemLimit(3);
    assertSizeLimit(2 * MB);
  }

  @Test
  void aValueThatIsNotAPositiveWholeNumberLeavesTheDefaults() {
    for (String invalid : new String[] { "abc", "0", "-3", " " }) {
      PropertyManager.setProperty(MAX_ITEMS, invalid);
      PropertyManager.setProperty(MAX_SIZE_MB, invalid);

      assertItemLimit(100_000);
      assertSizeLimit(10_240 * MB);
    }
  }

  @Test
  void aValueAbove2147483646LeavesTheDefaults() {
    for (String tooLarge : new String[] { "2147483647", "3000000000", "99999999999999999999" }) {
      PropertyManager.setProperty(MAX_ITEMS, tooLarge);
      PropertyManager.setProperty(MAX_SIZE_MB, tooLarge);

      assertItemLimit(100_000);
      assertSizeLimit(10_240 * MB);
    }
  }

  @Test
  void theLargestAcceptedSizeValueRefusesNothingRealistic() {
    PropertyManager.setProperty(MAX_SIZE_MB, "2147483646");

    DownloadBudget budget = DownloadBudget.fromConfiguration();

    assertDoesNotThrow(() -> budget.chargeBytes(100L * 1024 * MB));
  }

  @Test
  void aValueLeftOutIsReportedByOneWarningThatNamesItsProperty() {
    PropertyManager.setProperty(MAX_ITEMS, "3000000000");
    PropertyManager.setProperty(MAX_SIZE_MB, "2");

    List<String> warnings = warningsOfAConfiguredBudget();

    assertEquals(1, warnings.size(), warnings::toString);
    assertTrue(warnings.get(0).contains(MAX_ITEMS), warnings.get(0));
    assertTrue(warnings.get(0).contains("100000"), warnings.get(0));
  }

  @Test
  void noWarningIsWrittenForValuesThatAreAbsentOrAccepted() {
    PropertyManager.setProperty(MAX_ITEMS, "");
    PropertyManager.setProperty(MAX_SIZE_MB, "2");

    assertEquals(List.of(), warningsOfAConfiguredBudget());
  }

  @Test
  void aValueIsReadWithItsSurroundingBlanksTrimmed() {
    PropertyManager.setProperty(MAX_ITEMS, " 7 ");

    assertItemLimit(7);
  }

  @Test
  void theRefusalNamesTheLimitThatWasPassed() {
    PropertyManager.setProperty(MAX_ITEMS, "2");
    PropertyManager.setProperty(MAX_SIZE_MB, "5");
    DownloadBudget budget = DownloadBudget.fromConfiguration();
    budget.chargeItem();
    budget.chargeItem();

    DownloadTooLargeException tooManyItems = assertThrows(DownloadTooLargeException.class, budget::chargeItem);
    assertTrue(tooManyItems.getMessage().contains("more than 2 items"), tooManyItems.getMessage());
    DownloadTooLargeException tooBig = assertThrows(DownloadTooLargeException.class, () -> budget.chargeBytes(5 * MB + 1));
    assertTrue(tooBig.getMessage().contains("more than 5 MB"), tooBig.getMessage());
  }

  @Test
  void eachBudgetCountsForItself() {
    PropertyManager.setProperty(MAX_ITEMS, "1");
    DownloadBudget first = DownloadBudget.fromConfiguration();
    DownloadBudget second = DownloadBudget.fromConfiguration();
    first.chargeItem();

    assertDoesNotThrow(second::chargeItem);
    assertThrows(DownloadTooLargeException.class, first::chargeItem);
  }

  private static List<String> warningsOfAConfiguredBudget() {
    Logger logger = (Logger) LoggerFactory.getLogger(DownloadBudget.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      DownloadBudget.fromConfiguration();
      return appender.list.stream()
                          .filter(event -> event.getLevel() == Level.WARN)
                          .map(ILoggingEvent::getFormattedMessage)
                          .toList();
    } finally {
      logger.detachAppender(appender);
    }
  }

  private static void assertItemLimit(long limit) {
    DownloadBudget budget = DownloadBudget.fromConfiguration();
    for (long i = 0; i < limit; i++) {
      budget.chargeItem();
    }
    assertThrows(DownloadTooLargeException.class, budget::chargeItem);
  }

  private static void assertSizeLimit(long limit) {
    DownloadBudget budget = DownloadBudget.fromConfiguration();
    budget.chargeBytes(limit);
    assertThrows(DownloadTooLargeException.class, () -> budget.chargeBytes(1));
  }

}
