/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.s3.vfs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.pentaho.s3.vfs.S3FileSystem.S3Transfer;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.SdkPlugin;
import software.amazon.awssdk.core.SdkRequest;
import software.amazon.awssdk.core.SdkResponse;
import software.amazon.awssdk.core.async.SdkPublisher;
import software.amazon.awssdk.core.interceptor.Context;
import software.amazon.awssdk.core.interceptor.ExecutionAttributes;
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor;
import software.amazon.awssdk.http.SdkHttpMethod;
import software.amazon.awssdk.http.SdkHttpRequest;
import software.amazon.awssdk.http.SdkHttpResponse;
import software.amazon.awssdk.http.async.AsyncExecuteRequest;
import software.amazon.awssdk.http.async.SdkAsyncHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3AsyncClient;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadResponse;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadResponse;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.CopyObjectResponse;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadResponse;
import software.amazon.awssdk.services.s3.model.MetadataDirective;
import software.amazon.awssdk.services.s3.model.TaggingDirective;

@Timeout( 30 )
class S3TransferTest {
  private static final long WAIT_SECONDS = 10;
  private static final String UPLOAD_ID = "upload-id-with+/=characters";

  private S3AsyncClient client;
  private AtomicBoolean stopped;
  private S3Transfer transfer;
  private ExecutorService worker;

  @BeforeEach
  void setUp() {
    client = mock( S3AsyncClient.class );
    stopped = new AtomicBoolean();
    transfer = new S3Transfer( client, stopped::get );
    worker = Executors.newSingleThreadExecutor();
    when( client.abortMultipartUpload( any( AbortMultipartUploadRequest.class ) ) )
      .thenReturn( CompletableFuture.completedFuture( AbortMultipartUploadResponse.builder().build() ) );
  }

  @AfterEach
  void tearDown() throws Exception {
    worker.shutdownNow();
    assertTrue( worker.awaitTermination( WAIT_SECONDS, TimeUnit.SECONDS ), "Transfer worker leaked" );
    // Every unit test, including failure and interruption paths, protects the shared client's lifetime.
    verify( client, never() ).close();
  }

  @Test
  void copiesUseTheirOwnRequestInterceptorOnTheSharedClient() throws Exception {
    CopyObjectResponse copied = CopyObjectResponse.builder().build();
    when( client.copyObject( any( CopyObjectRequest.class ) ) )
      .thenReturn( CompletableFuture.completedFuture( copied ) );
    SdkPlugin existing = configuration -> configuration.overrideConfiguration(
      cfg -> cfg.addExecutionInterceptor( new ExecutionInterceptor() { } ) );
    CopyObjectRequest original = copyRequest().toBuilder()
      .overrideConfiguration( cfg -> cfg.addPlugin( existing ) ).build();
    S3Transfer other = new S3Transfer( client, () -> false );

    assertSame( copied, transfer.copy( original ) );

    ArgumentCaptor<CopyObjectRequest> copy = ArgumentCaptor.forClass( CopyObjectRequest.class );
    verify( client ).copyObject( copy.capture() );
    assertEquals( original.sourceBucket(), copy.getValue().sourceBucket() );
    assertEquals( original.sourceKey(), copy.getValue().sourceKey() );
    assertEquals( original.destinationBucket(), copy.getValue().destinationBucket() );
    assertEquals( original.destinationKey(), copy.getValue().destinationKey() );
    assertEquals( List.of( existing, transfer ), copy.getValue().overrideConfiguration().orElseThrow()
      .plugins() );
    assertEquals( List.of( existing ), original.overrideConfiguration().orElseThrow().plugins() );

    stopped.set( true );
    ExecutionAttributes attributes = new ExecutionAttributes();
    assertThrows( CancellationException.class, () -> transfer.beforeExecution( null, attributes ) );
    other.beforeExecution( null, new ExecutionAttributes() );
    other.beforeTransmission( null, new ExecutionAttributes() );
  }

  @Test
  void copyWithoutCancellationKeepsTheOriginalSdkRequest() throws Exception {
    S3FileSystem fileSystem = mock( S3FileSystem.class, CALLS_REAL_METHODS );
    doReturn( client ).when( fileSystem ).getS3AsyncClient();
    when( client.copyObject( any( CopyObjectRequest.class ) ) )
      .thenReturn( CompletableFuture.completedFuture( CopyObjectResponse.builder().build() ) );

    fileSystem.copy( mock( S3FileObject.class ), mock( S3FileObject.class ) );

    ArgumentCaptor<CopyObjectRequest> request = ArgumentCaptor.forClass( CopyObjectRequest.class );
    verify( client ).copyObject( request.capture() );
    assertTrue( request.getValue().overrideConfiguration().isEmpty() );
  }

  @Test
  void stopBeforeSdkExecutionIsRejectedByTheRequestInterceptor() {
    stopped.set( true );
    when( client.copyObject( any( CopyObjectRequest.class ) ) ).thenAnswer( invocation -> {
      CopyObjectRequest request = invocation.getArgument( 0 );
      ExecutionInterceptor interceptor = (ExecutionInterceptor) request.overrideConfiguration().orElseThrow()
        .plugins().get( 0 );
      // Like the async SDK, expose a rejected request as a failed future, before await starts.
      ExecutionAttributes attributes = new ExecutionAttributes();
      CancellationException rejection = assertThrows( CancellationException.class,
        () -> interceptor.beforeExecution( null, attributes ) );
      return CompletableFuture.failedFuture( rejection );
    } );

    CopyObjectRequest request = copyRequest();
    assertThrows( S3Transfer.CancelledException.class, () -> transfer.copy( request ) );
    verify( client, never() ).abortMultipartUpload( any( AbortMultipartUploadRequest.class ) );
  }

  @Test
  void stopBeforeAwaitCancelsTheRootFuture() {
    CompletableFuture<Object> pending = new CompletableFuture<>();
    stopped.set( true );

    assertThrows( S3Transfer.CancelledException.class, () -> transfer.await( pending ) );

    assertTrue( pending.isCancelled() );
  }

  @Test
  void stopWhileCopyIsPendingCancelsTheRootWithoutClosingTheClient() throws Exception {
    CompletableFuture<CopyObjectResponse> pending = new CompletableFuture<>();
    CountDownLatch requested = new CountDownLatch( 1 );
    when( client.copyObject( any( CopyObjectRequest.class ) ) ).thenAnswer( invocation -> {
      requested.countDown();
      return pending;
    } );
    CopyObjectRequest request = copyRequest();
    Future<S3Transfer.CancelledException> result = worker.submit( () ->
      assertThrows( S3Transfer.CancelledException.class, () -> transfer.copy( request ) ) );

    await( requested );
    assertFalse( result.isDone() );
    stopped.set( true );

    result.get( WAIT_SECONDS, TimeUnit.SECONDS );
    assertTrue( pending.isCancelled() );
    verify( client, never() ).abortMultipartUpload( any( AbortMultipartUploadRequest.class ) );
  }

  @Test
  void stopObservedAsTheFutureReturnsIsNotReportedAsSuccess() {
    CompletableFuture<Object> future = new CompletableFuture<>() {
      @Override
      public Object get( long timeout, TimeUnit unit ) {
        stopped.set( true );
        return new Object();
      }
    };

    assertThrows( S3Transfer.CancelledException.class, () -> transfer.await( future ) );
    ExecutionAttributes attributes = new ExecutionAttributes();
    assertThrows( CancellationException.class, () -> transfer.beforeTransmission( null, attributes ) );
  }

  @Test
  void lateMultipartCreationAfterReturningStoppedAbortsExactlyOnceWithTheExactId() {
    stopped.set( true );
    CompletableFuture<Object> pending = new CompletableFuture<>();
    assertThrows( S3Transfer.CancelledException.class, () -> transfer.await( pending ) );

    assertTrue( pending.isCancelled() );
    rememberMultipartUpload();
    rememberMultipartUpload();
    ExecutionAttributes attributes = new ExecutionAttributes();
    assertThrows( CancellationException.class, () -> transfer.beforeExecution( null, attributes ) );
    assertThrows( CancellationException.class, () -> transfer.beforeTransmission( null, attributes ) );

    assertSingleAbortWithoutCancellationInterceptor();
  }

  @Test
  void stopAlreadySetWhenMultipartCreationArrivesAlsoAbortsBeforeAwait() {
    stopped.set( true );

    rememberMultipartUpload();

    assertSingleAbortWithoutCancellationInterceptor();
    CompletableFuture<Object> pending = new CompletableFuture<>();
    assertThrows( S3Transfer.CancelledException.class, () -> transfer.await( pending ) );
    assertSingleAbortWithoutCancellationInterceptor();
  }

  @Test
  void stopCancelsCopyWithoutWaitingForPendingAbort() throws Exception {
    rememberMultipartUpload();
    CompletableFuture<Object> copy = new CompletableFuture<>();
    CompletableFuture<AbortMultipartUploadResponse> abort = new CompletableFuture<>();
    CountDownLatch abortRequested = new CountDownLatch( 1 );
    when( client.abortMultipartUpload( any( AbortMultipartUploadRequest.class ) ) ).thenAnswer( invocation -> {
      abortRequested.countDown();
      return abort;
    } );
    stopped.set( true );
    Future<?> result = worker.submit( () ->
      assertThrows( S3Transfer.CancelledException.class, () -> transfer.await( copy ) ) );

    await( abortRequested );
    result.get( WAIT_SECONDS, TimeUnit.SECONDS );
    assertTrue( copy.isCancelled() );
    assertFalse( abort.isDone(), "Stop must not wait for AWS abort cleanup" );
    assertSingleAbortWithoutCancellationInterceptor();
    abort.complete( AbortMultipartUploadResponse.builder().build() );
  }

  @Test
  void beforeExecutionRejectsAfterStopEvenIfTheStopSupplierIsLaterReset() {
    ExecutionAttributes attributes = new ExecutionAttributes();
    stopped.set( true );
    assertThrows( CancellationException.class, () -> transfer.beforeExecution( null, attributes ) );
    stopped.set( false );
    assertThrows( CancellationException.class, () -> transfer.beforeExecution( null, attributes ) );
  }

  @Test
  void beforeTransmissionRejectsAfterStopEvenIfTheStopSupplierIsLaterReset() {
    ExecutionAttributes attributes = new ExecutionAttributes();
    stopped.set( true );
    assertThrows( CancellationException.class, () -> transfer.beforeTransmission( null, attributes ) );
    stopped.set( false );
    assertThrows( CancellationException.class, () -> transfer.beforeTransmission( null, attributes ) );
  }

  @Test
  void interruptionAbortsAndPreservesTheCallingThreadsInterruptFlag() throws Exception {
    rememberMultipartUpload();
    CompletableFuture<Object> pending = new CompletableFuture<>();
    Future<?> result = worker.submit( () -> {
      Thread.currentThread().interrupt();
      try {
        S3Transfer.CancelledException failure = assertThrows( S3Transfer.CancelledException.class,
          () -> transfer.await( pending ) );
        assertInstanceOf( InterruptedException.class, failure.getCause() );
        assertTrue( Thread.currentThread().isInterrupted() );
      } finally {
        Thread.interrupted();
      }
    } );

    result.get( WAIT_SECONDS, TimeUnit.SECONDS );
    assertTrue( pending.isCancelled() );
    assertSingleAbortWithoutCancellationInterceptor();
    assertFalse( Thread.currentThread().isInterrupted(), "The test runner must not be interrupted" );
  }

  @Test
  void nonCancellationFailurePropagatesAsCompletionExceptionWithTheOriginalCause() {
    IllegalStateException cause = new IllegalStateException( "copy failed" );
    CompletableFuture<Object> failed = CompletableFuture.failedFuture( cause );

    CompletionException failure = assertThrows( CompletionException.class,
      () -> transfer.await( failed ) );

    assertSame( cause, failure.getCause() );
    verify( client, never() ).abortMultipartUpload( any( AbortMultipartUploadRequest.class ) );
  }

  @Test
  void directlyCancelledFutureReturnsAStoppedResultAndAborts() {
    rememberMultipartUpload();
    CompletableFuture<Object> pending = new CompletableFuture<>();
    pending.cancel( false );

    assertThrows( S3Transfer.CancelledException.class, () -> transfer.await( pending ) );

    assertSingleAbortWithoutCancellationInterceptor();
  }

  @Test
  void abortFailureDoesNotReplaceCancellationOrCauseAnotherAbort() {
    rememberMultipartUpload();
    when( client.abortMultipartUpload( any( AbortMultipartUploadRequest.class ) ) )
      .thenReturn( CompletableFuture.failedFuture( new IllegalStateException( "abort failed" ) ) );
    stopped.set( true );

    CompletableFuture<Object> first = new CompletableFuture<>();
    CompletableFuture<Object> second = new CompletableFuture<>();
    assertThrows( S3Transfer.CancelledException.class, () -> transfer.await( first ) );
    assertThrows( S3Transfer.CancelledException.class, () -> transfer.await( second ) );

    assertSingleAbortWithoutCancellationInterceptor();
  }

  @Test
  void synchronousAbortFailureDoesNotReplaceCancellationOrCauseAnotherAbort() {
    rememberMultipartUpload();
    when( client.abortMultipartUpload( any( AbortMultipartUploadRequest.class ) ) )
      .thenThrow( new IllegalStateException( "abort submission failed" ) );
    stopped.set( true );

    CompletableFuture<Object> first = new CompletableFuture<>();
    CompletableFuture<Object> second = new CompletableFuture<>();
    assertThrows( S3Transfer.CancelledException.class, () -> transfer.await( first ) );
    assertThrows( S3Transfer.CancelledException.class, () -> transfer.await( second ) );

    assertSingleAbortWithoutCancellationInterceptor();
  }

  @Test
  void completedResponsesAreNotAbortedWhenStopArrivesAfterwards() throws Exception {
    for ( SdkResponse response : List.of( CompleteMultipartUploadResponse.builder().build(),
      CopyObjectResponse.builder().build() ) ) {
      stopped.set( false );
      transfer = new S3Transfer( client, stopped::get );
      rememberMultipartUpload();
      afterExecution( transfer, copyRequest(), response );
      stopped.set( true );

      assertSame( response, transfer.await( CompletableFuture.completedFuture( response ) ) );
      transfer.beforeExecution( null, new ExecutionAttributes() );
      transfer.beforeTransmission( null, new ExecutionAttributes() );
    }

    verify( client, never() ).abortMultipartUpload( any( AbortMultipartUploadRequest.class ) );
  }

  /**
   * Exercise the real SDK's MultipartS3AsyncClient, marshalling, response handling and request-override
   * propagation. Only the HTTP transport is fake: it never opens a socket or resolves credentials.
   */
  @Test
  void sdkMultipartCopyPropagatesRequestInterceptorAbortsAndNeverTransmitsCompletionAfterStop() throws Exception {
    MultipartHttpClient http = new MultipartHttpClient();
    AtomicReference<CompletableFuture<CopyObjectResponse>> sdkCopy = new AtomicReference<>();
    CountDownLatch completionAttempted = new CountDownLatch( 1 );
    CountDownLatch completionRejected = new CountDownLatch( 1 );
    transfer = new S3Transfer( client, stopped::get ) {
      @Override
      public void beforeExecution( Context.BeforeExecution context, ExecutionAttributes attributes ) {
        try {
          super.beforeExecution( context, attributes );
        } catch ( CancellationException e ) {
          if ( context.request() instanceof CompleteMultipartUploadRequest ) {
            completionRejected.countDown();
          }
          throw e;
        }
      }
    };
    ExecutionInterceptor observer = new ExecutionInterceptor() {
      @Override
      public void beforeExecution( Context.BeforeExecution context, ExecutionAttributes attributes ) {
        if ( context.request() instanceof CompleteMultipartUploadRequest ) {
          completionAttempted.countDown();
        }
      }
    };
    // This client belongs to the test fixture, not to S3Transfer. Only fixture cleanup closes it.
    try ( S3AsyncClient sdk = sdkClient( http ) ) {
      when( client.copyObject( any( CopyObjectRequest.class ) ) ).thenAnswer( invocation -> {
        CompletableFuture<CopyObjectResponse> result = sdk.copyObject( (CopyObjectRequest) invocation.getArgument( 0 ) );
        sdkCopy.set( result );
        return result;
      } );
      when( client.abortMultipartUpload( any( AbortMultipartUploadRequest.class ) ) )
        .thenAnswer( invocation -> sdk.abortMultipartUpload(
          (AbortMultipartUploadRequest) invocation.getArgument( 0 ) ) );
      CopyObjectRequest request = copyRequest().toBuilder()
        .metadataDirective( MetadataDirective.REPLACE ).taggingDirective( TaggingDirective.REPLACE )
        .overrideConfiguration( cfg -> cfg.addPlugin( configuration -> configuration.overrideConfiguration(
          override -> override.addExecutionInterceptor( observer ) ) ) ).build();
      Future<?> result = worker.submit( () ->
        assertThrows( S3Transfer.CancelledException.class, () -> transfer.copy( request ) ) );

      await( http.partsRequested );
      assertFalse( result.isDone() );
      stopped.set( true );
      result.get( WAIT_SECONDS, TimeUnit.SECONDS );
      await( http.aborted );
      assertSingleAbortWithoutCancellationInterceptor();
      assertTrue( sdkCopy.get().isCancelled() );

      // Finishing both in-flight parts must attempt completion, but the propagated interceptor must
      // reject that generated request before it reaches HTTP. The cancelled root is not evidence
      // of child cleanup, so wait for the actual generated request to fail.
      http.finishParts();
      await( completionAttempted );
      await( completionRejected );

      assertEquals( 1, http.requests.stream().filter( r -> r.method() == SdkHttpMethod.DELETE ).count() );
      SdkHttpRequest abort = http.requests.stream().filter( r -> r.method() == SdkHttpMethod.DELETE )
        .findFirst().orElseThrow();
      assertEquals( List.of( UPLOAD_ID ), abort.rawQueryParameters().get( "uploadId" ) );
      assertEquals( "/bucket/key", abort.encodedPath() );
      assertEquals( 0, http.requests.stream().filter( r -> r.method() == SdkHttpMethod.POST
        && r.rawQueryParameters().containsKey( "uploadId" ) ).count(), "CompleteMultipartUpload reached HTTP" );
      verify( client, never() ).close();
      assertFalse( http.closed.get(), "Stopping a transfer must not close the shared HTTP transport" );
    } finally {
      http.close();
    }
  }

  @Test
  void sdkMetadataRequestIsCancelledOnStop() throws Exception {
    assertSdkRequestCancellation( SdkHttpMethod.HEAD, 2 * MultipartHttpClient.PART_SIZE );
  }

  @Test
  void sdkSingleRequestCopyIsCancelledOnStop() throws Exception {
    assertSdkRequestCancellation( SdkHttpMethod.PUT, 1 );
  }

  @Test
  void sdkMultipartInitiationIsCancelledOnStop() throws Exception {
    assertSdkRequestCancellation( SdkHttpMethod.POST, 2 * MultipartHttpClient.PART_SIZE );
  }

  private void assertSdkRequestCancellation( SdkHttpMethod method, long sourceSize ) throws Exception {
    MultipartHttpClient http = new MultipartHttpClient( method, sourceSize );
    AtomicReference<CompletableFuture<CopyObjectResponse>> sdkCopy = new AtomicReference<>();
    try ( S3AsyncClient sdk = sdkClient( http ) ) {
      when( client.copyObject( any( CopyObjectRequest.class ) ) ).thenAnswer( invocation -> {
        CompletableFuture<CopyObjectResponse> result = sdk.copyObject( (CopyObjectRequest) invocation.getArgument( 0 ) );
        sdkCopy.set( result );
        return result;
      } );
      CopyObjectRequest request = copyRequest().toBuilder()
        .metadataDirective( MetadataDirective.REPLACE ).taggingDirective( TaggingDirective.REPLACE ).build();
      Future<?> result = worker.submit( () ->
        assertThrows( S3Transfer.CancelledException.class, () -> transfer.copy( request ) ) );

      await( http.paused );
      assertFalse( result.isDone() );
      stopped.set( true );
      result.get( WAIT_SECONDS, TimeUnit.SECONDS );
      await( http.requestCancelled );

      assertTrue( sdkCopy.get().isCancelled() );
      assertFalse( http.closed.get() );
      verify( client, never() ).abortMultipartUpload( any( AbortMultipartUploadRequest.class ) );
    } finally {
      http.close();
    }
  }

  private static S3AsyncClient sdkClient( MultipartHttpClient http ) {
    return S3AsyncClient.builder()
      .region( Region.US_EAST_1 )
      .credentialsProvider( StaticCredentialsProvider.create( AwsBasicCredentials.create( "test", "test" ) ) )
      .endpointOverride( URI.create( "http://s3.invalid" ) )
      .forcePathStyle( true )
      .httpClient( http )
      .overrideConfiguration( cfg -> cfg.apiCallTimeout( Duration.ofSeconds( 20 ) ) )
      .multipartEnabled( true )
      .multipartConfiguration( cfg -> cfg.thresholdInBytes( MultipartHttpClient.PART_SIZE )
        .minimumPartSizeInBytes( MultipartHttpClient.PART_SIZE ) )
      .build();
  }

  private static CopyObjectRequest copyRequest() {
    return CopyObjectRequest.builder().sourceBucket( "source" ).sourceKey( "original" )
      .destinationBucket( "bucket" ).destinationKey( "key" ).build();
  }

  private void rememberMultipartUpload() {
    afterExecution( transfer, CreateMultipartUploadRequest.builder().bucket( "bucket" ).key( "key" ).build(),
      CreateMultipartUploadResponse.builder().uploadId( UPLOAD_ID ).build() );
  }

  private static void afterExecution( S3Transfer target, SdkRequest request, SdkResponse response ) {
    Context.AfterExecution context = mock( Context.AfterExecution.class );
    when( context.request() ).thenReturn( request );
    when( context.response() ).thenReturn( response );
    target.afterExecution( context, new ExecutionAttributes() );
  }

  private void assertSingleAbortWithoutCancellationInterceptor() {
    ArgumentCaptor<AbortMultipartUploadRequest> abort = ArgumentCaptor.forClass( AbortMultipartUploadRequest.class );
    verify( client, times( 1 ) ).abortMultipartUpload( abort.capture() );
    assertEquals( "bucket", abort.getValue().bucket() );
    assertEquals( "key", abort.getValue().key() );
    assertEquals( UPLOAD_ID, abort.getValue().uploadId() );
    assertTrue( abort.getValue().overrideConfiguration()
      .map( cfg -> cfg.plugins().isEmpty() ).orElse( true ), "Abort must bypass cancellation" );
  }

  private static void await( CountDownLatch latch ) throws InterruptedException {
    assertTrue( latch.await( WAIT_SECONDS, TimeUnit.SECONDS ), "Timed out waiting for the expected SDK operation" );
  }

  private static class MultipartHttpClient implements SdkAsyncHttpClient {
    private static final long PART_SIZE = 5L * 1024 * 1024;
    private final List<SdkHttpRequest> requests = new CopyOnWriteArrayList<>();
    private final List<AsyncExecuteRequest> parts = new CopyOnWriteArrayList<>();
    private final List<CompletableFuture<Void>> pending = new CopyOnWriteArrayList<>();
    private final CountDownLatch partsRequested = new CountDownLatch( 2 );
    private final CountDownLatch aborted = new CountDownLatch( 1 );
    private final AtomicBoolean closed = new AtomicBoolean();
    private final SdkHttpMethod pauseMethod;
    private final long sourceSize;
    private final CountDownLatch paused = new CountDownLatch( 1 );
    private final CountDownLatch requestCancelled = new CountDownLatch( 1 );

    private MultipartHttpClient() {
      this( null, 2 * PART_SIZE );
    }

    private MultipartHttpClient( SdkHttpMethod pauseMethod, long sourceSize ) {
      this.pauseMethod = pauseMethod;
      this.sourceSize = sourceSize;
    }

    @Override
    public CompletableFuture<Void> execute( AsyncExecuteRequest execution ) {
      SdkHttpRequest request = execution.request();
      requests.add( request );
      if ( request.method() == pauseMethod ) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        pending.add( result );
        result.whenComplete( ( response, failure ) -> {
          if ( failure != null ) {
            requestCancelled.countDown();
          }
        } );
        paused.countDown();
        return result;
      }
      if ( request.method() == SdkHttpMethod.HEAD ) {
        respond( execution, 200, "", sourceSize );
      } else if ( request.method() == SdkHttpMethod.POST && request.rawQueryParameters().containsKey( "uploads" ) ) {
        respond( execution, 200, "<InitiateMultipartUploadResult><Bucket>bucket</Bucket><Key>key</Key>"
          + "<UploadId>" + UPLOAD_ID + "</UploadId></InitiateMultipartUploadResult>", -1 );
      } else if ( request.method() == SdkHttpMethod.PUT && request.rawQueryParameters().containsKey( "partNumber" ) ) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        parts.add( execution );
        pending.add( result );
        partsRequested.countDown();
        return result;
      } else if ( request.method() == SdkHttpMethod.DELETE && request.rawQueryParameters().containsKey( "uploadId" ) ) {
        respond( execution, 204, "", 0 );
        aborted.countDown();
      } else {
        return CompletableFuture.failedFuture( new AssertionError( "Unexpected HTTP request: " + request ) );
      }
      return CompletableFuture.completedFuture( null );
    }

    private void finishParts() {
      assertEquals( 2, parts.size() );
      for ( int i = 0; i < parts.size(); i++ ) {
        respond( parts.get( i ), 200, "<CopyPartResult><ETag>\"part-" + i + "\"</ETag>"
          + "<LastModified>2026-01-01T00:00:00Z</LastModified></CopyPartResult>", -1 );
        pending.get( i ).complete( null );
      }
    }

    private static void respond( AsyncExecuteRequest execution, int status, String xml, long contentLength ) {
      byte[] bytes = xml.getBytes( StandardCharsets.UTF_8 );
      execution.responseHandler().onHeaders( SdkHttpResponse.builder().statusCode( status )
        .putHeader( "Content-Type", "application/xml" )
        .putHeader( "Content-Length", Long.toString( contentLength < 0 ? bytes.length : contentLength ) ).build() );
      execution.responseHandler().onStream( SdkPublisher.fromIterable( bytes.length == 0
        ? Collections.emptyList() : Collections.singletonList( ByteBuffer.wrap( bytes ) ) ) );
    }

    @Override
    public void close() {
      closed.set( true );
      for ( CompletableFuture<Void> result : new ArrayList<>( pending ) ) {
        result.completeExceptionally( new CancellationException( "Test fixture cleanup" ) );
      }
    }
  }
}