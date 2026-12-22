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

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Service;

class JCRRecycleBinDriveMarkTest {

  /**
   * ecms's trash restore and dlp's quarantine find the drive mark through the
   * Kernel by the contract's type, and the Kernel-Spring bridge exports only
   * an {@code @Service} class: with {@code @Component} instead, they find
   * none and move the node back plainly, an arrival. Kills that mutant.
   */
  @Test
  void theDriveMarkIsExportedToTheKernel() {
    assertTrue(JCRRecycleBinDriveMark.class.isAnnotationPresent(Service.class));
  }

}
