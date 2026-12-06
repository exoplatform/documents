/**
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
package org.exoplatform.documents.mcp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.net.URL;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.Test;
import org.springframework.beans.factory.ObjectProvider;

import io.meeds.mcp.server.constant.Origin;
import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.SpaceScopeDeclaration;
import io.meeds.mcp.server.model.SpaceScopeRefusedException;
import io.meeds.mcp.server.plugin.SpaceScopeResolver;
import io.meeds.mcp.server.service.McpToolSpaceScopeService;
import io.meeds.mcp.server.util.McpToolUtils;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pins the {@code space_scope} declarations the documents add-on ships: which
 * document tools a call limited to one space may use, and how.
 * <p>
 * The tools reaching a document or a folder by its node id declare it as an
 * object argument of the {@code document} resolver, in the {@code hex32}
 * format: the resolver tells the space whose drive holds the node itself,
 * and none for a shortcut, a share link or a node outside a space's drive.
 * A read listing a folder shows its shortcut entries without following them;
 * opening what a shortcut stands for goes through the same resolver, which
 * refuses it. A write is declared when its whole effect stays in the space
 * of the node it names and it takes a single node id, and also a move, a
 * copy or a shortcut, whose destination folder {@code DocumentMcpTool}
 * checks is in the same space, a new version from inline content only, and
 * the node's visibility (which may also mark some of a folder's direct
 * children, all in the same space).
 * <p>
 * A digital worker (EXO-95280, EXO-95282) also
 * searches its space's documents, reads a folder tree of its space, and
 * trashes, restores from the trash, restores a version of, shares with a
 * member and publicly links a node of its space: the search's space is the
 * call's, filled by the scope; the tree is pruned to the space's drive, a
 * share goes to the space's members only, both checked by
 * {@code DocumentMcpTool}; a trashed node is placed by the space it was
 * deleted from ({@link TrashedDocumentSpaceScopeResolver}), a version by its
 * file's ({@link DocumentVersionSpaceScopeResolver}); and trashing, sharing
 * and linking need an asker who could do it in person ({@code editor}).
 */
public class DocumentToolDefinitionSpaceScopeTest {

  /** The role each space-scoped write declares in {@code space_role}. */
  private static final Map<String, String> SPACE_ROLES = Map.ofEntries(Map.entry("add_document_version", "redactor"),
                                                                       Map.entry("create_public_link", "editor"),
                                                                       Map.entry("delete_document", "editor"),
                                                                       Map.entry("restore_document_version", "editor"),
                                                                       Map.entry("share_document", "editor"),
                                                                       Map.entry("undo_delete_document", "manager"),
                                                                       Map.entry("copy_document", "redactor"),
                                                                       Map.entry("create_document", "redactor"),
                                                                       Map.entry("create_document_from_template", "redactor"),
                                                                       Map.entry("create_document_shortcut", "redactor"),
                                                                       Map.entry("create_folder", "redactor"),
                                                                       Map.entry("duplicate_document", "redactor"),
                                                                       Map.entry("move_document", "redactor"),
                                                                       Map.entry("rename_document", "redactor"),
                                                                       Map.entry("set_document_visibility", "redactor"),
                                                                       Map.entry("update_document_description", "redactor"));

  private static final String      ROOT_BY_SPACE  = "get_root_folder_by_space";

  private static final String      SEARCH         = "search_documents";

  private static final String      NODE_ID        = "be0688cd7f00010134384ab7e1b15a48";

  private static final String      OTHER_NODE_ID  = "00000000000000000000000000000001";

  private static final long        SPACE_ID       = 12L;

  /**
   * Reads by node id: the id's argument and the other arguments a call may
   * carry.
   */
  private static final Map<String, List<String>> READS = Map.ofEntries(
                                                                      Map.entry("get_document_by_id", List.of("document_id")),
                                                                      Map.entry("get_document_content_by_id", List.of("document_id")),
                                                                      Map.entry("get_document_outline", List.of("document_id")),
                                                                      Map.entry("read_document_text", List.of("document_id", "offset", "max_chars", "section")),
                                                                      Map.entry("get_document_transcription_by_id", List.of("document_id", "timestamps")),
                                                                      Map.entry("get_transcript_excerpt", List.of("document_id", "chapter", "from", "to")),
                                                                      Map.entry("list_document_versions", List.of("document_id")),
                                                                      Map.entry("get_document_permissions", List.of("document_id")),
                                                                      Map.entry("get_document_access", List.of("document_id")),
                                                                      Map.entry("get_documents_by_folder_id", List.of("folder_id", "files_only", "folders_only", "offset", "limit")),
                                                                      Map.entry("get_folder_tree", List.of("folder_id", "with_children")),
                                                                      Map.entry("list_folder_children", List.of("folder_id", "offset", "limit", "updated_since")));

  /**
   * Writes by node id, whose whole effect stays in the space of that node.
   */
  private static final Map<String, List<String>> WRITES = Map.of("create_folder", List.of("parent_folder_id", "name"),
                                                                 "create_document", List.of("parent_folder_id", "name", "content"),
                                                                 "create_document_from_template",
                                                                 List.of("parent_folder_id", "name", "document_type"),
                                                                 "rename_document", List.of("document_id", "new_name"),
                                                                 "update_document_description",
                                                                 List.of("document_id", "html_description"),
                                                                 "duplicate_document", List.of("document_id", "prefix"));

  /**
   * Writes by node id that take a second node or content: the destination
   * folder of a move, a copy
   * or a shortcut, which {@code DocumentMcpTool} checks is in the call's
   * space, a move always keeping both nodes on a name clash (its
   * {@code createNewVersion} conflict action removes the moved node outright,
   * past the trash and its shortcuts elsewhere); a new version from inline
   * content or bytes, never a url or a chat attachment; and the node's
   * visibility, which marks the node and, for a folder, possibly some of its
   * direct children, all in the node's space.
   * The id's argument first, then the accepted ones.
   */
  private static final Map<String, List<String>> SECOND_NODE_WRITES =
                                                                     Map.of("move_document",
                                                                            List.of("document_id", "destination_folder_id"),
                                                                            "copy_document", List.of("document_id", "destination_folder_id"),
                                                                            "create_document_shortcut",
                                                                            List.of("document_id", "destination_folder_id", "conflict_action"),
                                                                            "set_document_visibility", List.of("document_id", "hidden"),
                                                                            "add_document_version",
                                                                            List.of("document_id", "content", "base64", "version_summary"));

  /**
   * The schema arguments of {@link #SECOND_NODE_WRITES} the declarations
   * refuse: a move's conflict action, and a new version's url, chat
   * attachment and upload id (start_upload, which gives one, is not offered
   * in a call limited to a space).
   */
  private static final Map<String, List<String>> REFUSED_ARGUMENTS =
                                                                    Map.of("move_document",
                                                                           List.of("conflict_action"),
                                                                           "add_document_version",
                                                                           List.of("url", "attachment_object_type", "attachment_object_id", "upload_id"));

  /**
   * The writes the space scope covers: the resolver, the object
   * argument, then the accepted arguments. Trashing a node also trashes its
   * shortcuts and shares in other places, as the Documents application does;
   * a share's recipient {@code DocumentMcpTool} checks is a member of the
   * space.
   */
  private static final Map<String, List<String>> RULED_WRITES =
                                                               Map.of("delete_document",
                                                                      List.of(DocumentSpaceScopeResolver.NAME, "document_id"),
                                                                      "undo_delete_document",
                                                                      List.of(TrashedDocumentSpaceScopeResolver.NAME, "document_id"),
                                                                      "restore_document_version",
                                                                      List.of(DocumentVersionSpaceScopeResolver.NAME, "version_id"),
                                                                      "share_document",
                                                                      List.of(DocumentSpaceScopeResolver.NAME, "document_id", "username", "notify"),
                                                                      "create_public_link",
                                                                      List.of(DocumentSpaceScopeResolver.NAME,
                                                                              "document_id",
                                                                              "password",
                                                                              "expiration_date"));

  /**
   * Tools that must stay refused under a space scope, and why:
   * <ul>
   * <li>they size or list across spaces and the user's own drive:
   * {@code get_root_folder_for_user}, {@code get_documents_size};</li>
   * <li>{@code get_folder_breadcrumb} replaces an ancestor by a node taken
   * from a navigation history that clients feed with any symlink id under any
   * owner id, so it may name the folders of another space;</li>
   * <li>they name a node and something else, or leave the node's space:
   * {@code attach_document_to_content}, {@code update_version_summary},
   * {@code upload_document} (a url or a chat attachment);</li>
   * <li>the upload in pieces, as {@code upload_document}: its pieces name an
   * upload, not a node, so no space can be checked on them
   * ({@code start_document_upload}, {@code append_document_upload_chunk});</li>
   * <li>the favorites belong to the user.</li>
   * </ul>
   */
  private static final Set<String> REFUSED = Set.of("get_root_folder_for_user",
                                                    "attach_document_to_content",
                                                    "get_folder_breadcrumb",
                                                    "get_documents_size",
                                                    "upload_document",
                                                    "start_document_upload",
                                                    "append_document_upload_chunk",
                                                    "update_version_summary",
                                                    "favorite_document",
                                                    "unfavorite_document");

  /**
   * Exactly the root folder of a space and the tools above declare a space
   * scope, in the expected shape; every other shipped tool is listed as
   * refused, so a tool added or declared fails here.
   */
  @Test
  public void exactlyTheListedToolsAreDeclaredInTheExpectedShape() {
    Map<String, SimpleToolDefinition> all = shippedTools();
    Set<String> declared = all.entrySet()
                              .stream()
                              .filter(e -> e.getValue().getSpaceScope() != null)
                              .map(Map.Entry::getKey)
                              .collect(Collectors.toSet());
    Set<String> expected = new HashSet<>(READS.keySet());
    expected.addAll(WRITES.keySet());
    expected.addAll(SECOND_NODE_WRITES.keySet());
    expected.addAll(RULED_WRITES.keySet());
    expected.add(ROOT_BY_SPACE);
    expected.add(SEARCH);
    assertEquals(expected, declared);
    Set<String> others = all.keySet().stream().filter(name -> !declared.contains(name)).collect(Collectors.toSet());
    assertEquals(REFUSED, others);

    SpaceScopeDeclaration root = all.get(ROOT_BY_SPACE).getSpaceScope();
    assertTrue(McpToolSpaceScopeService.isReadTool(all.get(ROOT_BY_SPACE)));
    assertTrue(root.isWellFormedFor(false));
    assertTrue(root.isSpaceKind());
    assertEquals("space_id", root.getSpaceArg());
    assertTrue(root.isUseScopeWhenAbsent());
    assertTrue(root.getAllowedArgs() == null || root.getAllowedArgs().isEmpty());
    assertTrue(root.getFalseOnlyArgs() == null || root.getFalseOnlyArgs().isEmpty());

    SpaceScopeDeclaration search = all.get(SEARCH).getSpaceScope();
    assertTrue(McpToolSpaceScopeService.isReadTool(all.get(SEARCH)));
    assertTrue(search.isWellFormedFor(false));
    assertTrue(search.isSpaceKind());
    assertEquals("space_id", search.getSpaceArg());
    assertTrue(search.isUseScopeWhenAbsent());
    assertEquals(List.of("query", "name", "updated_since", "parent_folder_id", "offset", "limit"), search.getAllowedArgs());
    assertEquals(List.of("is_favorites"), search.getFalseOnlyArgs());

    RULED_WRITES.forEach((name, args) -> {
      SimpleToolDefinition tool = all.get(name);
      SpaceScopeDeclaration scope = tool.getSpaceScope();
      assertTrue(name, tool.isRequireApproval());
      assertFalse(name, McpToolSpaceScopeService.isReadTool(tool));
      assertTrue(name, scope.isWellFormedFor(true));
      assertTrue(name, scope.isObjectKind());
      assertEquals(name, "hex32", scope.getIdFormat());
      assertEquals(name, args.get(0), scope.getResolver());
      assertEquals(name, args.get(1), scope.getObjectArg());
      assertEquals(name, args.subList(2, args.size()), scope.getAllowedArgs() == null ? List.of() : scope.getAllowedArgs());
      assertTrue(name, scope.getFalseOnlyArgs() == null || scope.getFalseOnlyArgs().isEmpty());
    });

    READS.forEach((name, args) -> assertObjectDeclaration(all.get(name), name, args, false));
    WRITES.forEach((name, args) -> assertObjectDeclaration(all.get(name), name, args, true));
    SECOND_NODE_WRITES.forEach((name, args) -> {
      SimpleToolDefinition tool = all.get(name);
      SpaceScopeDeclaration scope = tool.getSpaceScope();
      assertTrue(name, tool.isRequireApproval());
      assertFalse(name, McpToolSpaceScopeService.isReadTool(tool));
      assertTrue(name, scope.isWellFormedFor(true));
      assertTrue(name, scope.isObjectKind());
      assertEquals(name, "hex32", scope.getIdFormat());
      assertEquals(name, DocumentSpaceScopeResolver.NAME, scope.getResolver());
      assertEquals(name, args.get(0), scope.getObjectArg());
      assertEquals(name, args.subList(1, args.size()), scope.getAllowedArgs());
      REFUSED_ARGUMENTS.getOrDefault(name, List.of())
                       .forEach(argument -> assertFalse(name + " " + argument, scope.getAllowedArgs().contains(argument)));
    });
  }

  /**
   * Through the real space scope service, a move, a copy, a shortcut, a
   * visibility change and a new version of a node of the call's space run as
   * an approved proposal with the arguments they accept, and are refused for
   * a node of another space, outside a proposal, and with an argument the
   * declaration refuses: a username for each, a move's conflict action, and
   * a url or a chat attachment for a new version. The destination folder is not the space
   * scope's to check: {@code DocumentMcpTool} checks it.
   * Mutants: a declaration dropped, its object argument changed, or an
   * argument added to the accepted ones (the url above all).
   */
  @Test
  public void secondNodeWritesReachTheNodesOfTheSpaceOnly() {
    Map<String, SimpleToolDefinition> all = shippedTools();
    McpToolSpaceScopeService service = new McpToolSpaceScopeService(providerOf(resolver()));
    ActingIdentity reader = ActingIdentity.agent("agent-docs", "DOCS", Origin.MENTION, SPACE_ID);
    ActingIdentity proposal = ActingIdentity.agent("agent-docs", "DOCS", Origin.PROPOSAL, SPACE_ID);
    Map<String, String> values = Map.of("destination_folder_id", "\"" + OTHER_NODE_ID + "\"",
                                        "conflict_action", "\"keepBoth\"",
                                        "hidden", "true",
                                        "content", "\"v2\"",
                                        "base64", "\"AAAA\"",
                                        "version_summary", "\"Second draft\"");

    SECOND_NODE_WRITES.forEach((name, args) -> {
      SimpleToolDefinition tool = all.get(name);
      StringBuilder rest = new StringBuilder();
      args.subList(1, args.size()).forEach(arg -> rest.append(",\"").append(arg).append("\":").append(values.get(arg)));
      String inSpace = "{\"document_id\":\"%s\"%s}".formatted(NODE_ID, rest);
      assertEquals(name, inSpace, service.enforce(name, tool, inSpace, proposal));
      assertThrows(name, SpaceScopeRefusedException.class, () -> service.enforce(name, tool, inSpace, reader));
      String otherSpace = "{\"document_id\":\"%s\"%s}".formatted(OTHER_NODE_ID, rest);
      assertThrows(name, SpaceScopeRefusedException.class, () -> service.enforce(name, tool, otherSpace, proposal));
      String withUser = "{\"document_id\":\"%s\"%s,\"username\":\"mary\"}".formatted(NODE_ID, rest);
      assertThrows(name, SpaceScopeRefusedException.class, () -> service.enforce(name, tool, withUser, proposal));
      REFUSED_ARGUMENTS.getOrDefault(name, List.of()).forEach(argument -> {
        String refused = "{\"document_id\":\"%s\",\"%s\":\"x\"}".formatted(NODE_ID, argument);
        assertThrows(name + " " + argument, SpaceScopeRefusedException.class, () -> service.enforce(name, tool, refused, proposal));
      });
    });
  }

  /**
   * Through the real space scope service and the shipped definitions, with a
   * resolver that puts one node in the call's space and another elsewhere:
   * a read runs for a node of the space and for it only, a write runs for an
   * approved proposal only, an id in any other shape, a missing node id and
   * an argument the declaration doesn't list are refused, and a refused tool
   * stays refused.
   */
  @Test
  public void aCallLimitedToASpaceReachesTheNodesOfThatSpaceOnly() {
    Map<String, SimpleToolDefinition> all = shippedTools();
    McpToolSpaceScopeService service = new McpToolSpaceScopeService(providerOf(resolver()));
    ActingIdentity reader = ActingIdentity.agent("agent-docs", "DOCS", Origin.MENTION, SPACE_ID);
    ActingIdentity proposal = ActingIdentity.agent("agent-docs", "DOCS", Origin.PROPOSAL, SPACE_ID);

    assertEquals("{\"space_id\":12}", service.enforce(ROOT_BY_SPACE, all.get(ROOT_BY_SPACE), "{}", reader));
    READS.forEach((name, args) -> checkTool(service, all.get(name), name, args, reader));
    WRITES.forEach((name, args) -> checkTool(service, all.get(name), name, args, proposal));
    WRITES.forEach((name, args) -> {
      String input = inputOf(args.get(0), NODE_ID);
      assertThrows(name, SpaceScopeRefusedException.class, () -> service.enforce(name, all.get(name), input, reader));
    });
    REFUSED.forEach(name -> {
      String input = "{\"document_id\":\"%s\",\"folder_id\":\"%s\",\"space_id\":12}".formatted(NODE_ID, NODE_ID);
      assertThrows(name, SpaceScopeRefusedException.class, () -> service.enforce(name, all.get(name), input, proposal));
    });
    assertFalse(all.isEmpty());
  }

  /**
   * Through the real space scope service, a call limited to a space can't
   * name a space by its name: {@code space_name} isn't an argument the root
   * folder's declaration accepts, so the server refuses it before the tool
   * runs, whichever space the name designates, alone or beside the scope's
   * own {@code space_id}; the scope's space is reached by leaving the space
   * out. A name can't stand in for an out-of-scope id.
   * Mutants: {@code space_name} added to the accepted arguments.
   */
  @Test
  public void aCallLimitedToASpaceCannotNameASpace() {
    Map<String, SimpleToolDefinition> all = shippedTools();
    SimpleToolDefinition root = all.get(ROOT_BY_SPACE);
    McpToolSpaceScopeService service = new McpToolSpaceScopeService(providerOf(resolver()));
    ActingIdentity reader = ActingIdentity.agent("agent-docs", "DOCS", Origin.MENTION, SPACE_ID);

    for (String input : List.of("{\"space_name\":\"Marketing\"}",
                                "{\"space_name\":\"Legal\"}",
                                "{\"space_id\":12,\"space_name\":\"Marketing\"}",
                                "{\"space_id\":13}")) {
      SpaceScopeRefusedException e = assertThrows(input,
                                                   SpaceScopeRefusedException.class,
                                                   () -> service.enforce(ROOT_BY_SPACE, root, input, reader));
      assertTrue(e.getMessage(), e.getMessage().contains("limited to the space with id 12"));
    }
    assertEquals("{\"space_id\":12}", service.enforce(ROOT_BY_SPACE, root, "{}", reader));
  }

  /**
   * The tools taking a space accept it by its id or by its name, both
   * optional in the schema, and say not to guess an id; the root folder of a
   * space requires neither, so the scope fills its space in.
   * Mutants: a {@code space_name} property dropped, or {@code space_id}
   * required again.
   */
  @Test
  public void theSpaceToolsTakeASpaceByIdOrByName() {
    Map<String, SimpleToolDefinition> all = shippedTools();
    for (String name : List.of(ROOT_BY_SPACE, "search_documents", "share_document")) {
      JsonNode schema = JsonMapper.builder().build().readTree(all.get(name).getInputSchema());
      assertEquals(name, "integer", schema.path("properties").path("space_id").path("type").asString());
      assertEquals(name, "string", schema.path("properties").path("space_name").path("type").asString());
      Set<String> required = new HashSet<>();
      schema.path("required").forEach(node -> required.add(node.asString()));
      assertFalse(name, required.contains("space_id") || required.contains("space_name"));
    }
    assertTrue(all.get(ROOT_BY_SPACE).getDescription().contains("Never guess a space_id"));
  }

  /**
   * Through the real space scope service, a search limited to a space runs
   * in that space: an absent space is filled with the call's, the call's own
   * id and the declared arguments pass, and another space's id, a space name
   * and a favourites-only search are refused before the tool runs. A parent
   * folder passes the scope and {@code DocumentMcpTool} checks it is in the
   * space (EXO-95282).
   * Mutants: the declaration dropped, its {@code when_absent} dropped,
   * {@code space_name} or {@code is_favorites} accepted.
   */
  @Test
  public void aSearchLimitedToASpaceSearchesThatSpace() {
    SimpleToolDefinition search = shippedTools().get(SEARCH);
    McpToolSpaceScopeService service = new McpToolSpaceScopeService(providerOf(resolver()));
    ActingIdentity reader = ActingIdentity.agent("agent-docs", "DOCS", Origin.MENTION, SPACE_ID);
    JsonMapper mapper = JsonMapper.builder().build();

    for (String input : List.of("{\"query\":\"budget\"}",
                                "{\"name\":\"budget.pdf\"}",
                                "{\"query\":\"budget\",\"space_id\":12,\"offset\":0,\"limit\":5,\"is_favorites\":false}",
                                "{\"updated_since\":\"2026-12-01\",\"parent_folder_id\":\"%s\"}".formatted(NODE_ID))) {
      JsonNode sent = mapper.readTree(service.enforce(SEARCH, search, input, reader));
      assertEquals(input, 12L, sent.path("space_id").asLong());
    }
    for (String input : List.of("{\"query\":\"budget\",\"space_id\":13}",
                                "{\"query\":\"budget\",\"space_name\":\"Legal\"}",
                                "{\"query\":\"budget\",\"is_favorites\":true}",
                                "{\"query\":\"budget\",\"username\":\"mary\"}")) {
      assertThrows(input, SpaceScopeRefusedException.class, () -> service.enforce(SEARCH, search, input, reader));
    }
  }

  /**
   * Through the real space scope service and the shipped definitions, the
   * writes the PO's ruling scopes run as an approved proposal for a node of
   * the call's space, with the arguments they accept, each through its own
   * resolver, and are refused for a node of another space, without a node,
   * for a node no resolver places, outside a proposal, and with an argument
   * they don't accept: a space recipient for a share, the call's own space
   * included (EXO-95280, EXO-95282).
   * Mutants: a declaration dropped, its resolver or object argument changed,
   * or {@code space_id} / {@code space_name} accepted by the share.
   */
  @Test
  public void theRuledWritesReachTheNodesOfTheSpaceOnly() {
    Map<String, SimpleToolDefinition> all = shippedTools();
    for (String name : RULED_WRITES.keySet()) {
      List<String> args = RULED_WRITES.get(name);
      // only the resolver the tool names places the nodes: the others answer no space
      SpaceScopeResolver named = resolver(args.get(0));
      List<SpaceScopeResolver> others = new java.util.ArrayList<>();
      for (String resolverName : List.of(DocumentSpaceScopeResolver.NAME,
                                         TrashedDocumentSpaceScopeResolver.NAME,
                                         DocumentVersionSpaceScopeResolver.NAME)) {
        if (!resolverName.equals(args.get(0))) {
          SpaceScopeResolver other = mock(SpaceScopeResolver.class);
          when(other.getName()).thenReturn(resolverName);
          others.add(other);
        }
      }
      McpToolSpaceScopeService service = new McpToolSpaceScopeService(providerOf(named, others.get(0), others.get(1)));
      ActingIdentity reader = ActingIdentity.agent("agent-docs", "DOCS", Origin.MENTION, SPACE_ID);
      ActingIdentity proposal = ActingIdentity.agent("agent-docs", "DOCS", Origin.PROPOSAL, SPACE_ID);
      Map<String, String> values = Map.of("username", "\"mary\"",
                                          "notify", "false",
                                          "password", "\"Long-enough-9\"",
                                          "expiration_date", "1893456000000");
      SimpleToolDefinition tool = all.get(name);
      String idArg = args.get(1);
      StringBuilder rest = new StringBuilder();
      args.subList(2, args.size()).forEach(arg -> rest.append(",\"").append(arg).append("\":").append(values.get(arg)));
      String inSpace = "{\"%s\":\"%s\"%s}".formatted(idArg, NODE_ID, rest);
      assertEquals(name, inSpace, service.enforce(name, tool, inSpace, proposal));
      assertThrows(name, SpaceScopeRefusedException.class, () -> service.enforce(name, tool, inSpace, reader));
      String otherSpace = "{\"%s\":\"%s\"%s}".formatted(idArg, OTHER_NODE_ID, rest);
      assertThrows(name, SpaceScopeRefusedException.class, () -> service.enforce(name, tool, otherSpace, proposal));
      assertThrows(name, SpaceScopeRefusedException.class, () -> service.enforce(name, tool, "{}", proposal));
      String unknown = "{\"%s\":\"%s\"}".formatted(idArg, "00000000000000000000000000000002");
      assertThrows(name, SpaceScopeRefusedException.class, () -> service.enforce(name, tool, unknown, proposal));
      if ("share_document".equals(name)) {
        for (String recipient : List.of("\"space_id\":12", "\"space_id\":13", "\"space_name\":\"Legal\"")) {
          String input = "{\"document_id\":\"%s\",%s}".formatted(NODE_ID, recipient);
          assertThrows(input, SpaceScopeRefusedException.class, () -> service.enforce(name, tool, input, proposal));
        }
      } else {
        String withUser = "{\"%s\":\"%s\",\"username\":\"mary\",\"space_id\":12}".formatted(idArg, NODE_ID);
        assertThrows(name, SpaceScopeRefusedException.class, () -> service.enforce(name, tool, withUser, proposal));
      }
    }
  }

  /**
   * The resolvers the ruled writes name are beans of the profile the
   * document tools live in, named as the definitions call them.
   * Mutants: a resolver's name changed, its {@code @Service} or
   * {@code @Profile} removed.
   */
  @Test
  public void theResolversTheRuledWritesNameAreWired() {
    assertEquals("trashed_document", TrashedDocumentSpaceScopeResolver.NAME);
    assertEquals("document_version", DocumentVersionSpaceScopeResolver.NAME);
    for (Class<?> type : List.of(TrashedDocumentSpaceScopeResolver.class, DocumentVersionSpaceScopeResolver.class)) {
      assertTrue(type.getName(), type.isAnnotationPresent(org.springframework.stereotype.Service.class));
      assertEquals(type.getName(),
                   DocumentMcpTool.class.getAnnotation(org.springframework.context.annotation.Profile.class).value()[0],
                   type.getAnnotation(org.springframework.context.annotation.Profile.class).value()[0]);
    }
  }

  /**
   * Checks one declared tool against the real service.
   *
   * @param service the real space scope service
   * @param tool    the tool's shipped definition
   * @param name    the tool name
   * @param args    the arguments the tool declares, the node id's first
   * @param identity the acting identity that may run the tool
   */
  private static void checkTool(McpToolSpaceScopeService service,
                                SimpleToolDefinition tool,
                                String name,
                                List<String> args,
                                ActingIdentity identity) {
    String idArg = args.get(0);
    String sent = inputOf(idArg, NODE_ID);
    assertEquals(name, sent, service.enforce(name, tool, sent, identity));
    for (String input : List.of(inputOf(idArg, OTHER_NODE_ID),
                                inputOf(idArg, "7"),
                                "{\"%s\":7}".formatted(idArg),
                                inputOf(idArg, NODE_ID.toUpperCase()),
                                inputOf(idArg, " " + NODE_ID),
                                inputOf(idArg, "00000000000000000000000000000002"),
                                "{}")) {
      assertThrows(name + " " + input, SpaceScopeRefusedException.class, () -> service.enforce(name, tool, input, identity));
    }
    String withExtra = "{\"%s\":\"%s\",\"base64\":\"AAAA\"}".formatted(idArg, NODE_ID);
    assertThrows(name, SpaceScopeRefusedException.class, () -> service.enforce(name, tool, withExtra, identity));
  }

  /**
   * @param arg the argument name
   * @param id  its value
   * @return the call's arguments
   */
  private static String inputOf(String arg, String id) {
    return "{\"%s\":\"%s\"}".formatted(arg, id);
  }

  /**
   * Checks the shape of a by-id declaration against the tool's own schema.
   *
   * @param tool  the tool's definition
   * @param name  the tool name
   * @param args  the arguments the tool declares, the node id's first
   * @param write true when the tool is a write
   */
  private static void assertObjectDeclaration(SimpleToolDefinition tool, String name, List<String> args, boolean write) {
    assertNotNull(name, tool);
    SpaceScopeDeclaration scope = tool.getSpaceScope();
    assertEquals(name, write, !McpToolSpaceScopeService.isReadTool(tool));
    assertTrue(name, scope.isWellFormedFor(write));
    assertTrue(name, scope.isObjectKind());
    assertTrue(name, scope.isHexId());
    assertEquals(name, "hex32", scope.getIdFormat());
    assertEquals(name, DocumentSpaceScopeResolver.NAME, scope.getResolver());
    assertEquals(name, args.get(0), scope.getObjectArg());
    assertEquals(name, args.subList(1, args.size()), scope.getAllowedArgs() == null ? List.of() : scope.getAllowedArgs());
    assertTrue(name, scope.getFalseOnlyArgs() == null || scope.getFalseOnlyArgs().isEmpty());
    assertTrue(name, scope.getWhenAbsent() == null);
    JsonNode schema = JsonMapper.builder().build().readTree(tool.getInputSchema());
    Set<String> properties = new HashSet<>();
    schema.path("properties").propertyNames().forEach(properties::add);
    assertTrue(name + " " + properties, properties.containsAll(args));
    Set<String> required = new HashSet<>();
    schema.path("required").forEach(node -> required.add(node.asString()));
    assertTrue(name, required.contains(scope.getObjectArg()));
    assertFalse(name, properties.contains("attachment_object_id") || properties.contains("url") || properties.contains("base64"));
  }

  /**
   * @return a resolver putting {@code NODE_ID} in the call's space and
   *         {@code OTHER_NODE_ID} in another one
   */
  private static SpaceScopeResolver resolver() {
    return resolver(DocumentSpaceScopeResolver.NAME);
  }

  /**
   * @param name the resolver's name
   * @return a resolver of that name putting {@code NODE_ID} in the call's
   *         space and {@code OTHER_NODE_ID} in another one
   */
  private static SpaceScopeResolver resolver(String name) {
    SpaceScopeResolver resolver = mock(SpaceScopeResolver.class);
    when(resolver.getName()).thenReturn(name);
    when(resolver.spaceOf(NODE_ID)).thenReturn(SPACE_ID);
    when(resolver.spaceOf(OTHER_NODE_ID)).thenReturn(13L);
    return resolver;
  }

  /**
   * @param resolver the only contributed resolver
   * @return the provider of the contributed resolvers
   */
  @SuppressWarnings("unchecked")
  private static ObjectProvider<SpaceScopeResolver> providerOf(SpaceScopeResolver... resolvers) {
    ObjectProvider<SpaceScopeResolver> provider = mock(ObjectProvider.class);
    when(provider.orderedStream()).thenAnswer(invocation -> java.util.stream.Stream.of(resolvers));
    return provider;
  }

  /**
   * @return every shipped document tool definition, by name
   */
  private static Map<String, SimpleToolDefinition> shippedTools() {
    try {
      URL classes = DocumentMcpTool.class.getProtectionDomain().getCodeSource().getLocation();
      URL url = new File(new File(classes.toURI()), "ai-tool-definitions.json").toURI().toURL();
      List<SimpleToolDefinition> tools = McpToolUtils.parseToolDefinitions(url);
      return tools.stream().collect(Collectors.toMap(SimpleToolDefinition::getName, tool -> tool));
    } catch (Exception e) {
      throw new IllegalStateException("The document tool definitions couldn't be read", e);
    }
  }

  /**
   * Each space-scoped write declares in {@code space_role} the role the member
   * who asks a digital worker for it must hold in the call's space
   * (EXO-91405), and no space-scoped read declares one. Who may write the
   * space drive, hiding a folder included, follows whether the space has
   * redactors: without any, its folders grant every permission to
   * {@code *:/spaces/<name>} (ecms {@code NewGroupListener}); with some,
   * members only read it and its managers, redactors and publishers write it
   * ({@code DocumentUtils#buildStandardRedactionalSpacePermissions}, applied
   * by {@code DocumentFileServiceImpl#synchronizeSpacePermissions}). That is
   * who may redact in the space ({@code SpaceService#canRedactOnSpace}), so
   * each of them is {@code redactor}; trashing, sharing and publicly linking
   * a node reach beyond the node itself (its shortcuts elsewhere, a new
   * reader, anyone with the link), and restoring a version rewrites a file,
   * so they need an asker who could do it on that very node in person:
   * {@code editor}, which {@link DocumentSpaceScopeResolver#canEdit} and
   * {@link DocumentVersionSpaceScopeResolver#canEdit} answer (EXO-95280).
   * Restoring a node from the trash is asked for by a manager of the space,
   * the role ruled for it: {@code manager}.
   * Mutants: a write's role dropped or changed, or a read given one.
   *
   * @throws Exception when the shipped definitions can't be read
   */
  @Test
  public void spaceScopedWritesDeclareTheAskersSpaceRole() throws Exception {
    Map<String, String> roles = new HashMap<>();
    URL classes = DocumentMcpTool.class.getProtectionDomain().getCodeSource().getLocation();
    JsonNode definitions = JsonMapper.builder().build().readTree(new File(new File(classes.toURI()), "ai-tool-definitions.json"));
    for (JsonNode tool : definitions.path("tools")) {
      String name = tool.path("name").asString();
      JsonNode scope = tool.path("space_scope");
      if (!scope.isObject()) {
        continue;
      }
      if (tool.path("annotations").path("readOnlyHint").asBoolean(false)) {
        assertFalse(name, scope.has("space_role"));
      } else {
        assertTrue(name, scope.has("space_role"));
        roles.put(name, scope.path("space_role").asString());
        if (scope.path("space_admin").asBoolean(false)) {
          assertEquals(name, "manager", roles.get(name));
        }
      }
    }
    assertEquals(SPACE_ROLES, roles);
  }

}
