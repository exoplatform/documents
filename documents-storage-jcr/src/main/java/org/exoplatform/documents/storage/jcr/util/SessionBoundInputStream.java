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
package org.exoplatform.documents.storage.jcr.util;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;

import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

/**
 * A stream over a value that a repository session backs, which owns the
 * {@link SessionProvider} of that session: the provider is closed once, and
 * only after the value's stream, when the stream is closed, when it has been
 * read to its end, or when a read of it fails. The content is read as it is
 * asked for, never copied.
 */
public class SessionBoundInputStream extends FilterInputStream {

  private static final Log        LOG      = ExoLogger.getLogger(SessionBoundInputStream.class);

  private final SessionProvider   sessionProvider;

  private final AtomicBoolean     released = new AtomicBoolean();

  /**
   * @param content the stream of the value, read through the provider's session
   * @param sessionProvider the provider the stream closes once it is done
   */
  public SessionBoundInputStream(InputStream content, SessionProvider sessionProvider) {
    super(content);
    this.sessionProvider = sessionProvider;
  }

  @Override
  public int read() throws IOException {
    try {
      int read = super.read();
      if (read < 0) {
        releaseQuietly();
      }
      return read;
    } catch (IOException | RuntimeException e) {
      releaseQuietly();
      throw e;
    }
  }

  @Override
  public int read(byte[] buffer, int offset, int length) throws IOException {
    try {
      int read = super.read(buffer, offset, length);
      if (read < 0) {
        releaseQuietly();
      }
      return read;
    } catch (IOException | RuntimeException e) {
      releaseQuietly();
      throw e;
    }
  }

  @Override
  public void close() throws IOException {
    if (released.compareAndSet(false, true)) {
      try {
        super.close();
      } finally {
        sessionProvider.close();
      }
    }
  }

  private void releaseQuietly() {
    try {
      close();
    } catch (IOException e) {
      LOG.debug("The stream of a document's content failed to close", e);
    }
  }

}
