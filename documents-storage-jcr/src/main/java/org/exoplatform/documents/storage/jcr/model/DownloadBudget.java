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

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;

import org.exoplatform.commons.utils.PropertyManager;
import org.exoplatform.documents.model.DownloadTooLargeException;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

/**
 * What one download may visit and copy before it is refused: every node it
 * visits is one item, and every byte written to its copy counts. The limits
 * are the platform properties {@value #MAX_ITEMS_PROPERTY} and
 * {@value #MAX_SIZE_MB_PROPERTY}; a value that is not a whole number from 1 to
 * {@value #MAX_PROPERTY_VALUE} leaves the default and is reported by one warning
 * that names the property.
 * <p>
 * Not thread-safe: one download thread charges it.
 */
public class DownloadBudget {

  /** The most nodes one download visits. */
  public static final String MAX_ITEMS_PROPERTY     = "exo.documents.download.maxItems";

  /** The most megabytes one download copies, before its compression. */
  public static final String MAX_SIZE_MB_PROPERTY   = "exo.documents.download.maxSizeMb";

  public static final long   DEFAULT_MAX_ITEMS      = 100_000;

  public static final long   DEFAULT_MAX_SIZE_MB    = 10_240;

  /** The largest value either property takes: it keeps the size in bytes within a long. */
  public static final long   MAX_PROPERTY_VALUE     = Integer.MAX_VALUE - 1L;

  private static final Log   LOG                    = ExoLogger.getLogger(DownloadBudget.class);

  private static final long  BYTES_PER_MB           = 1024L * 1024L;

  private final long         maxItems;

  private final long         maxBytes;

  private long               items;

  private long               bytes;

  private DownloadBudget(long maxItems, long maxBytes) {
    this.maxItems = maxItems;
    this.maxBytes = maxBytes;
  }

  /**
   * @return a budget with the limits the platform properties set, for one
   *         download
   */
  public static DownloadBudget fromConfiguration() {
    return new DownloadBudget(getLongProperty(MAX_ITEMS_PROPERTY, DEFAULT_MAX_ITEMS),
                              getLongProperty(MAX_SIZE_MB_PROPERTY, DEFAULT_MAX_SIZE_MB) * BYTES_PER_MB);
  }

  /**
   * Counts one more node visited.
   *
   * @throws DownloadTooLargeException when the download has visited more nodes
   *           than it may
   */
  public void chargeItem() {
    items++;
    if (items > maxItems) {
      throw new DownloadTooLargeException("The download visits more than %d items".formatted(maxItems));
    }
  }

  /**
   * Counts bytes about to be written to the copy.
   *
   * @param count the number of bytes
   * @throws DownloadTooLargeException when the download has copied more than
   *           it may
   */
  public void chargeBytes(long count) {
    bytes += count;
    if (bytes > maxBytes) {
      throw new DownloadTooLargeException("The download copies more than %d MB".formatted(maxBytes / BYTES_PER_MB));
    }
  }

  private static long getLongProperty(String name, long defaultValue) {
    String configured = StringUtils.trim(PropertyManager.getProperty(name));
    if (StringUtils.isBlank(configured)) {
      return defaultValue;
    }
    long value = NumberUtils.toLong(configured, -1);
    if (value > 0 && value <= MAX_PROPERTY_VALUE) {
      return value;
    }
    LOG.warn("The value '{}' of {} is not a whole number from 1 to {}, the default {} applies",
             configured,
             name,
             MAX_PROPERTY_VALUE,
             defaultValue);
    return defaultValue;
  }

}
