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
package org.exoplatform.documents.storage.jcr.arrival;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class RestoreToOwnDriveTest {

  @AfterEach
  void clear() {
    RestoreToOwnDrive.clear();
  }

  /**
   * A workspace move onto a name its folder already holds gives the node an
   * index: the restore held the path without it, and the node is still the
   * one it put back. Mutant: the index not taken off (the node arrives).
   */
  @Test
  void aNodeMovedOntoATakenNameIsStillTheOneTheRestoreHolds() {
    RestoreToOwnDrive.hold(List.of("/Groups/spaces/team/Documents/report.txt"));

    assertTrue(RestoreToOwnDrive.holds("/Groups/spaces/team/Documents/report.txt"));
    assertTrue(RestoreToOwnDrive.holds("/Groups/spaces/team/Documents/report.txt[2]"));
  }

  /**
   * Only an index of the last name is taken off, and only a number: another
   * node, or one below a folder with an index, is not held. Mutants: any
   * bracket taken off; the index of a folder taken off.
   */
  @Test
  void anotherNameOrAFolderIndexIsNotHeld() {
    RestoreToOwnDrive.hold(List.of("/Groups/spaces/team/Documents/report.txt"));

    assertFalse(RestoreToOwnDrive.holds("/Groups/spaces/team/Documents/report.txt[draft]"));
    assertFalse(RestoreToOwnDrive.holds("/Groups/spaces/team/Documents/report.txt[]"));
    assertFalse(RestoreToOwnDrive.holds("/Groups/spaces/team/Documents/other.txt"));
    assertFalse(RestoreToOwnDrive.holds("/Groups/spaces/team/Documents[2]/report.txt"));
    assertFalse(RestoreToOwnDrive.holds(null));
  }

  /** Once the restore is over nothing is held. */
  @Test
  void nothingIsHeldOnceTheRestoreIsOver() {
    RestoreToOwnDrive.hold(List.of("/Groups/spaces/team/Documents/report.txt"));

    RestoreToOwnDrive.clear();

    assertFalse(RestoreToOwnDrive.holds("/Groups/spaces/team/Documents/report.txt"));
  }

}
