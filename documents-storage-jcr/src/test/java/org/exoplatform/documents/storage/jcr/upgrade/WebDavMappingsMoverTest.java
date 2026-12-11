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
package org.exoplatform.documents.storage.jcr.upgrade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.documents.storage.jcr.webdav.entity.WebDavPathMappingEntity;

/**
 * The WebDAV path mappings of a folder renamed from {@code %} to {@code %25}
 * follow it: the folder's own, and every one mapped below it. A mapping of
 * another node, one whose path only starts like the folder's included, is not
 * touched. The index is an in-memory stand-in ({@link InMemoryWebDavMappings}).
 */
class WebDavMappingsMoverTest {

  private static final String   PRIVATE      = "/Users/u___/us___/use___/user/Private";

  private static final String   OLD_PATH     = PRIVATE + "/%";

  private static final String   NEW_PATH     = PRIVATE + "/%25";

  private InMemoryWebDavMappings mappings;

  @BeforeEach
  void setUp() {
    mappings = new InMemoryWebDavMappings();
  }

  @Test
  void theFolderMappingGetsTheNewJcrPathAndNodeNameAndKeepsItsWebDavPath() {
    WebDavPathMappingEntity before = mappings.add(PRIVATE, "%", OLD_PATH, "%");

    int moved = new WebDavMappingsMover(mappings.storage(), OLD_PATH, NEW_PATH).move();

    assertEquals(1, moved);
    assertEquals(1, mappings.size());
    WebDavPathMappingEntity after = mappings.byJcrPath(NEW_PATH).orElseThrow();
    assertEquals("%25", after.getTechnicalName());
    assertEquals(PRIVATE, after.getParentJcrPath());
    assertEquals("%", after.getVisibleName());
    assertEquals(before.getWebDavPath(), after.getWebDavPath());
    assertEquals(before.getParentWebDavPath(), after.getParentWebDavPath());
    assertEquals(before.getNodeIdentifier(), after.getNodeIdentifier());
    assertEquals(WebDavPathMappingEntity.buildId(PRIVATE, "%"), after.getId());
    assertTrue(mappings.byJcrPath(OLD_PATH).isEmpty());
  }

  @Test
  void theMappingsBelowTheFolderGetTheNewPathsAndTheIdentifiersTheyAreAddressedBy() {
    mappings.add(PRIVATE, "%", OLD_PATH, "%");
    WebDavPathMappingEntity child = mappings.add(OLD_PATH, "Reports", OLD_PATH + "/reports", "reports");
    WebDavPathMappingEntity file = mappings.add(OLD_PATH + "/reports", "Q1.docx", OLD_PATH + "/reports/q1.docx", "q1.docx");
    String childOldId = child.getId();
    String fileOldId = file.getId();

    int moved = new WebDavMappingsMover(mappings.storage(), OLD_PATH, NEW_PATH).move();

    assertEquals(3, moved);
    assertEquals(3, mappings.size());
    WebDavPathMappingEntity childAfter = mappings.byJcrPath(NEW_PATH + "/reports").orElseThrow();
    assertEquals(NEW_PATH, childAfter.getParentJcrPath());
    assertEquals(WebDavPathMappingEntity.buildId(NEW_PATH, "Reports"), childAfter.getId());
    assertEquals("reports", childAfter.getTechnicalName());
    WebDavPathMappingEntity fileAfter = mappings.byJcrPath(NEW_PATH + "/reports/q1.docx").orElseThrow();
    assertEquals(NEW_PATH + "/reports", fileAfter.getParentJcrPath());
    assertEquals(WebDavPathMappingEntity.buildId(NEW_PATH + "/reports", "Q1.docx"), fileAfter.getId());
    assertEquals(file.getWebDavPath(), fileAfter.getWebDavPath());
    assertTrue(mappings.byId(childOldId).isEmpty());
    assertTrue(mappings.byId(fileOldId).isEmpty());
    assertTrue(mappings.all().stream().noneMatch(row -> row.getJcrPath().startsWith(OLD_PATH + "/")));
  }

  @Test
  void aMappingWhosePathOnlyStartsLikeTheFolderIsNotTouched() {
    mappings.add(PRIVATE, "%", OLD_PATH, "%");
    // the folder the app stores under "%25", whose path starts with the old path (its visible name is
    // suffixed: the parent already holds a mapping named "%"), and a folder named "%abc"
    WebDavPathMappingEntity app = mappings.add(PRIVATE, "% (1)", NEW_PATH, "%25");
    WebDavPathMappingEntity appChild = mappings.add(NEW_PATH, "Reports", NEW_PATH + "/reports", "reports");
    WebDavPathMappingEntity abc = mappings.add(PRIVATE, "%abc", PRIVATE + "/%abc", "%abc");
    WebDavPathMappingEntity abcChild = mappings.add(PRIVATE + "/%abc", "x", PRIVATE + "/%abc/x", "x");
    WebDavPathMappingEntity other = mappings.add(PRIVATE, "Other", PRIVATE + "/other", "other");
    List<WebDavPathMappingEntity> untouched = List.of(app, appChild, abc, abcChild, other);

    new WebDavMappingsMover(mappings.storage(), OLD_PATH, NEW_PATH).move();

    for (WebDavPathMappingEntity row : untouched) {
      WebDavPathMappingEntity after = mappings.byId(row.getId()).orElseThrow();
      assertEquals(row.getJcrPath(), after.getJcrPath(), "jcrPath of " + row.getJcrPath());
      assertEquals(row.getParentJcrPath(), after.getParentJcrPath(), "parentJcrPath of " + row.getJcrPath());
      assertEquals(row.getTechnicalName(), after.getTechnicalName(), "technicalName of " + row.getJcrPath());
    }
  }

  @Test
  void aMappingBelowAFolderOfTheSameNameInsideTheFolderIsFollowedToo() {
    // a "%" folder nested in the "%" folder: only the outer path is renamed by this run
    mappings.add(PRIVATE, "%", OLD_PATH, "%");
    mappings.add(OLD_PATH, "%", OLD_PATH + "/%", "%");
    mappings.add(OLD_PATH + "/%", "deep.txt", OLD_PATH + "/%/deep.txt", "deep.txt");

    new WebDavMappingsMover(mappings.storage(), OLD_PATH, NEW_PATH).move();

    assertEquals("%", mappings.byJcrPath(NEW_PATH + "/%").orElseThrow().getTechnicalName());
    WebDavPathMappingEntity deep = mappings.byJcrPath(NEW_PATH + "/%/deep.txt").orElseThrow();
    assertEquals(NEW_PATH + "/%", deep.getParentJcrPath());
    assertEquals(3, mappings.size());
  }

  @Test
  void aSecondRunChangesNothing() {
    mappings.add(PRIVATE, "%", OLD_PATH, "%");
    mappings.add(OLD_PATH, "Reports", OLD_PATH + "/reports", "reports");
    new WebDavMappingsMover(mappings.storage(), OLD_PATH, NEW_PATH).move();
    List<String> afterFirst = mappings.all().stream().map(row -> row.getId() + "|" + row.getJcrPath() + "|" + row.getParentJcrPath()).toList();

    int moved = new WebDavMappingsMover(mappings.storage(), OLD_PATH, NEW_PATH).move();

    assertEquals(0, moved);
    assertEquals(afterFirst,
                 mappings.all().stream().map(row -> row.getId() + "|" + row.getJcrPath() + "|" + row.getParentJcrPath()).toList());
  }

  @Test
  void aFolderWithNoMappingMovesNothing() {
    WebDavPathMappingEntity other = mappings.add(PRIVATE, "Other", PRIVATE + "/other", "other");

    int moved = new WebDavMappingsMover(mappings.storage(), OLD_PATH, NEW_PATH).move();

    assertEquals(0, moved);
    assertFalse(mappings.byId(other.getId()).isEmpty());
    assertEquals(1, mappings.size());
  }

}
