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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.services.jcr.ext.common.SessionProvider;

/**
 * The stream of a document's content closes the provider of the session that
 * backs it: once, after the value's stream, when it is closed, read to its end
 * or failing, and never while the content can still be read.
 */
class SessionBoundInputStreamTest {

  private static final byte[] CONTENT = "the content of a document".getBytes(StandardCharsets.UTF_8);

  private SessionProvider     sessionProvider;

  private final AtomicBoolean providerClosed = new AtomicBoolean();

  private final AtomicBoolean valueClosed    = new AtomicBoolean();

  private final AtomicInteger valueCloses    = new AtomicInteger();

  @BeforeEach
  void setUp() {
    sessionProvider = mock(SessionProvider.class);
    doAnswer(invocation -> {
      providerClosed.set(true);
      return null;
    }).when(sessionProvider).close();
  }

  @Test
  void theProviderStaysOpenWhileTheContentIsRead() throws IOException {
    SessionBoundInputStream stream = new SessionBoundInputStream(value(CONTENT), sessionProvider);

    byte[] firstBytes = new byte[5];
    assertEquals(5, stream.read(firstBytes));
    assertEquals(CONTENT[5], stream.read());

    assertFalse(providerClosed.get());
    verify(sessionProvider, never()).close();
  }

  @Test
  void readingTheWholeContentLeavesItIntactAndClosesTheProviderOnce() throws IOException {
    SessionBoundInputStream stream = new SessionBoundInputStream(value(CONTENT), sessionProvider);

    assertArrayEquals(CONTENT, stream.readAllBytes());
    stream.close();

    verify(sessionProvider, times(1)).close();
    assertEquals(1, valueCloses.get());
  }

  @Test
  void reachingTheEndByASingleByteReadClosesTheProvider() throws IOException {
    SessionBoundInputStream stream = new SessionBoundInputStream(value(new byte[] { 7 }), sessionProvider);

    assertEquals(7, stream.read());
    assertFalse(providerClosed.get());
    assertEquals(-1, stream.read());

    assertTrue(providerClosed.get());
    verify(sessionProvider, times(1)).close();
  }

  @Test
  void closingBeforeTheEndClosesTheValueThenTheProviderOnce() throws IOException {
    InputStream value = new ByteArrayInputStream(CONTENT) {
      @Override
      public void close() throws IOException {
        assertFalse(providerClosed.get(), "the provider is closed before the value's stream");
        valueClosed.set(true);
        valueCloses.incrementAndGet();
        super.close();
      }
    };
    SessionBoundInputStream stream = new SessionBoundInputStream(value, sessionProvider);
    assertEquals(CONTENT[0], stream.read());

    stream.close();
    stream.close();

    assertTrue(valueClosed.get());
    assertEquals(1, valueCloses.get());
    verify(sessionProvider, times(1)).close();
  }

  @Test
  void aFailedReadClosesTheProvider() {
    SessionBoundInputStream stream = new SessionBoundInputStream(failingValue(), sessionProvider);

    assertThrows(IOException.class, () -> stream.read(new byte[4]));

    verify(sessionProvider, times(1)).close();
    assertEquals(1, valueCloses.get());
  }

  @Test
  void aFailedSingleByteReadClosesTheProvider() {
    SessionBoundInputStream stream = new SessionBoundInputStream(failingValue(), sessionProvider);

    assertThrows(IOException.class, stream::read);

    verify(sessionProvider, times(1)).close();
  }

  @Test
  void theProviderIsClosedEvenWhenTheValueFailsToClose() {
    InputStream value = new ByteArrayInputStream(CONTENT) {
      @Override
      public void close() throws IOException {
        throw new IOException("close failed");
      }
    };
    SessionBoundInputStream stream = new SessionBoundInputStream(value, sessionProvider);

    assertThrows(IOException.class, stream::close);

    verify(sessionProvider, times(1)).close();
  }

  @Test
  void aValueThatFailsToCloseAtTheEndDoesNotFailTheRead() throws IOException {
    InputStream value = new ByteArrayInputStream(CONTENT) {
      @Override
      public void close() throws IOException {
        throw new IOException("close failed");
      }
    };
    SessionBoundInputStream stream = new SessionBoundInputStream(value, sessionProvider);

    assertArrayEquals(CONTENT, stream.readAllBytes());

    verify(sessionProvider, times(1)).close();
  }

  private InputStream value(byte[] content) {
    return new ByteArrayInputStream(content) {
      @Override
      public void close() throws IOException {
        assertFalse(providerClosed.get(), "the provider is closed before the value's stream");
        valueClosed.set(true);
        valueCloses.incrementAndGet();
        super.close();
      }
    };
  }

  private InputStream failingValue() {
    return new InputStream() {
      @Override
      public int read() throws IOException {
        throw new IOException("read failed");
      }

      @Override
      public int read(byte[] buffer, int offset, int length) throws IOException {
        throw new IOException("read failed");
      }

      @Override
      public void close() {
        valueCloses.incrementAndGet();
      }
    };
  }

}
