/*
 * Copyright (C) 2026 eXo Platform SAS.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <gnu.org/licenses>.
 */
package org.exoplatform.documents.storage.jcr.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PercentFolderNameReportTest {

  /**
   * The line the upgrade logs: each figure under its own label, and a figure
   * that counts two passes saying so. The seven figures differ, so that two
   * written in each other's place read differently.
   */
  @Test
  void theLineTheUpgradeLogsLabelsEachFigureByThePassItCounts() {
    PercentFolderNameReport report = new PercentFolderNameReport();
    report.folderRenamed();
    report.trashedFoldersRenamed(2);
    for (int i = 0; i < 3; i++) {
      report.folderSuffixed();
    }
    for (int i = 0; i < 4; i++) {
      report.failure();
    }
    report.mappingsRewritten(5);
    for (int i = 0; i < 6; i++) {
      report.mappingUpdateFailure();
    }
    report.restorePathsRewritten(7);

    assertEquals("folders renamed 1, trashed folders renamed 2, folders and trashed folders given a suffixed name 3, "
        + "failed 4, WebDAV mappings updated 5, mapping updates failed 6, restore paths updated 7",
                 report.toString());
  }

}
