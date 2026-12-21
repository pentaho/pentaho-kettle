package org.pentaho.di.it;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import javax.activation.DataHandler;
import javax.mail.Folder;
import javax.mail.Message;
import javax.mail.Session;
import javax.mail.Store;
import javax.mail.Transport;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeBodyPart;
import javax.mail.internet.MimeMessage;
import javax.mail.internet.MimeMultipart;
import javax.mail.util.ByteArrayDataSource;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Real SMTP, POP3 and PDI Get Mail attachment checks. */
@ExtendWith( PdiEvidence.class )
class MailExecutionIT {
  /**
   * An isolated mailbox must deliver exact binary attachments to each S3 URI form and be empty afterwards.
   *
   * @param mode selected execution type
   * @throws Exception if mail delivery, PDI execution, verification or cleanup fails
   */
  @ParameterizedTest(name = "{0}: POP3 attachments through both URI forms")
  @MethodSource("org.pentaho.di.it.XBaseExecutionIT#executionTypes")
  void savesAttachments( String mode ) throws Exception {
    String bucket = XBaseExecutionIT.required( "PDI_IT_S3_BUCKET" );
    List<String> roots = Arrays.stream( XBaseExecutionIT.required( "PDI_IT_S3_ROOTS" ).split( ",", -1 ) )
      .map( String::trim ).map( root -> S3XBaseExecutionIT.validateRoot( root, bucket ) ).toList();
    String direct = roots.stream().filter( root -> "s3".equals( URI.create( root ).getScheme() ) ).findFirst()
      .orElseThrow( () -> new IllegalArgumentException( "A direct S3 root is required" ) );
    String named = roots.stream().filter( root -> "pvfs".equals( URI.create( root ).getScheme() ) ).findFirst()
      .orElseThrow( () -> new IllegalArgumentException( "A named PVFS root is required" ) );
    String host = XBaseExecutionIT.required( "PDI_TEST_MAIL_HOST" );
    String user = XBaseExecutionIT.required( "PDI_TEST_MAIL_USER" );
    String password = XBaseExecutionIT.required( "PDI_TEST_MAIL_PASSWORD" );
    String recipient = XBaseExecutionIT.required( "PDI_TEST_MAIL_RECIPIENT" );
    int smtpPort = Integer.parseInt( XBaseExecutionIT.required( "PDI_TEST_MAIL_SMTP_PORT" ) );
    int popPort = Integer.parseInt( XBaseExecutionIT.required( "PDI_TEST_MAIL_POP3_PORT" ) );
    String runtimeHost = "PAN".equals( mode ) ? host : XBaseExecutionIT.required( "PDI_IT_" + mode + "_MAIL_HOST" );
    String runPrefix = S3XBaseExecutionIT.prefix() + "/" + UUID.randomUUID().toString().replace( "-", "" ) + "/";
    Path directory = Files.createTempDirectory( Path.of( XBaseExecutionIT.required( "PDI_IT_SHARED_DIR" ) ),
      "pdi-mail-" );
    Path runtimeDirectory = "PAN".equals( mode ) ? directory
      : Path.of( XBaseExecutionIT.required( "PDI_IT_" + mode + "_SHARED_DIR" ) ).resolve( directory.getFileName() );
    try ( S3XBaseExecutionIT.Objects objects = new S3XBaseExecutionIT.Objects( bucket, runPrefix,
      runPrefix + "attachment-0.bin", runPrefix + "attachment-1.bin" ) ) {
      assertEquals( 0, messageCount( host, popPort, user, password ), "The isolated mailbox must be empty" );
      objects.aws( "put-object", "--bucket", bucket, "--key", runPrefix );
      List<String> selectedRoots = List.of( direct, named );
      for ( int index = 0; index < selectedRoots.size(); index++ ) {
        byte[] payload = new byte[257];
        for ( int byteIndex = 0; byteIndex < 256; byteIndex++ ) {
          payload[byteIndex] = (byte) byteIndex;
        }
        payload[256] = (byte) index;
        String filename = "attachment-" + index + ".bin";
        sendMessage( host, smtpPort, recipient, filename, payload );
        String name = "MailIT_" + UUID.randomUUID().toString().replace( "-", "" );
        Path job = prepareMailJob( directory, name, runtimeHost, popPort, user,
          selectedRoots.get( index ) + "/" + runPrefix );
        CopyExecutionIT.executeJob( mode, directory, runtimeDirectory, name, job );
        objects.aws( "get-object", "--bucket", bucket, "--key", runPrefix + filename, objects.download.toString() );
        assertArrayEquals( payload, Files.readAllBytes( objects.download ) );
        assertEquals( 0, messageCount( host, popPort, user, password ), "Get Mail must delete the consumed message" );
      }
    } finally {
      try ( var paths = Files.walk( directory ) ) {
        for ( Path file : paths.sorted( Comparator.reverseOrder() ).toList() ) {
          Files.deleteIfExists( file );
        }
      }
    }
  }

  /**
   * Counts messages in the isolated POP3 mailbox without modifying them.
   *
   * @param host mailbox host
   * @param port POP3 port
   * @param user mailbox user
   * @param password mailbox password
   * @return message count
   * @throws Exception if the mailbox cannot be read
   */
  private static int messageCount( String host, int port, String user, String password ) throws Exception {
    Properties properties = new Properties();
    properties.setProperty( "mail.pop3.connectiontimeout", "30000" );
    properties.setProperty( "mail.pop3.timeout", "30000" );
    Store store = Session.getInstance( properties ).getStore( "pop3" );
    try {
      store.connect( host, port, user, password );
      Folder inbox = store.getFolder( "INBOX" );
      try {
        inbox.open( Folder.READ_ONLY );
        return inbox.getMessageCount();
      } finally {
        if ( inbox.isOpen() ) {
          inbox.close( false );
        }
      }
    } finally {
      if ( store.isConnected() ) {
        store.close();
      }
    }
  }

  /**
   * Sends a unique MIME message containing the supplied binary attachment.
   *
   * @param host SMTP host
   * @param port SMTP port
   * @param recipient isolated test address
   * @param filename attachment filename
   * @param payload attachment bytes
   * @throws Exception if message creation or delivery fails
   */
  private static void sendMessage( String host, int port, String recipient, String filename, byte[] payload )
    throws Exception {
    Properties properties = new Properties();
    properties.setProperty( "mail.smtp.host", host );
    properties.setProperty( "mail.smtp.port", Integer.toString( port ) );
    properties.setProperty( "mail.smtp.connectiontimeout", "30000" );
    properties.setProperty( "mail.smtp.timeout", "30000" );
    Session session = Session.getInstance( properties );
    MimeMessage message = new MimeMessage( session );
    InternetAddress address = new InternetAddress( recipient );
    message.setFrom( address );
    message.setRecipient( Message.RecipientType.TO, address );
    message.setSubject( "PDI-21075 isolated attachment " + UUID.randomUUID() );
    MimeBodyPart body = new MimeBodyPart();
    body.setText( "Automated PDI integration test", "UTF-8" );
    MimeBodyPart attachment = new MimeBodyPart();
    attachment.setDataHandler( new DataHandler( new ByteArrayDataSource( payload, "application/octet-stream" ) ) );
    attachment.setFileName( filename );
    MimeMultipart multipart = new MimeMultipart();
    multipart.addBodyPart( body );
    multipart.addBodyPart( attachment );
    message.setContent( multipart );
    Transport.send( message );
  }

  /**
  * Prepares a Get Mail job that resolves the fixture password from a runtime PDI variable.
   *
   * @param directory host working directory
   * @param name unique job name
   * @param host runtime-visible POP3 host
   * @param port POP3 port
  * @param user disposable mailbox username
   * @param destination destination S3 directory
   * @return prepared job path
   * @throws Exception if fixture preparation fails
   */
  private static Path prepareMailJob( Path directory, String name, String host, int port, String user, String destination )
    throws Exception {
    Path job = CopyExecutionIT.prepareJob( directory, name, "", "" );
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_SCHEMA, "" );
    Document document = factory.newDocumentBuilder().parse( job.toFile() );
    Element entries = (Element) document.getElementsByTagName( "entries" ).item( 0 );
    Element entry = (Element) entries.getElementsByTagName( "entry" ).item( 1 );
    List<String> retained = List.of( "name", "description", "type", "parallel", "draw", "nr", "xloc", "yloc" );
    NodeList children = entry.getChildNodes();
    for ( int index = children.getLength() - 1; index >= 0; index-- ) {
      if ( children.item( index ) instanceof Element && !retained.contains( children.item( index ).getNodeName() ) ) {
        entry.removeChild( children.item( index ) );
      }
    }
    entry.getElementsByTagName( "type" ).item( 0 ).setTextContent( "GET_POP" );
    String[][] settings = {
      { "servername", host }, { "username", user }, { "password", "${PDI_TEST_MAIL_PASSWORD}" },
      { "usessl", "N" }, { "sslport", Integer.toString( port ) }, { "outputdirectory", destination },
      { "filenamepattern", "message_#IdFile#.mail" }, { "retrievemails", "0" }, { "firstmails", "" },
      { "delete", "Y" }, { "savemessage", "N" }, { "saveattachment", "Y" },
      { "usedifferentfolderforattachment", "N" }, { "protocol", "POP3" }, { "attachmentfolder", "" },
      { "attachmentwildcard", "" }, { "valueimaplist", "imaplistall" }, { "imapfirstmails", "0" },
      { "imapfolder", "INBOX" }, { "conditionreceiveddate", "ignore" }, { "actiontype", "get" },
      { "createmovetofolder", "N" }, { "createlocalfolder", "N" }, { "aftergetimap", "nothing" },
      { "includesubfolders", "N" }, { "useproxy", "N" }, { "use_auth", "Basic" }
    };
    for ( String[] setting : settings ) {
      Element element = document.createElement( setting[0] );
      element.setTextContent( setting[1] );
      entry.appendChild( element );
    }
    TransformerFactory transformer = TransformerFactory.newInstance();
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "" );
    transformer.newTransformer().transform( new DOMSource( document ), new StreamResult( job.toFile() ) );
    return job;
  }
}