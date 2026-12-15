/*
 * Copyright (C) 2026 eXo Platform SAS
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
package org.exoplatform.documents.storage.jcr.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.stream.Stream;

import javax.jcr.Node;
import javax.jcr.Property;
import javax.jcr.Session;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import org.exoplatform.commons.utils.PropertyManager;
import org.exoplatform.container.configuration.ConfigurationManager;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.documents.model.DocumentTextContent;
import org.exoplatform.documents.model.DocumentTextContent.Status;
import org.exoplatform.documents.storage.jcr.util.NodeTypeConstants;
import org.exoplatform.services.document.impl.tika.TikaDocumentReaderServiceImpl;
import org.exoplatform.services.jcr.core.ExtendedSession;

/**
 * The text extraction of the file types only Tika serves, through the
 * platform's own reader service configured with the platform's
 * {@code tika-config.xml}, as the documents' on-the-fly text extraction
 * reads them. The service has no reader registered ahead of Tika, as the
 * platform's has for HTML, PDF and plain text: those types are not read here.
 * RTF, CSV and TSV are read by Tika's RTF and plain-text parsers.
 */
class DocumentTextExtractorTikaTypesTest {

  private static final String   DOCUMENT_ID      = "b9098fb4c0a800f82218fdba71def5ed";

  private static final String   TIKA_CONFIG_PATH = "jar:/conf/portal/tika-config.xml";

  private static final String   ALL_TYPES        = ".*";

  @FunctionalInterface
  private interface MimeTypeSetter {
    void accept(String mimeType) throws Exception;
  }

  private DocumentTextExtractor extractor;

  private MimeTypeSetter        storedMimeType;

  private String                supportedMimeTypes;

  private byte[]                binary;

  /**
   * Opens the extractor on a mocked session, with the property listing the
   * extracted types set to the given value.
   *
   * @param supportedTypes the value of the supported types property, blank for its default
   * @throws Exception when the platform's Tika configuration cannot be read
   */
  private void openExtractor(String supportedTypes) throws Exception {
    supportedMimeTypes = PropertyManager.getProperty(DocumentTextExtractor.SUPPORTED_MIME_TYPES_PROPERTY);
    PropertyManager.setProperty(DocumentTextExtractor.SUPPORTED_MIME_TYPES_PROPERTY, supportedTypes);

    ConfigurationManager configurationManager = mock(ConfigurationManager.class);
    when(configurationManager.getInputStream(TIKA_CONFIG_PATH)).thenAnswer(invocation -> {
      InputStream config = getClass().getResourceAsStream("/conf/portal/tika-config.xml");
      assertNotNull(config, "tika-config.xml is expected on the classpath");
      return config;
    });
    InitParams params = new InitParams();
    ValueParam tikaConfiguration = new ValueParam();
    tikaConfiguration.setName(TikaDocumentReaderServiceImpl.TIKA_CONFIG_PATH);
    tikaConfiguration.setValue(TIKA_CONFIG_PATH);
    params.addParam(tikaConfiguration);
    TikaDocumentReaderServiceImpl readerService = new TikaDocumentReaderServiceImpl(configurationManager, params);
    verify(configurationManager).getInputStream(TIKA_CONFIG_PATH);

    ExtendedSession session = mock(ExtendedSession.class);
    Node node = mock(Node.class);
    Node content = mock(Node.class);
    Property data = mock(Property.class);
    when(session.getNodeByIdentifier(DOCUMENT_ID)).thenReturn(node);
    when(node.isNodeType(NodeTypeConstants.NT_FILE)).thenReturn(true);
    when(node.hasNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(true);
    when(node.getNode(NodeTypeConstants.JCR_CONTENT)).thenReturn(content);
    when(content.hasProperty(NodeTypeConstants.JCR_DATA)).thenReturn(true);
    when(content.hasProperty(NodeTypeConstants.JCR_MIME_TYPE)).thenReturn(true);
    when(content.getProperty(NodeTypeConstants.JCR_DATA)).thenReturn(data);
    when(data.getLength()).thenAnswer(invocation -> (long) binary.length);
    when(data.getStream()).thenAnswer(invocation -> new ByteArrayInputStream(binary));
    storedMimeType = mimeType -> {
      Property mimeTypeProperty = mock(Property.class);
      when(mimeTypeProperty.getString()).thenReturn(mimeType);
      when(content.getProperty(NodeTypeConstants.JCR_MIME_TYPE)).thenReturn(mimeTypeProperty);
    };

    extractor = new DocumentTextExtractor(null, readerService, 10L * 1024 * 1024, 10000, 20000) {
      @Override
      protected Session openSystemSession() {
        return session;
      }
    };
  }

  /**
   * Puts the supported types property back.
   */
  @AfterEach
  void tearDown() {
    if (extractor != null) {
      extractor.shutdown();
    }
    // a blank value is the property unset: the extractor then reads its default
    PropertyManager.setProperty(DocumentTextExtractor.SUPPORTED_MIME_TYPES_PROPERTY,
                                supportedMimeTypes == null ? "" : supportedMimeTypes);
  }

  @ParameterizedTest(name = "{0} read with the default supported types: {3}")
  @MethodSource("fileTypes")
  void extractsOnlyWhatTheDefaultSupportedTypesRead(String type,
                                                    String mimeType,
                                                    String resource,
                                                    Status defaultStatus,
                                                    Status status,
                                                    String expectedText) throws Exception {
    openExtractor("");

    DocumentTextContent text = extract(mimeType, resource);

    assertEquals(defaultStatus, text.status(), type);
    if (defaultStatus == Status.EXTRACTED) {
      assertEquals(expectedText, text.text(), type);
    }
  }

  @ParameterizedTest(name = "{0} read with every type supported: {4}")
  @MethodSource("fileTypes")
  void extractsTheTextOfEveryTypeOnlyTikaServes(String type,
                                                String mimeType,
                                                String resource,
                                                Status defaultStatus,
                                                Status status,
                                                String expectedText) throws Exception {
    openExtractor(ALL_TYPES);

    DocumentTextContent text = extract(mimeType, resource);

    assertEquals(status, text.status(), type);
    if (status == Status.EXTRACTED) {
      assertEquals(expectedText, text.text(), type);
    }
  }

  private DocumentTextContent extract(String mimeType, String resource) throws Exception {
    try (InputStream stream = getClass().getResourceAsStream("/tika-types/" + resource)) {
      assertNotNull(stream, resource);
      binary = stream.readAllBytes();
    }
    storedMimeType.accept(mimeType);
    return extractor.extract(DOCUMENT_ID);
  }

  /**
   * One row per type: its name, the stored type, the fixture, the status with
   * the default supported types, the status with every type supported and the
   * text.
   *
   * @return the rows
   */
  static Stream<Arguments> fileTypes() {
    String vnd = "application/vnd.";
    return Stream.of(
        Arguments.of("svg", "image/svg+xml", "sample.svg", Status.UNSUPPORTED_FORMAT, Status.EXTRACTED,
                     " \n   Svgtitle quarterly diagram\n   Svgdesc describes the picture\n"
                         + "      Svgcreator Doe Svgsubject\n   Svgtext hello vector\n\n"),
        Arguments.of("visio", vnd + "visio", "sample.vsd", Status.EXTRACTED, Status.EXTRACTED,
                     "My\n\nfirst test\n\nwith visio\n\n"),
        // unreadable: tika-config.xml lists xlsb under OfficeParser, which does not read an Office XML package
        Arguments.of("xlsb", vnd + "ms-excel.sheet.binary.macroenabled.12", "sample.xlsb", Status.UNREADABLE,
                     Status.UNREADABLE, null),
        Arguments.of("xltx", vnd + "openxmlformats-officedocument.spreadsheetml.template", "sample.xltx",
                     Status.EXTRACTED, Status.EXTRACTED, "Sheet1\n\tXltxcell alpha\tXltxcell beta\n\n\n"),
        Arguments.of("xlsm", vnd + "ms-excel.sheet.macroenabled.12", "sample.xlsm", Status.EXTRACTED,
                     Status.EXTRACTED, "Sheet1\n\tXlsmcell alpha\tXlsmcell beta\n\n\n"),
        Arguments.of("potx", vnd + "openxmlformats-officedocument.presentationml.template", "sample.potx",
                     Status.EXTRACTED, Status.EXTRACTED, "Potx slide heading\nPotx slide body\n\n\n"),
        Arguments.of("ott", vnd + "oasis.opendocument.text-template", "sample.ott", Status.EXTRACTED,
                     Status.EXTRACTED, "Ottparagraph one\nOttparagraph two\n"),
        Arguments.of("ots", vnd + "oasis.opendocument.spreadsheet-template", "sample.ots", Status.EXTRACTED,
                     Status.EXTRACTED, "\tOtscell one\n\tOtscell two\n\n\n"),
        Arguments.of("png", "image/png", "sample.png", Status.UNSUPPORTED_FORMAT, Status.NO_TEXT, null),
        Arguments.of("jpeg", "image/jpeg", "sample.jpg", Status.UNSUPPORTED_FORMAT, Status.NO_TEXT, null),
        Arguments.of("gif", "image/gif", "sample.gif", Status.UNSUPPORTED_FORMAT, Status.NO_TEXT, null),
        Arguments.of("bmp", "image/bmp", "sample.bmp", Status.UNSUPPORTED_FORMAT, Status.NO_TEXT, null),
        Arguments.of("tiff", "image/tiff", "sample.tiff", Status.UNSUPPORTED_FORMAT, Status.NO_TEXT, null),
        Arguments.of("aiff", "audio/x-aiff", "sample.aiff", Status.UNSUPPORTED_FORMAT, Status.NO_TEXT, null),
        Arguments.of("msoffice", "application/x-tika-msoffice", "sample-msoffice.xls", Status.UNSUPPORTED_FORMAT,
                     Status.EXTRACTED, "Sheet1\n\tMsoffice cell alpha\tMsoffice cell beta\n\n\n"),
        Arguments.of("class", "application/x-tika-java-class", "sample-class.bin", Status.UNSUPPORTED_FORMAT,
                     Status.EXTRACTED,
                     "public synchronized class Sample {\n    private String greeting;\n    public void Sample();\n"
                         + "    public String hello(String);\n}\n\n"),
        Arguments.of("mp3", "audio/mpeg", "sample.mp3", Status.UNSUPPORTED_FORMAT, Status.EXTRACTED,
                     "Mp3title song\nMp3artist Band\nMp3album Record\n2020\nRock\n0.20897959\n"),
        Arguments.of("midi", "audio/midi", "sample.mid", Status.UNSUPPORTED_FORMAT, Status.EXTRACTED,
                     "Miditrack melodyMiditext remark\n"),
        Arguments.of("wav", "audio/x-wav", "sample.wav", Status.UNSUPPORTED_FORMAT, Status.NO_TEXT, null),
        Arguments.of("au", "audio/basic", "sample.au", Status.UNSUPPORTED_FORMAT, Status.NO_TEXT, null),
        Arguments.of("rtf as application/rtf", "application/rtf", "sample.rtf", Status.UNSUPPORTED_FORMAT,
                     Status.EXTRACTED, "Rtfparagraph one\nRtfparagraph two\n\n"),
        Arguments.of("rtf as text/rtf", "text/rtf", "sample.rtf", Status.EXTRACTED, Status.EXTRACTED,
                     "Rtfparagraph one\nRtfparagraph two\n\n"),
        Arguments.of("csv", "text/csv", "sample.csv", Status.EXTRACTED, Status.EXTRACTED,
                     "Csvname,Csvcity\nCsvalpha,Csvbeta\n\n"),
        Arguments.of("tsv", "text/tab-separated-values", "sample.tsv", Status.EXTRACTED, Status.EXTRACTED,
                     "Tsvname\tTsvcity\nTsvalpha\tTsvbeta\n\n"));
  }

}
