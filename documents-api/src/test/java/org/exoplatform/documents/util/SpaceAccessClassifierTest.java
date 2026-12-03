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
 *
*/
package org.exoplatform.documents.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SpaceAccessClassifierTest {

  private static final String         SPACE_GROUP = "/spaces/team";

  private final SpaceAccessClassifier classifier  = new SpaceAccessClassifier(SPACE_GROUP,
                                                                              Set.of("mary", "john")::contains,
                                                                              Set.of("*:/platform/administrators",
                                                                                     "*:/spaces/team"));

  @ParameterizedTest
  @ValueSource(strings = { "*:/spaces/team", "manager:/spaces/team", "member:/spaces/team", "redactor:/spaces/team",
      "publisher:/spaces/team" })
  void aMembershipOfTheSpaceGroupIsInside(String identity) {
    assertFalse(classifier.isOutside(identity));
  }

  @ParameterizedTest
  @ValueSource(strings = { "validator:/spaces/team", "*:/spaces/other", "manager:/spaces/team2", "*:/platform/users",
      "manager:/spaces" })
  void anotherMembershipIsOutside(String identity) {
    assertTrue(classifier.isOutside(identity));
  }

  @Test
  void everyoneIsOutside() {
    assertTrue(classifier.isOutside("any"));
  }

  @Test
  void theMembersAreInsideAndAnotherUserIsOutside() {
    assertFalse(classifier.isOutside("mary"));
    assertTrue(classifier.isOutside("paul"));
  }

  /**
   * The document's owner is no entry of its own: an entry naming a
   * former member who created the document is outside, one naming a member who
   * created it is inside as a member.
   */
  @Test
  void theOwnerIsInsideOnlyAsAMember() {
    assertTrue(classifier.isOutside("formerMember"));
    assertTrue(classifier.hasOutsideEntry(List.of("manager:/spaces/team", "formerMember")));
    assertFalse(classifier.isOutside("john"));
    assertFalse(classifier.hasOutsideEntry(List.of("manager:/spaces/team", "john")));
  }

  @Test
  void anIdentityOfTheDriveRootAccessListIsInside() {
    assertFalse(classifier.isOutside("*:/platform/administrators"));

    SpaceAccessClassifier withoutDriveRoot = new SpaceAccessClassifier(SPACE_GROUP, Set.of("mary")::contains, null);
    assertTrue(withoutDriveRoot.isOutside("*:/platform/administrators"));
  }

  @Test
  void anAccessListWithOneOutsideEntryIsSharedOutside() {
    assertFalse(classifier.hasOutsideEntry(List.of("manager:/spaces/team", "john", "mary", "mary")));
    assertTrue(classifier.hasOutsideEntry(List.of("manager:/spaces/team", "john", "paul")));
    assertTrue(classifier.hasOutsideEntry(List.of("any", "john")));
    assertFalse(classifier.hasOutsideEntry(List.of()));
    assertFalse(classifier.hasOutsideEntry(null));
  }

}
