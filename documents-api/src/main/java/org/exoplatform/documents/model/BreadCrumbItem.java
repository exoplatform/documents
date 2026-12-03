/*
 * Copyright (C) 2021 eXo Platform SAS
 *  
 *  This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <gnu.org/licenses>.
 */
package org.exoplatform.documents.model;

import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class BreadCrumbItem {
  private String                                id;
  private String                                name;
  private String                                technicalName;
  private String                                path;
  private boolean                               isSymlink;
  private Map<String, Boolean>                  accessList;

  /**
   * For a folder shortcut, the id of its target, where the Documents app adds
   * to the open shortcut, as it does from a listed shortcut; null otherwise.
   */
  private String                                sourceID;

  public BreadCrumbItem(String id,
                        String name,
                        String technicalName,
                        String path,
                        boolean isSymlink,
                        Map<String, Boolean> accessList) {
    this(id, name, technicalName, path, isSymlink, accessList, null);
  }
}
