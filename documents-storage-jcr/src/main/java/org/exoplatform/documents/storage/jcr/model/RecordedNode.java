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

import java.util.List;
import java.util.Map;

import org.exoplatform.social.core.space.model.Space;

/**
 * A node with recorded failures, as the arrival retry reads it at its turn,
 * through a system session.
 *
 * @param id the node's id
 * @param workspace its workspace
 * @param path its path
 * @param space the space it belongs to by its stored path, a trashed or
 *          quarantined node by its restore path; null for none
 * @param drive the path of the space drive the node lies in by its stored
 *          path, a trashed or quarantined node's by its restore path, whether
 *          a space owns it or not; null outside every space drive
 * @param trashed true when it lies in the trash or the quarantine
 * @param accessList its own list, identity by identity; null when it reads its
 *          parent's
 * @param owner its owner, its creator
 */
public record RecordedNode(String id,
                           String workspace,
                           String path,
                           Space space,
                           String drive,
                           boolean trashed,
                           Map<String, List<String>> accessList,
                           String owner) {
}
