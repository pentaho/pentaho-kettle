/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/


package org.pentaho.di.trans.steps.xmlinputstream;

import org.apache.commons.lang3.StringUtils;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.di.core.RowSet;
import org.pentaho.di.core.SingleRowRowSet;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.exception.KettleStepException;
import org.pentaho.di.core.logging.LoggingObjectInterface;
import org.pentaho.di.core.row.RowMeta;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.trans.step.RowAdapter;
import org.pentaho.di.trans.steps.mock.StepMockHelper;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.Writer;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.xml.namespace.QName;
import javax.xml.stream.XMLEventFactory;
import javax.xml.stream.XMLEventReader;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.events.XMLEvent;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * @author Tatsiana_Kasiankova
 * 
 */
public class XMLInputStreamTest {
  private static final String INCORRECT_XML_DATA_VALUE_MESSAGE = "Incorrect xml data value - ";
  private static final String INCORRECT_XML_DATA_NAME_MESSAGE = "Incorrect xml data name - ";
  private static final String INCORRECT_XML_PATH_MESSAGE = "Incorrect xml path - ";
  private static final String INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE = "Incorrect xml data type description - ";

  private static final String ATTRIBUTE_2 = "ATTRIBUTE_2";

  private static final String ATTRIBUTE_1 = "ATTRIBUTE_1";

  private static final int START_ROW_IN_XML_TO_VERIFY = 9;

  private static StepMockHelper<XMLInputStreamMeta, XMLInputStreamData> stepMockHelper;

  private XMLInputStreamMeta xmlInputStreamMeta;

  private XMLInputStreamData xmlInputStreamData;

  private TestRowListener rl;

  private int typeDescriptionPos = 0;
  private int pathPos = 1;
  private int dataNamePos = 2;
  private int dataValue = 3;

  @Before
  public void setUp() throws KettleException {
    stepMockHelper =
        new StepMockHelper<XMLInputStreamMeta, XMLInputStreamData>( "XMLInputStreamTest", XMLInputStreamMeta.class,
            XMLInputStreamData.class );
    when( stepMockHelper.logChannelInterfaceFactory.create( any(), any( LoggingObjectInterface.class ) ) ).thenReturn(
        stepMockHelper.logChannelInterface );
    when( stepMockHelper.trans.isRunning() ).thenReturn( true );

    xmlInputStreamMeta = new XMLInputStreamMeta();
    xmlInputStreamMeta.setDefault();

    xmlInputStreamData = new XMLInputStreamData();
    rl = new TestRowListener();

    // Turn off several options.
    // So there are fields: xml_data_type_description - xml_path - xml_data_name - xml_data_value
    xmlInputStreamMeta.setIncludeXmlParentPathField( false );
    xmlInputStreamMeta.setIncludeXmlParentElementIDField( false );
    xmlInputStreamMeta.setIncludeXmlElementIDField( false );
    xmlInputStreamMeta.setIncludeXmlElementLevelField( false );
  }

  @After
  public void tearDown() {
    stepMockHelper.cleanUp();
  }

  @Test
  public void testParseXmlWithPrefixes_WhenSetEnableNamespaceAsTrue() throws KettleException, IOException {
    xmlInputStreamMeta.setFilename( createTestFile( getXMLString( getGroupWithPrefix() ) ) );
    xmlInputStreamMeta.setEnableNamespaces( true );

    doTest();

    // Assertions
    // check StartElement for the ProductGroup element
    // when namespaces are enabled, we have additional NAMESPACE events - 3 for our test xml;
    int expectedRowNum = START_ROW_IN_XML_TO_VERIFY + 3;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "START_ELEMENT",
        rl.getWritten().get( expectedRowNum )[typeDescriptionPos] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/Products/Product/Fruits:ProductGroup", rl.getWritten().get(
        expectedRowNum )[pathPos] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "Fruits:ProductGroup",
        rl.getWritten().get( expectedRowNum )[dataNamePos] );

    // attributes
    // ATTRIBUTE_1
    expectedRowNum++;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "ATTRIBUTE",
        rl.getWritten().get( expectedRowNum )[typeDescriptionPos] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/Products/Product/Fruits:ProductGroup", rl.getWritten().get(
        expectedRowNum )[pathPos] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "Fruits:attribute",
        rl.getWritten().get( expectedRowNum )[dataNamePos] );
    assertEquals( INCORRECT_XML_DATA_VALUE_MESSAGE, ATTRIBUTE_1, rl.getWritten().get( expectedRowNum )[dataValue] );
    // ATTRIBUTE_2
    expectedRowNum++;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "ATTRIBUTE",
        rl.getWritten().get( expectedRowNum )[typeDescriptionPos] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/Products/Product/Fruits:ProductGroup", rl.getWritten().get(
        expectedRowNum )[pathPos] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "Fish:attribute", rl.getWritten().get( expectedRowNum )[dataNamePos] );
    assertEquals( INCORRECT_XML_DATA_VALUE_MESSAGE, ATTRIBUTE_2, rl.getWritten().get( expectedRowNum )[dataValue] );

    // check EndElement for the ProductGroup element
    expectedRowNum = expectedRowNum + 2;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "END_ELEMENT",
        rl.getWritten().get( expectedRowNum )[typeDescriptionPos] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/Products/Product/Fruits:ProductGroup", rl.getWritten().get(
        expectedRowNum )[pathPos] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "Fruits:ProductGroup",
        rl.getWritten().get( expectedRowNum )[dataNamePos] );
  }

  @Test
  public void testParseXmlWithPrefixes_WhenSetEnableNamespaceAsFalse() throws KettleException, IOException {
    xmlInputStreamMeta.setFilename( createTestFile( getXMLString( getGroupWithPrefix() ) ) );
    xmlInputStreamMeta.setEnableNamespaces( false );

    doTest();

    // Assertions
    // check StartElement for the ProductGroup element
    int expectedRowNum = START_ROW_IN_XML_TO_VERIFY;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "START_ELEMENT",
        rl.getWritten().get( expectedRowNum )[typeDescriptionPos] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/Products/Product/ProductGroup",
        rl.getWritten().get( expectedRowNum )[pathPos] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "ProductGroup", rl.getWritten().get( expectedRowNum )[dataNamePos] );

    // attributes
    // ATTRIBUTE_1
    expectedRowNum++;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "ATTRIBUTE",
        rl.getWritten().get( expectedRowNum )[typeDescriptionPos] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/Products/Product/ProductGroup",
        rl.getWritten().get( expectedRowNum )[pathPos] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "attribute", rl.getWritten().get( expectedRowNum )[dataNamePos] );
    assertEquals( INCORRECT_XML_DATA_VALUE_MESSAGE, ATTRIBUTE_1, rl.getWritten().get( expectedRowNum )[dataValue] );
    // ATTRIBUTE_2
    expectedRowNum++;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "ATTRIBUTE",
        rl.getWritten().get( expectedRowNum )[typeDescriptionPos] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/Products/Product/ProductGroup",
        rl.getWritten().get( expectedRowNum )[pathPos] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "attribute", rl.getWritten().get( expectedRowNum )[dataNamePos] );
    assertEquals( INCORRECT_XML_DATA_VALUE_MESSAGE, ATTRIBUTE_2, rl.getWritten().get( expectedRowNum )[dataValue] );

    // check EndElement for the ProductGroup element
    expectedRowNum = expectedRowNum + 2;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "END_ELEMENT",
        rl.getWritten().get( expectedRowNum )[typeDescriptionPos] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/Products/Product/ProductGroup",
        rl.getWritten().get( expectedRowNum )[pathPos] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "ProductGroup", rl.getWritten().get( expectedRowNum )[dataNamePos] );
  }

  @Test
  public void testParseXmlWithoutPrefixes_WhenSetEnableNamespaceAsTrue() throws KettleException, IOException {
    xmlInputStreamMeta.setFilename( createTestFile( getXMLString( getGroupWithoutPrefix() ) ) );
    xmlInputStreamMeta.setEnableNamespaces( true );

    doTest();

    // Assertions
    // check StartElement for the ProductGroup element
    // when namespaces are enabled, we have additional NAMESPACE events - 3 for our test xml;
    int expectedRowNum = START_ROW_IN_XML_TO_VERIFY + 3;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "START_ELEMENT",
        rl.getWritten().get( expectedRowNum )[typeDescriptionPos] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/Products/Product/ProductGroup",
        rl.getWritten().get( expectedRowNum )[pathPos] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "ProductGroup", rl.getWritten().get( expectedRowNum )[dataNamePos] );

    // attributes
    // ATTRIBUTE_1
    expectedRowNum++;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "ATTRIBUTE",
        rl.getWritten().get( expectedRowNum )[typeDescriptionPos] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/Products/Product/ProductGroup",
        rl.getWritten().get( expectedRowNum )[pathPos] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "attribute1", rl.getWritten().get( expectedRowNum )[dataNamePos] );
    assertEquals( INCORRECT_XML_DATA_VALUE_MESSAGE, ATTRIBUTE_1, rl.getWritten().get( expectedRowNum )[dataValue] );
    // ATTRIBUTE_2
    expectedRowNum++;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "ATTRIBUTE",
        rl.getWritten().get( expectedRowNum )[typeDescriptionPos] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/Products/Product/ProductGroup",
        rl.getWritten().get( expectedRowNum )[pathPos] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "attribute2", rl.getWritten().get( expectedRowNum )[dataNamePos] );
    assertEquals( INCORRECT_XML_DATA_VALUE_MESSAGE, ATTRIBUTE_2, rl.getWritten().get( expectedRowNum )[dataValue] );

    // check EndElement for the ProductGroup element
    expectedRowNum = expectedRowNum + 2;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "END_ELEMENT",
        rl.getWritten().get( expectedRowNum )[typeDescriptionPos] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/Products/Product/ProductGroup",
        rl.getWritten().get( expectedRowNum )[pathPos] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "ProductGroup", rl.getWritten().get( expectedRowNum )[dataNamePos] );
  }

  @Test
  public void multiLineDataReadAsMultipleElements() throws KettleException, IOException {
    xmlInputStreamMeta.setFilename( createTestFile( getMultiLineDataXml() ) );
    xmlInputStreamMeta.setEnableNamespaces( true );

    doTest();

    assertEquals( "CHARACTERS", rl.getWritten().get( 2 )[0] );
    assertEquals( "some data", rl.getWritten().get( 2 )[3] );
    assertEquals( "CHARACTERS", rl.getWritten().get( 3 )[0] );
    assertEquals( "other data", rl.getWritten().get( 3 )[3] );
  }

  @Test
  public void testLongElementValueIsNotSplitAcrossRows() throws IOException, KettleException {
    String value = "Rates Swap Cross_Currency_Basis ".repeat( 1000 )
        + "Rates Swap Cross_Currency_Basis";
    xmlInputStreamMeta.setFilename( createTestFile( "<FullNm>" + value + "</FullNm>" ) );

    doTest();

    assertCharacterValueRows( value );
  }

  @Test
  public void testElementWithEntityReferenceIsNotSplitAcrossRows() throws IOException, KettleException {
    xmlInputStreamMeta.setFilename( createTestFile( "<FullNm>Rates &amp; Swap</FullNm>" ) );

    doTest();

    assertCharacterValueRows( "Rates & Swap" );
  }

  @Test
  public void testConsecutiveCharacterEventsAreCoalescedWithTrim() throws Exception {
    XMLEventFactory eventFactory = XMLEventFactory.newDefaultFactory();
    XMLEvent startRoot = eventFactory.createStartElement( new QName( "root" ), null, null );
    XMLEvent startFullName = eventFactory.createStartElement( new QName( "FullNm" ), null, null );
    XMLEvent endFullName = eventFactory.createEndElement( new QName( "FullNm" ), null );
    XMLEvent endRoot = eventFactory.createEndElement( new QName( "root" ), null );
    List<XMLEvent> events = Arrays.asList(
        startRoot,
        startFullName,
        eventFactory.createCharacters(
            "Rates Swap Cross_Currency_Basis 6 MNTH EURUSD EUR-EuroSTR-OIS Compou" ),
        eventFactory.createCharacters( "nd 1 DAYS USD-SOFR-OIS Compound 1 DAYS 20261114" ),
        endFullName,
        startFullName,
        eventFactory.createCharacters( "hello " ),
        eventFactory.createCharacters( "world" ),
        endFullName,
        endRoot );
    XMLEventReader eventReader = createEventReader( events );
    XMLInputFactory inputFactory = mock( XMLInputFactory.class );
    when( inputFactory.createXMLEventReader( any( InputStream.class ), any() ) ).thenReturn( eventReader );

    xmlInputStreamMeta.setFilename( createTestFile( "<root/>" ) );
    xmlInputStreamMeta.setEnableTrim( true );

    doTest( inputFactory );

    assertCharacterValueRows(
        "Rates Swap Cross_Currency_Basis 6 MNTH EURUSD EUR-EuroSTR-OIS Compound 1 DAYS USD-SOFR-OIS "
            + "Compound 1 DAYS 20261114",
        "hello world" );
  }

  @Test
  public void testCharacterEventsAreNotCoalescedWhenValueFieldIsDisabled() throws Exception {
    XMLEventFactory eventFactory = XMLEventFactory.newDefaultFactory();
    List<XMLEvent> events = Arrays.asList(
        eventFactory.createStartElement( new QName( "FullNm" ), null, null ),
        eventFactory.createCharacters( "hello " ),
        eventFactory.createCharacters( "world" ),
        eventFactory.createEndElement( new QName( "FullNm" ), null ) );
    XMLEventReader eventReader = createEventReader( events );
    XMLInputFactory inputFactory = mock( XMLInputFactory.class );
    when( inputFactory.createXMLEventReader( any( InputStream.class ), any() ) ).thenReturn( eventReader );

    xmlInputStreamMeta.setIncludeXmlDataValueField( false );
    xmlInputStreamMeta.setFilename( createTestFile( "<root/>" ) );

    doTest( inputFactory );

    verify( eventReader, never() ).peek();
  }

  private void assertCharacterValueRows( String... expectedValues ) {
    List<Object[]> characterRows = new ArrayList<>();
    for ( Object[] row : rl.getWritten() ) {
      if ( "CHARACTERS".equals( row[typeDescriptionPos] ) && "FullNm".equals( row[dataNamePos] ) ) {
        characterRows.add( row );
      }
    }

    assertEquals( expectedValues.length, characterRows.size() );
    for ( int index = 0; index < expectedValues.length; index++ ) {
      assertEquals( expectedValues[index], characterRows.get( index )[dataValue] );
    }
  }

  private XMLEventReader createEventReader( List<XMLEvent> events ) throws Exception {
    XMLEventReader eventReader = mock( XMLEventReader.class );
    int[] eventIndex = { 0 };
    when( eventReader.hasNext() ).thenAnswer( invocation -> eventIndex[0] < events.size() );
    when( eventReader.peek() ).thenAnswer( invocation -> events.get( eventIndex[0] ) );
    when( eventReader.nextEvent() ).thenAnswer( invocation -> events.get( eventIndex[0]++ ) );
    return eventReader;
  }

  private void doTest() throws IOException, KettleException {
    doTest( null );
  }

  private void doTest( XMLInputFactory inputFactory ) throws KettleException {
    XMLInputStream xmlInputStream =
        new XMLInputStream( stepMockHelper.stepMeta, stepMockHelper.stepDataInterface, 0, stepMockHelper.transMeta,
            stepMockHelper.trans );

    RowMetaInterface inputRowMeta = new RowMeta(  );
    xmlInputStream.setInputRowMeta( inputRowMeta );
    xmlInputStream.init( xmlInputStreamMeta, xmlInputStreamData );
    if ( inputFactory != null ) {
      xmlInputStreamData.staxInstance = inputFactory;
    }
    xmlInputStream.addRowListener( rl );
    boolean haveRowsToRead;
    do {
      haveRowsToRead = !xmlInputStream.processRow( xmlInputStreamMeta, xmlInputStreamData );

    } while ( !haveRowsToRead );
  }

  @Test
  public void testFromPreviousStep() throws Exception {
    xmlInputStreamMeta.sourceFromInput = true;
    xmlInputStreamMeta.sourceFieldName = "inf";
    xmlInputStreamData.outputRowMeta = new RowMeta();

    RowMeta rm = new RowMeta();
    String xml = "<ProductGroup attribute1=\"v1\"/>";
    ValueMetaString ms = new ValueMetaString( "inf" );
    RowSet rs = new SingleRowRowSet();
    rs.putRow( rm, new Object[] { xml } );
    rs.setDone();

    XMLInputStream xmlInputStream =
        new XMLInputStream( stepMockHelper.stepMeta, stepMockHelper.stepDataInterface, 0, stepMockHelper.transMeta,
            stepMockHelper.trans );
    xmlInputStream.setInputRowMeta( rm );
    xmlInputStream.getInputRowMeta().addValueMeta( ms );
    xmlInputStream.addRowSetToInputRowSets( rs );
    xmlInputStream.setOutputRowSets( new ArrayList<>() );

    xmlInputStream.init( xmlInputStreamMeta, xmlInputStreamData );
    xmlInputStream.addRowListener( rl );
    boolean haveRowsToRead;
    do {
      haveRowsToRead = !xmlInputStream.processRow( xmlInputStreamMeta, xmlInputStreamData );
    } while ( !haveRowsToRead );

    int expectedRowNum = 1;

    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "<ProductGroup attribute1=\"v1\"/>",
        rl.getWritten().get( expectedRowNum )[typeDescriptionPos] );

    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "START_ELEMENT", rl.getWritten().get(
        expectedRowNum )[typeDescriptionPos + 1] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/ProductGroup", rl.getWritten().get( expectedRowNum )[pathPos + 1] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "ProductGroup", rl.getWritten().get( expectedRowNum )[dataNamePos + 1] );

    // attributes
    // ATTRIBUTE_1
    expectedRowNum++;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "ATTRIBUTE", rl.getWritten().get(
        expectedRowNum )[typeDescriptionPos + 1] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/ProductGroup", rl.getWritten().get( expectedRowNum )[pathPos + 1] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "attribute1", rl.getWritten().get( expectedRowNum )[dataNamePos + 1] );
    assertEquals( INCORRECT_XML_DATA_VALUE_MESSAGE, "v1", rl.getWritten().get( expectedRowNum )[dataValue + 1] );

    // check EndElement for the ProductGroup element
    expectedRowNum++;
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "END_ELEMENT", rl.getWritten().get(
        expectedRowNum )[typeDescriptionPos + 1] );
    assertEquals( INCORRECT_XML_PATH_MESSAGE, "/ProductGroup", rl.getWritten().get( expectedRowNum )[pathPos + 1] );
    assertEquals( INCORRECT_XML_DATA_NAME_MESSAGE, "ProductGroup", rl.getWritten().get( expectedRowNum )[dataNamePos + 1] );
  }

  @Test
  public void testFileNameEnteredManuallyWithIncomingHops() throws Exception {
    testCorrectFileSelected( getFile( "default.xml" ), 0 );
  }

  @Test
  public void testFileNameSelectedFromIncomingHops() throws Exception {
    testCorrectFileSelected( "filename", 1 );
  }

  @Test( expected = KettleException.class )
  public void testNotValidFilePathAndFileField() throws Exception {
    testCorrectFileSelected( "notPathNorValidFieldName", 0 );
  }

  @Test( expected = KettleException.class )
  public void testEmptyFileField() throws Exception {
    testCorrectFileSelected( StringUtils.EMPTY, 0 );
  }

  private void testCorrectFileSelected( String filenameParam, int xmlTagsStartPosition ) throws KettleException {
    xmlInputStreamMeta.sourceFromInput = false;
    xmlInputStreamMeta.setFilename( filenameParam );
    xmlInputStreamData.outputRowMeta = new RowMeta();

    RowMeta rm = new RowMeta();
    String pathValue = getFile( "default.xml" );
    ValueMetaString ms = new ValueMetaString( "filename" );
    RowSet rs = new SingleRowRowSet();
    rs.putRow( rm, new Object[] { pathValue } );
    rs.setDone();

    when( stepMockHelper.transMeta.findNrPrevSteps( stepMockHelper.stepMeta ) ).thenReturn( 1 );

    XMLInputStream xmlInputStream =
            new XMLInputStream( stepMockHelper.stepMeta, stepMockHelper.stepDataInterface, 0, stepMockHelper.transMeta,
                    stepMockHelper.trans );
    xmlInputStream.setInputRowMeta( rm );
    xmlInputStream.getInputRowMeta().addValueMeta( ms );
    xmlInputStream.addRowSetToInputRowSets( rs );
    xmlInputStream.setOutputRowSets( new ArrayList<>() );

    xmlInputStream.init( xmlInputStreamMeta, xmlInputStreamData );
    xmlInputStream.addRowListener( rl );
    boolean haveRowsToRead;
    do {
      haveRowsToRead = !xmlInputStream.processRow( xmlInputStreamMeta, xmlInputStreamData );
    } while ( !haveRowsToRead );
    assertEquals( INCORRECT_XML_DATA_TYPE_DESCRIPTION_MESSAGE, "START_ELEMENT", rl.getWritten().get(
        1 )[xmlTagsStartPosition] );
  }

  private String createTestFile( String xmlContent ) throws IOException {
    File tempFile = File.createTempFile( "Test", ".xml" );
    tempFile.deleteOnExit();
    Writer osw = new PrintWriter( tempFile, "UTF8" );
    System.out.println( xmlContent );
    osw.write( xmlContent );
    osw.close();

    return tempFile.getAbsolutePath();
  }

  private String getXMLString( String group ) {
    return "<Products xmlns:Fruits=\"http://dummy.example/fruits\" xmlns:Fish=\"http://dummy.example/fish\" xmlns=\"http://dummy.example/default\">"
        + getProduct( group ) + "</Products>";
  }

  private String getProduct( String group ) {
    return "<Product><Id>1</Id><Name>TEST_NAME</Name>" + group + "</Product>";
  }

  private String getGroupWithPrefix() {
    return "<Fruits:ProductGroup Fruits:attribute=\"" + ATTRIBUTE_1 + "\" Fish:attribute=\"" + ATTRIBUTE_2
        + "\">G</Fruits:ProductGroup>";
  }

  private String getGroupWithoutPrefix() {
    return "<ProductGroup attribute1=\"" + ATTRIBUTE_1 + "\" attribute2=\"" + ATTRIBUTE_2 + "\">G</ProductGroup>";
  }

  private String getMultiLineDataXml() {
    return "<tag>"
      + "some data\n"
      + "<![CDATA[other data]]></tag>";
  }

  private class TestRowListener extends RowAdapter {
    private List<Object[]> written = new ArrayList<Object[]>();

    public List<Object[]> getWritten() {
      return written;
    }

    @Override
    public void rowWrittenEvent( RowMetaInterface rowMeta, Object[] row ) throws KettleStepException {
      written.add( row );
    }
  }

  private String getFile( String filename ) {
    String inPrefix = '/' + this.getClass().getPackage().getName().replace( '.', '/' ) + "/files/";
    URL res = this.getClass().getResource( inPrefix + filename );
    return res.getFile();
  }

}
