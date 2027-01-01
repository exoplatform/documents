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
package org.exoplatform.documents.mcp.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A public (anonymous) share link created for a document, with its optional
 * expiration date and whether a password protects it: the password itself is
 * never answered, as the answer of a tool is shown and kept.
 */
@JsonInclude(Include.NON_EMPTY)
public record DocumentPublicLinkModel(@JsonProperty("document_id") String documentId,
                                      @JsonProperty("url") String url,
                                      @JsonProperty("password_protected") boolean passwordProtected,
                                      @JsonProperty("expiration_date") String expirationDate) {
}
