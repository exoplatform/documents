/*
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2027 Meeds Association contact@meeds.io
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301, USA.
 */
package org.exoplatform.documents.mcp;

import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import org.exoplatform.documents.model.AbstractNode;
import org.exoplatform.documents.model.NodePermission;
import org.exoplatform.documents.service.DocumentFileService;
import org.exoplatform.services.security.Identity;

import io.meeds.mcp.server.plugin.McpToolCallPrecheck;
import io.meeds.mcp.server.util.McpToolRights;

/**
 * Refuses to delete, share, publish, hide or move a file before its user is
 * asked to approve it, when they have no right to (EXO-98516). The rights read
 * are those of the user it is asked about, whoever the thread's user is: it is
 * asked for each of those who may approve a request, and by an automation with
 * nobody signed in. It changes
 * nothing and refuses nothing the tool would let run; {@link DocumentMcpTool}
 * and the store read the rights again when the call runs. The right to add in
 * the folder a file goes to isn't read here: the store tells it.
 */
@Service(DocumentRightsPrecheck.BEAN_NAME)
@Profile("mcp-server")
public class DocumentRightsPrecheck implements McpToolCallPrecheck {

  /** The bean's name, unique across the add-ons' prechecks. */
  public static final String               BEAN_NAME = "documentRightsPrecheck";

  private static final String              DELETE    = "delete_document";

  private static final Map<String, String> ACTIONS   = Map.of(DELETE,
                                                              "delete '%s'",
                                                              "share_document",
                                                              "share '%s'",
                                                              "create_public_link",
                                                              "create a public link for '%s'",
                                                              "set_document_visibility",
                                                              "hide or show '%s'",
                                                              "move_document",
                                                              "move '%s'");

  /** They act on a shortcut itself, whose rights aren't its target's. */
  private static final Set<String>         ITEM_ITSELF = Set.of(DELETE, "set_document_visibility", "move_document");

  private static final String              EDITOR    = "Someone who can edit it";

  private static final String              DELETER   = "Its creator, or someone who has the right to delete it,";

  private final DocumentFileService        documentFileService;

  /**
   * @param documentFileService reads the file as its user, and their rights
   */
  @Autowired
  public DocumentRightsPrecheck(DocumentFileService documentFileService) {
    this.documentFileService = documentFileService;
  }

  /**
   * @param toolName the MCP tool name
   * @return true for the tools that delete, share, publish, hide or move a file
   */
  @Override
  public boolean supports(String toolName) {
    return toolName != null && ACTIONS.containsKey(toolName);
  }

  /**
   * @param toolName the MCP tool name
   * @return true for every tool this precheck supports
   */
  @Override
  public boolean checksRights(String toolName) {
    return supports(toolName);
  }

  /**
   * @param toolName the MCP tool name
   * @param arguments the call arguments, camel-case keys
   * @param username the user the call runs as
   * @throws IllegalArgumentException with a text written for the assistant when
   *           the user has no right, or can't read the file
   */
  @Override
  public void check(String toolName, Map<String, Object> arguments, String username) {
    Object value = arguments.get("documentId");
    String documentId = value == null ? null : String.valueOf(value);
    if (StringUtils.isBlank(documentId)) {
      return;
    }
    Identity user = identity(username);
    AbstractNode document = read(documentId, user);
    if (ITEM_ITSELF.contains(toolName) && !StringUtils.equals(documentId, document.getId())) {
      // a shortcut: what is read here is its target
      return;
    }
    boolean delete = DELETE.equals(toolName);
    if (!(delete ? canDelete(document, username) : documentFileService.hasEditPermissionOnDocumentAsIdentity(documentId, user))) {
      throw McpToolRights.notAllowed(ACTIONS.get(toolName).formatted(document.getName()), delete ? DELETER : EDITOR);
    }
  }

  /**
   * @param username the user
   * @return who they are for the store, whoever the thread's user is, even
   *         when they aren't signed in; null for someone unknown, who reads
   *         nothing
   */
  private Identity identity(String username) {
    try {
      return documentFileService.getAclUserIdentity(username);
    } catch (IllegalAccessException e) {
      // nothing is read for someone unknown
      throw McpToolRights.notFound();
    }
  }

  /**
   * @param documentId the file's id
   * @param user who reads it
   * @return the file, a shortcut being answered as its target
   * @throws IllegalArgumentException when the user can't read it, or when it
   *           doesn't exist
   */
  private AbstractNode read(String documentId, Identity user) {
    AbstractNode document = documentFileService.getDocumentByIdAsIdentity(documentId, user);
    if (document == null) {
      throw McpToolRights.notFound();
    }
    return document;
  }

  /**
   * @param document the file
   * @param username the user
   * @return false only when the file is known not to be theirs to delete
   */
  private boolean canDelete(AbstractNode document, String username) {
    NodePermission access = document.getAcl();
    return access == null || access.isCanDelete() || StringUtils.equals(document.getCreatorUserName(), username);
  }

}
