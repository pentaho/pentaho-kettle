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



package org.pentaho.di.core.row;

import com.google.common.annotations.VisibleForTesting;
import org.pentaho.di.compatibility.Row;
import org.pentaho.di.compatibility.Value;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.util.Utils;
import org.pentaho.di.core.exception.KettleEOFException;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.exception.KettleFileException;
import org.pentaho.di.core.exception.KettlePluginException;
import org.pentaho.di.core.exception.KettleValueException;
import org.pentaho.di.core.row.value.ValueMetaFactory;
import org.pentaho.di.core.xml.XMLHandler;
import org.w3c.dom.Node;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;
import java.util.function.Predicate;

public class RowMeta implements RowMetaInterface {
  public static final String XML_META_TAG = "row-meta";
  public static final String XML_DATA_TAG = "row-data";

  private static final ValueMetaInterface[] EMPTY_VALUE_METAS = new ValueMetaInterface[ 0 ];

  private final ReentrantReadWriteLock lock;
  private final RowMetaCache cache;
  /**
   * Canonical immutable array of value metadata for this row. Arrays stored here are never mutated after publication
   * and are replaced exclusively via {@link #publish(ValueMetaInterface[], Consumer)} under {@code lock.writeLock()}.
   * Read methods snapshot a single array reference without acquiring {@code readLock()}.
   */
  private final AtomicReference<ValueMetaInterface[]> valueMetaArray = new AtomicReference<>( EMPTY_VALUE_METAS );
  List<Integer> needRealClone;

  public RowMeta() {
    this( EMPTY_VALUE_METAS, new RowMetaCache() );
  }

  /**
   * Copy constructor for clone
   *
   * @param rowMeta
   * @throws KettlePluginException
   */
  private RowMeta( RowMeta rowMeta, Integer targetType ) throws KettlePluginException {
    this( cloneValueMetas( rowMeta.valueMetaArray.get(), targetType ), new RowMetaCache( rowMeta.cache ) );
    this.needRealClone = rowMeta.needRealClone;
  }

  private static ValueMetaInterface[] cloneValueMetas( ValueMetaInterface[] source, Integer targetType )
    throws KettlePluginException {
    if ( source.length == 0 ) {
      return EMPTY_VALUE_METAS;
    }
    ValueMetaInterface[] cloned = new ValueMetaInterface[ source.length ];
    for ( int i = 0; i < source.length; i++ ) {
      ValueMetaInterface valueMetaInterface = source[ i ];
      cloned[ i ] = ValueMetaFactory
        .cloneValueMeta( valueMetaInterface, targetType == null ? valueMetaInterface.getType() : targetType );
    }
    return cloned;
  }

  private RowMeta( ValueMetaInterface[] valueMetas, RowMetaCache rowMetaCache ) {
    lock = new ReentrantReadWriteLock();
    this.cache = rowMetaCache;
    valueMetaArray.set( valueMetas );
    this.needRealClone = new ArrayList<>();
  }

  /**
   * Atomically publishes a new immutable value-meta array, resets {@link #needRealClone}, and updates {@link #cache}.
   * If the cache update throws, the cache is invalidated so subsequent lookups scan the published array rather than
   * observing stale mappings.
   *
   * @param next        immutable array to publish
   * @param cacheUpdate update to apply to {@link #cache} for {@code next}
   * @throws IllegalMonitorStateException if the current thread does not hold {@code lock.writeLock()}
   */
  private void publish( ValueMetaInterface[] next, Consumer<ValueMetaInterface[]> cacheUpdate ) {
    if ( !lock.isWriteLockedByCurrentThread() ) {
      throw new IllegalMonitorStateException( "publish() requires RowMeta writeLock" );
    }
    valueMetaArray.set( next );
    needRealClone = null;
    boolean cacheUpdated = false;
    try {
      cacheUpdate.accept( next );
      cacheUpdated = true;
    } finally {
      if ( !cacheUpdated ) {
        cache.invalidate();
      }
    }
  }

  @Override
  public RowMeta clone() {
    lock.readLock().lock();
    try {
      return new RowMeta( this, null );
    } catch ( Exception e ) {
      throw new RuntimeException( e );
    } finally {
      lock.readLock().unlock();
    }
  }

  /**
   * This method copies the row metadata and sets all values to the specified type (usually String)
   *
   * @param targetType The target type
   * @return The cloned metadata
   * @throws if the target type could not be loaded from the plugin registry
   */
  @Override
  public RowMetaInterface cloneToType( int targetType ) throws KettleValueException {
    lock.readLock().lock();
    try {
      return new RowMeta( this, targetType );
    } catch ( KettlePluginException e ) {
      throw new KettleValueException( e );
    } finally {
      lock.readLock().unlock();
    }
  }

  @Override
  public String toString() {
    StringBuilder buffer = new StringBuilder();
    ValueMetaInterface[] metas = valueMetaArray.get();
    boolean notFirst = false;
    for ( ValueMetaInterface valueMeta : metas ) {
      if ( notFirst ) {
        buffer.append( ", " );
      } else {
        notFirst = true;
      }
      buffer.append( "[" ).append( valueMeta.toString() ).append( "]" );
    }
    return buffer.toString();
  }

  /**
   * @return an unmodifiable snapshot view of the value metadata list
   */
  @Override
  public List<ValueMetaInterface> getValueMetaList() {
    // kept unmodifiable for backward compatibility; backed by an immutable snapshot array
    return Collections.unmodifiableList( Arrays.asList( valueMetaArray.get() ) );
  }

  /**
   * Replaces the field list with a defensive snapshot of {@code valueMetaList} and rebuilds internal name mappings so
   * subsequent external mutations to the supplied list cannot affect this row metadata.
   *
   * @param valueMetaList the list of valueMeta to set
   */
  @Override
  public void setValueMetaList( List<ValueMetaInterface> valueMetaList ) {
    lock.writeLock().lock();
    try {
      ValueMetaInterface[] next = valueMetaList.isEmpty()
        ? EMPTY_VALUE_METAS
        : valueMetaList.toArray( EMPTY_VALUE_METAS );
      publish( next, metas -> {
        cache.invalidate();
        for ( int i = 0; i < metas.length; i++ ) {
          cache.storeMapping( metas[ i ].getName(), i );
        }
      } );
    } finally {
      lock.writeLock().unlock();
    }
  }

  /**
   * @return the number of values in the row
   */
  @Override
  public int size() {
    return valueMetaArray.get().length;
  }

  /**
   * @return true if there are no elements in the row metadata
   */
  @Override
  public boolean isEmpty() {
    return valueMetaArray.get().length == 0;
  }

  @Override
  public boolean exists( ValueMetaInterface meta ) {
    return ( meta != null ) && searchValueMeta( meta.getName() ) != null;
  }

  /**
   * Add a metadata value. If a value with the same name already exists, it gets renamed.
   *
   * @param meta The metadata value to add
   */
  @Override
  public void addValueMeta( ValueMetaInterface meta ) {
    if ( meta != null ) {
      lock.writeLock().lock();
      try {
        ValueMetaInterface[] current = valueMetaArray.get();
        ValueMetaInterface newMeta;
        Integer existsIdx = cache.findAndCompare( meta.getName(), current );
        if ( existsIdx == null ) {
          newMeta = meta;
        } else {
          newMeta = renameValueMetaIfInRow( meta, null );
        }
        int sz = current.length;
        ValueMetaInterface[] next = Arrays.copyOf( current, sz + 1 );
        next[ sz ] = newMeta;
        publish( next, metas -> cache.storeMapping( newMeta.getName(), sz ) );
      } finally {
        lock.writeLock().unlock();
      }
    }
  }

  /**
   * Add a metadata value on a certain location in the row. If a value with the same name already exists, it gets
   * renamed. Remember to change the data row according to this.
   *
   * @param index The index where the metadata value needs to be put in the row
   * @param meta  The metadata value to add to the row
   */
  @Override
  public void addValueMeta( int index, ValueMetaInterface meta ) {
    if ( meta != null ) {
      lock.writeLock().lock();
      try {
        ValueMetaInterface[] current = valueMetaArray.get();
        int sz = current.length;
        if ( index < 0 || index > sz ) {
          throw new IndexOutOfBoundsException( "Index: " + index + ", Size: " + sz );
        }
        ValueMetaInterface newMeta;
        Integer existsIdx = cache.findAndCompare( meta.getName(), current );
        if ( existsIdx == null ) {
          newMeta = meta;
        } else {
          newMeta = renameValueMetaIfInRow( meta, null );
        }
        ValueMetaInterface[] next = new ValueMetaInterface[ sz + 1 ];
        System.arraycopy( current, 0, next, 0, index );
        next[ index ] = newMeta;
        System.arraycopy( current, index, next, index + 1, sz - index );
        publish( next, metas -> {
          cache.storeMapping( newMeta.getName(), index );
          cache.updateFrom( index + 1, metas );
        } );
      } finally {
        lock.writeLock().unlock();
      }
    }
  }

  /**
   * Get the value metadata on the specified index.
   *
   * @param index The index to get the value metadata from
   * @return The value metadata specified by the index.
   */
  @Override
  public ValueMetaInterface getValueMeta( int index ) {
    ValueMetaInterface[] metas = valueMetaArray.get();
    if ( ( index >= 0 ) && ( index < metas.length ) ) {
      return metas[ index ];
    } else {
      return null;
    }
  }

  /**
   * Replaces a value meta entry in the row metadata with another one
   *
   * @param index     The index in the row to replace at
   * @param valueMeta the metadata to replace with
   */
  @Override
  public void setValueMeta( int index, ValueMetaInterface valueMeta ) {
    if ( valueMeta != null ) {
      lock.writeLock().lock();
      try {
        ValueMetaInterface[] current = valueMetaArray.get();
        Objects.checkIndex( index, current.length );
        ValueMetaInterface old = current[ index ];
        ValueMetaInterface newMeta = valueMeta;

        // try to check if a ValueMeta with the same name already exists
        int existsIndex = indexOfValue( valueMeta.getName() );
        // if it exists and it's not in the requested position
        // we need to take care of renaming
        if ( existsIndex >= 0 && existsIndex != index ) {
          newMeta = renameValueMetaIfInRow( valueMeta, null );
        }
        ValueMetaInterface[] next = current.clone();
        next[ index ] = newMeta;
        final ValueMetaInterface publishedMeta = newMeta;
        publish( next, metas -> cache.replaceMapping( old.getName(), publishedMeta.getName(), index ) );
      } finally {
        lock.writeLock().unlock();
      }
    }
  }

  /**
   * Get a String value from a row of data. Convert data if this needed.
   *
   * @param dataRow the row of data
   * @param index   the index
   * @return The string found on that position in the row
   * @throws KettleValueException in case there was a problem converting the data.
   */
  @Override
  public String getString( Object[] dataRow, int index ) throws KettleValueException {
    if ( dataRow == null ) {
      return null;
    }
    ValueMetaInterface meta = getValueMeta( index );
    return meta.getString( dataRow[ index ] );
  }

  /**
   * Get an Integer value from a row of data. Convert data if this needed.
   *
   * @param dataRow the row of data
   * @param index   the index
   * @return The integer found on that position in the row
   * @throws KettleValueException in case there was a problem converting the data.
   */
  @Override
  public Long getInteger( Object[] dataRow, int index ) throws KettleValueException {
    if ( dataRow == null ) {
      return null;
    }
    ValueMetaInterface meta = getValueMeta( index );
    return meta.getInteger( dataRow[ index ] );
  }

  /**
   * Get a Number value from a row of data. Convert data if this needed.
   *
   * @param dataRow the row of data
   * @param index   the index
   * @return The number found on that position in the row
   * @throws KettleValueException in case there was a problem converting the data.
   */
  @Override
  public Double getNumber( Object[] dataRow, int index ) throws KettleValueException {
    if ( dataRow == null ) {
      return null;
    }
    ValueMetaInterface meta = getValueMeta( index );
    return meta.getNumber( dataRow[ index ] );
  }

  /**
   * Get a Date value from a row of data. Convert data if this needed.
   *
   * @param dataRow the row of data
   * @param index   the index
   * @return The date found on that position in the row
   * @throws KettleValueException in case there was a problem converting the data.
   */
  @Override
  public Date getDate( Object[] dataRow, int index ) throws KettleValueException {
    if ( dataRow == null ) {
      return null;
    }
    ValueMetaInterface meta = getValueMeta( index );
    return meta.getDate( dataRow[ index ] );
  }

  /**
   * Get a BigNumber value from a row of data. Convert data if this needed.
   *
   * @param dataRow the row of data
   * @param index   the index
   * @return The bignumber found on that position in the row
   * @throws KettleValueException in case there was a problem converting the data.
   */
  @Override
  public BigDecimal getBigNumber( Object[] dataRow, int index ) throws KettleValueException {
    if ( dataRow == null ) {
      return null;
    }
    ValueMetaInterface meta = getValueMeta( index );
    return meta.getBigNumber( dataRow[ index ] );
  }

  /**
   * Get a Boolean value from a row of data. Convert data if this needed.
   *
   * @param dataRow the row of data
   * @param index   the index
   * @return The boolean found on that position in the row
   * @throws KettleValueException in case there was a problem converting the data.
   */
  @Override
  public Boolean getBoolean( Object[] dataRow, int index ) throws KettleValueException {
    if ( dataRow == null ) {
      return null;
    }
    ValueMetaInterface meta = getValueMeta( index );
    return meta.getBoolean( dataRow[ index ] );
  }

  /**
   * Get a Binary value from a row of data. Convert data if this needed.
   *
   * @param dataRow the row of data
   * @param index   the index
   * @return The binary found on that position in the row
   * @throws KettleValueException in case there was a problem converting the data.
   */
  @Override
  public byte[] getBinary( Object[] dataRow, int index ) throws KettleValueException {
    if ( dataRow == null ) {
      return null;
    }
    ValueMetaInterface meta = getValueMeta( index );
    return meta.getBinary( dataRow[ index ] );
  }

  /**
   * Determines whether a value in a row is null. A value is null when the object is null or when it's an empty String
   *
   * @param dataRow The row of data
   * @param index   the index to reference
   * @return true if the value on the index is null.
   * @throws KettleValueException in case there is a conversion error (only thrown in case of lazy conversion)
   */
  @Override
  public boolean isNull( Object[] dataRow, int index ) throws KettleValueException {
    if ( dataRow == null ) {
      // I guess so...
      return true;
    }
    return getValueMeta( index ).isNull( dataRow[ index ] );
  }

  /**
   * @return a cloned Object[] object.
   * @throws KettleValueException in case something is not quite right with the expected data
   */
  @Override
  public Object[] cloneRow( Object[] objects ) throws KettleValueException {
    return cloneRow( objects, objects.clone() );
  }

  /**
   * @return a cloned Object[] object.
   * @throws KettleValueException in case something is not quite right with the expected data
   */
  @Override
  public Object[] cloneRow( Object[] objects, Object[] newObjects ) throws KettleValueException {
    lock.writeLock().lock();
    try {
      List<Integer> list = getOrCreateValuesThatNeedRealClone();
      ValueMetaInterface[] metas = valueMetaArray.get();
      for ( Integer i : list ) {
        ValueMetaInterface valueMeta = metas[ i ];
        newObjects[ i ] = valueMeta.cloneValueData( objects[ i ] );
      }
      return newObjects;
    } finally {
      lock.writeLock().unlock();
    }
  }

  @VisibleForTesting
  List<Integer> getOrCreateValuesThatNeedRealClone() {
    lock.writeLock().lock();
    try {
      if ( needRealClone == null ) {
        ValueMetaInterface[] values = valueMetaArray.get();
        int len = values.length;
        needRealClone = new ArrayList<>( len );
        for ( int i = 0; i < len; i++ ) {
          ValueMetaInterface valueMeta = values[ i ];
          if ( valueMeta.requiresRealClone() ) {
            needRealClone.add( i );
          }
        }
      }
    } finally {
      lock.writeLock().unlock();
    }
    return needRealClone;
  }

  @Override
  public String getString( Object[] dataRow, String valueName, String defaultValue ) throws KettleValueException {
    int index = indexOfValue( valueName );
    if ( index < 0 ) {
      return defaultValue;
    }
    return getString( dataRow, index );
  }

  @Override
  public Long getInteger( Object[] dataRow, String valueName, Long defaultValue ) throws KettleValueException {
    int index = indexOfValue( valueName );
    if ( index < 0 ) {
      return defaultValue;
    }
    return getInteger( dataRow, index );
  }

  @Override
  public Date getDate( Object[] dataRow, String valueName, Date defaultValue ) throws KettleValueException {
    int index = indexOfValue( valueName );
    if ( index < 0 ) {
      return defaultValue;
    }
    return getDate( dataRow, index );
  }

  /**
   * Searches the index of a value meta with a given name
   *
   * @param valueName the name of the value metadata to look for
   * @return the index or -1 in case we didn't find the value
   */
  @Override
  public int indexOfValue( String valueName ) {
    if ( valueName == null ) {
      return -1;
    }

    lock.writeLock().lock();
    try {
      ValueMetaInterface[] metas = valueMetaArray.get();
      Integer index = cache.findAndCompare( valueName, metas );
      for ( int i = 0; ( index == null ) && ( i < metas.length ); i++ ) {
        if ( valueName.equalsIgnoreCase( metas[ i ].getName() ) ) {
          index = i;
          cache.storeMapping( valueName, index );
          needRealClone = null;
        }
      }
      if ( index == null ) {
        return -1;
      }
      return index;
    } finally {
      lock.writeLock().unlock();
    }
  }

  /**
   * Searches for a value with a certain name in the value meta list
   *
   * @param valueName The value name to search for
   * @return The value metadata or null if nothing was found
   */
  @Override
  public ValueMetaInterface searchValueMeta( String valueName ) {
    lock.writeLock().lock();
    try {
      Integer index = indexOfValue( valueName );
      if ( index < 0 ) {
        return null;
      }
      return valueMetaArray.get()[ index ];
    } finally {
      lock.writeLock().unlock();
    }
  }

  @Override
  public void addRowMeta( RowMetaInterface rowMeta ) {
    for ( int i = 0; i < rowMeta.size(); i++ ) {
      addValueMeta( rowMeta.getValueMeta( i ) );
    }
  }

  /**
   * Merge the values of row r to this Row. The values that are not yet in the row are added unchanged. The values that
   * are in the row are renamed to name_2, name_3, etc.
   *
   * @param r The row to be merged with this row
   */
  @Override
  public void mergeRowMeta( RowMetaInterface r ) {
    mergeRowMeta( r, null );
  }

  /**
   * Merge the values of row r to this Row. The fields that are not yet in the row are added unchanged. The fields that
   * are in the row are renamed to name_2, name_3, etc. If the fields are renamed, the provided originStepName will be
   * assigned as the origin step for those fields.
   *
   * @param r              The row to be merged with this row
   * @param originStepName The name to use as the origin step
   */
  @Override
  public void mergeRowMeta( RowMetaInterface r, String originStepName ) {
    lock.writeLock().lock();
    try {
      int incomingCount = r.size();
      if ( incomingCount == 0 ) {
        return;
      }
      ValueMetaInterface[] current = valueMetaArray.get();
      int curLen = current.length;
      Set<String> seenNames = new HashSet<>( ( curLen + incomingCount ) * 2 );
      for ( ValueMetaInterface existing : current ) {
        if ( existing != null && existing.getName() != null ) {
          seenNames.add( existing.getName().toLowerCase() );
        }
      }
      ValueMetaInterface[] next = Arrays.copyOf( current, curLen + incomingCount );
      for ( int x = 0; x < incomingCount; x++ ) {
        ValueMetaInterface field = r.getValueMeta( x );
        String name = field.getName();
        ValueMetaInterface toAdd;
        if ( name == null || !seenNames.contains( name.toLowerCase() ) ) {
          toAdd = field;
        } else {
          toAdd = renameValueMetaIfInRow( field, originStepName,
            candidate -> seenNames.contains( candidate.toLowerCase() ) );
        }
        next[ curLen + x ] = toAdd;
        if ( toAdd.getName() != null ) {
          seenNames.add( toAdd.getName().toLowerCase() );
        }
      }
      publish( next, metas -> {
        for ( int i = curLen; i < metas.length; i++ ) {
          cache.storeMapping( metas[ i ].getName(), i );
        }
      } );
    } finally {
      lock.writeLock().unlock();
    }
  }

  private ValueMetaInterface renameValueMetaIfInRow( ValueMetaInterface valueMeta, String originStep ) {
    return renameValueMetaIfInRow( valueMeta, originStep, name -> searchValueMeta( name ) != null );
  }

  private ValueMetaInterface renameValueMetaIfInRow( ValueMetaInterface valueMeta, String originStep,
                                                     Predicate<String> nameExists ) {
    // We want to rename the field to Name[2], Name[3], ...
    //
    int index = 1;
    String name = valueMeta.getName() + "_" + index;
    while ( nameExists.test( name ) ) {
      index++;
      name = valueMeta.getName() + "_" + index;
    }

    // Create a copy of the valueMeta object to make sure we don't rename any other value meta objects.
    // It's only being renamed because of the addition to THIS row metadata object, not another.
    //
    ValueMetaInterface copy = valueMeta.clone();

    // OK, this is the new name and origin to pick
    //
    copy.setName( name );
    if ( originStep != null ) {
      copy.setOrigin( originStep );
    }
    return copy;
  }

  /**
   * Get an array of the names of all the Values in the Row.
   *
   * @return an array of Strings: the names of all the Values in the Row.
   */
  @Override
  public String[] getFieldNames() {
    lock.readLock().lock();
    try {
      String[] retval = new String[ size() ];

      for ( int i = 0; i < size(); i++ ) {
        String valueName = getValueMeta( i ).getName();
        retval[i] = valueName == null ? "" : valueName;
      }

      return retval;
    } finally {
      lock.readLock().unlock();
    }
  }

  /**
   * Write ONLY the specified data to the outputStream
   *
   * @throws KettleFileException in case things go awry
   */
  @Override
  public void writeData( DataOutputStream outputStream, Object[] data ) throws KettleFileException {
    lock.readLock().lock();
    try {
      // Write all values in the row
      for ( int i = 0; i < size(); i++ ) {
        getValueMeta( i ).writeData( outputStream, data[ i ] );
      }

      // If there are 0 values in the row, we write a marker flag to be able to detect an EOF on the other end (sockets
      // etc)
      //
      if ( size() == 0 ) {
        try {
          outputStream.writeBoolean( true );
        } catch ( IOException e ) {
          throw new KettleFileException( "Error writing marker flag", e );
        }
      }
    } finally {
      lock.readLock().unlock();
    }
  }

  /**
   * Write ONLY the specified metadata to the outputStream
   *
   * @throws KettleFileException in case things go awry
   */
  @Override
  public void writeMeta( DataOutputStream outputStream ) throws KettleFileException {
    lock.readLock().lock();
    try {
      // First handle the number of fields in a row
      try {
        outputStream.writeInt( size() );
      } catch ( IOException e ) {
        throw new KettleFileException( "Unable to write nr of metadata values", e );
      }

      // Write all values in the row
      for ( int i = 0; i < size(); i++ ) {
        getValueMeta( i ).writeMeta( outputStream );
      }
    } finally {
      lock.readLock().unlock();
    }

  }

  public RowMeta( DataInputStream inputStream ) throws KettleFileException, SocketTimeoutException {
    this();

    int nr;
    try {
      nr = inputStream.readInt();
    } catch ( SocketTimeoutException e ) {
      throw e;
    } catch ( EOFException e ) {
      throw new KettleEOFException(
        "End of file while reading the number of metadata values in the row metadata", e );
    } catch ( IOException e ) {
      throw new KettleFileException( "Unable to read nr of metadata values: " + e.toString(), e );
    }

    for ( int i = 0; i < nr; i++ ) {
      try {
        int type = inputStream.readInt();
        ValueMetaInterface valueMeta = ValueMetaFactory.createValueMeta( type );
        valueMeta.readMetaData( inputStream );
        addValueMeta( valueMeta );
      } catch ( EOFException e ) {
        throw new KettleEOFException( e );
      } catch ( Exception e ) {
        throw new KettleFileException( toString() + " : Unable to read row metadata from input stream", e );
      }

    }
  }

  @Override
  public Object[] readData( DataInputStream inputStream ) throws KettleFileException, SocketTimeoutException {
    lock.readLock().lock();
    try {
      Object[] data = new Object[ size() ];
      for ( int i = 0; i < size(); i++ ) {
        data[ i ] = getValueMeta( i ).readData( inputStream );
      }
      if ( size() == 0 ) {
        try {
          inputStream.readBoolean();
        } catch ( EOFException e ) {
          throw new KettleEOFException( e );
        } catch ( SocketTimeoutException e ) {
          throw e;
        } catch ( IOException e ) {
          throw new KettleFileException( toString() + " : Unable to read the marker flag data from input stream", e );
        }

      }
      return data;
    } finally {
      lock.readLock().unlock();
    }
  }

  @Override
  public void clear() {
    lock.writeLock().lock();
    try {
      publish( EMPTY_VALUE_METAS, metas -> cache.invalidate() );
    } finally {
      lock.writeLock().unlock();
    }
  }

  @Override
  public void removeValueMeta( String valueName ) throws KettleValueException {
    lock.writeLock().lock();
    try {
      int index = indexOfValue( valueName );
      if ( index < 0 ) {
        throw new KettleValueException( "Unable to find value metadata with name '"
          + valueName + "', so I can't delete it." );
      }
      removeValueMeta( index );
    } finally {
      lock.writeLock().unlock();
    }
  }

  @Override
  public void removeValueMeta( int index ) {
    lock.writeLock().lock();
    try {
      ValueMetaInterface[] current = valueMetaArray.get();
      int sz = current.length;
      Objects.checkIndex( index, sz );
      ValueMetaInterface old = current[ index ];
      ValueMetaInterface[] next;
      if ( sz == 1 ) {
        next = EMPTY_VALUE_METAS;
      } else {
        next = new ValueMetaInterface[ sz - 1 ];
        System.arraycopy( current, 0, next, 0, index );
        System.arraycopy( current, index + 1, next, index, sz - index - 1 );
      }
      publish( next, metas -> {
        if ( old != null ) {
          cache.removeMapping( old.getName() );
        }
        cache.updateFrom( index, metas );
      } );
    } finally {
      lock.writeLock().unlock();
    }
  }

  /**
   * @return a string with a description of all the metadata values of the complete row of metadata
   */
  @Override
  public String toStringMeta() {
    StringBuilder buffer = new StringBuilder();
    ValueMetaInterface[] metas = valueMetaArray.get();
    boolean notFirst = false;
    for ( ValueMetaInterface valueMeta : metas ) {
      if ( notFirst ) {
        buffer.append( ", " );
      } else {
        notFirst = true;
      }
      buffer.append( "[" ).append( valueMeta.toStringMeta() ).append( "]" );
    }
    return buffer.toString();
  }

  /**
   * Get the string representation of the data in a row of data
   *
   * @param row the row of data to convert to string
   * @return the row of data in string form
   * @throws KettleValueException in case of a conversion error
   */
  @Override
  public String getString( Object[] row ) throws KettleValueException {
    lock.readLock().lock();
    try {
      StringBuilder buffer = new StringBuilder();
      for ( int i = 0; i < size(); i++ ) {
        if ( i > 0 ) {
          buffer.append( ", " );
        }
        buffer.append( "[" );
        buffer.append( getString( row, i ) );
        buffer.append( "]" );
      }
      return buffer.toString();
    } finally {
      lock.readLock().unlock();
    }
  }

  /**
   * Get an array of strings showing the name of the values in the row padded to a maximum length, followed by the types
   * of the values.
   *
   * @param maxlen The length to which the name will be padded.
   * @return an array of strings: the names and the types of the fieldnames in the row.
   */
  @Override
  public String[] getFieldNamesAndTypes( int maxlen ) {
    lock.readLock().lock();
    try {
      final int size = size();
      String[] retval = new String[ size ];

      for ( int i = 0; i < size; i++ ) {
        ValueMetaInterface v = getValueMeta( i );
        retval[ i ] = Const.rightPad( v.getName(), maxlen ) + "   (" + v.getTypeDesc() + ")";
      }

      return retval;
    } finally {
      lock.readLock().unlock();
    }
  }

  /**
   * Compare 2 rows with each other using certain values in the rows and also considering the specified ascending
   * clauses of the value metadata.
   *
   * @param rowData1 The first row of data
   * @param rowData2 The second row of data
   * @param fieldnrs the fields to compare on (in that order)
   * @return 0 if the rows are considered equal, -1 is data1 is smaller, 1 if data2 is smaller.
   * @throws KettleValueException
   */
  @Override
  public int compare( Object[] rowData1, Object[] rowData2, int[] fieldnrs ) throws KettleValueException {
    lock.readLock().lock();
    try {
      for ( int fieldnr : fieldnrs ) {
        ValueMetaInterface valueMeta = getValueMeta( fieldnr );

        int cmp = valueMeta.compare( rowData1[ fieldnr ], rowData2[ fieldnr ] );
        if ( cmp != 0 ) {
          return cmp;
        }
      }

      return 0;
    } finally {
      lock.readLock().unlock();
    }
  }

  /**
   * Compare 2 rows with each other for equality using certain values in the rows and also considering the case
   * sensitivity flag.
   *
   * @param rowData1 The first row of data
   * @param rowData2 The second row of data
   * @param fieldnrs the fields to compare on (in that order)
   * @return true if the rows are considered equal, false if they are not.
   * @throws KettleValueException
   */
  /**
   * Returns the {@link ValueMetaInterface} at {@code index} from a captured snapshot, throwing
   * {@link NullPointerException} if {@code index} is out of range (matching prior {@code getValueMeta()} semantics).
   *
   * @param metas the immutable metadata snapshot captured at comparison start
   * @param index the field index to retrieve
   * @return non-null {@link ValueMetaInterface} at {@code index}
   */
  private static ValueMetaInterface requireValueMeta( ValueMetaInterface[] metas, int index ) {
    if ( index >= 0 && index < metas.length ) {
      ValueMetaInterface meta = metas[ index ];
      if ( meta != null ) {
        return meta;
      }
    }
    return Objects.requireNonNull( null, () -> "No value metadata at index " + index );
  }

  @Override
  public boolean equals( Object[] rowData1, Object[] rowData2, int[] fieldnrs ) throws KettleValueException {
    ValueMetaInterface[] metas = valueMetaArray.get();
    for ( int fieldnr : fieldnrs ) {
      ValueMetaInterface valueMeta = requireValueMeta( metas, fieldnr );

      int cmp = valueMeta.compare( rowData1[ fieldnr ], rowData2[ fieldnr ] );
      if ( cmp != 0 ) {
        return false;
      }
    }

    return true;
  }

  /**
   * Compare 2 rows with each other using certain values in the rows and also considering the specified ascending
   * clauses of the value metadata.
   *
   * @param rowData1  The first row of data
   * @param rowData2  The second row of data
   * @param fieldnrs1 The indexes of the values to compare in the first row
   * @param fieldnrs2 The indexes of the values to compare with in the second row
   * @return 0 if the rows are considered equal, -1 is data1 is smaller, 1 if data2 is smaller.
   * @throws KettleValueException
   */
  @Override
  public int compare( Object[] rowData1, Object[] rowData2, int[] fieldnrs1, int[] fieldnrs2 )
    throws KettleValueException {
    int len = ( fieldnrs1.length < fieldnrs2.length ) ? fieldnrs1.length : fieldnrs2.length;
    ValueMetaInterface[] metas = valueMetaArray.get();
    for ( int i = 0; i < len; i++ ) {
      ValueMetaInterface valueMeta = requireValueMeta( metas, fieldnrs1[ i ] );

      int cmp = valueMeta.compare( rowData1[ fieldnrs1[ i ] ], rowData2[ fieldnrs2[ i ] ] );
      if ( cmp != 0 ) {
        return cmp;
      }
    }

    return 0;
  }

  /**
   * Compare 2 rows with each other using certain values in the rows and also considering the specified ascending
   * clauses of the value metadata.
   *
   * @param rowData1  The first row of data
   * @param rowMeta2  the metadata of the second row of data
   * @param rowData2  The second row of data
   * @param fieldnrs1 The indexes of the values to compare in the first row
   * @param fieldnrs2 The indexes of the values to compare with in the second row
   * @return 0 if the rows are considered equal, -1 is data1 is smaller, 1 if data2 is smaller.
   * @throws KettleValueException
   */
  @Override
  public int compare( Object[] rowData1, RowMetaInterface rowMeta2, Object[] rowData2, int[] fieldnrs1,
                      int[] fieldnrs2 ) throws KettleValueException {
    int len = ( fieldnrs1.length < fieldnrs2.length ) ? fieldnrs1.length : fieldnrs2.length;
    ValueMetaInterface[] metas1 = valueMetaArray.get();
    ValueMetaInterface[] metas2 = null;
    if ( rowMeta2 == this ) {
      metas2 = metas1;
    } else if ( rowMeta2 instanceof RowMeta ) {
      metas2 = ( (RowMeta) rowMeta2 ).valueMetaArray.get();
    }
    for ( int i = 0; i < len; i++ ) {
      ValueMetaInterface valueMeta1 = requireValueMeta( metas1, fieldnrs1[ i ] );
      ValueMetaInterface valueMeta2 = ( metas2 != null )
        ? requireValueMeta( metas2, fieldnrs2[ i ] )
        : rowMeta2.getValueMeta( fieldnrs2[ i ] );

      int cmp = valueMeta1.compare( rowData1[ fieldnrs1[ i ] ], valueMeta2, rowData2[ fieldnrs2[ i ] ] );
      if ( cmp != 0 ) {
        return cmp;
      }
    }

    return 0;
  }

  /**
   * Compare 2 rows with each other using all values in the rows and also considering the specified ascending clauses of
   * the value metadata.
   *
   * @param rowData1 The first row of data
   * @param rowData2 The second row of data
   * @return 0 if the rows are considered equal, -1 is data1 is smaller, 1 if data2 is smaller.
   * @throws KettleValueException
   */
  @Override
  public int compare( Object[] rowData1, Object[] rowData2 ) throws KettleValueException {
    ValueMetaInterface[] metas = valueMetaArray.get();
    for ( int i = 0, len = metas.length; i < len; i++ ) {
      int cmp = metas[ i ].compare( rowData1[ i ], rowData2[ i ] );
      if ( cmp != 0 ) {
        return cmp;
      }
    }

    return 0;
  }

  /**
   * Compare 2 rows in canonical ascending order, ignoring each field's {@code sortedDescending} flag.
   * Used by {@link org.pentaho.di.core.RowMetaAndData#compareTo} so stored and probe keys share a
   * consistent total order inside hash-table tree bins regardless of upstream stream sort flags.
   *
   * @param rowData1 The first row of data
   * @param rowData2 The second row of data
   * @return 0 if the rows are considered equal, negative if rowData1 is smaller, positive if rowData1 is larger.
   * @throws KettleValueException if a value comparison fails
   */
  public int compareAscending( Object[] rowData1, Object[] rowData2 ) throws KettleValueException {
    ValueMetaInterface[] metas = valueMetaArray.get();
    for ( int i = 0, len = metas.length; i < len; i++ ) {
      ValueMetaInterface valueMeta = metas[ i ];
      int cmp = valueMeta.compare( rowData1[ i ], rowData2[ i ] );
      if ( cmp != 0 ) {
        return normalizeAscending( valueMeta, cmp );
      }
    }

    return 0;
  }

  /**
   * Inverts a non-zero comparison result when {@code valueMeta} is configured as descending, avoiding
   * {@link Integer#MIN_VALUE} negation overflow.
   *
   * @param valueMeta the field metadata that produced {@code cmp}
   * @param cmp       the non-zero comparison result
   * @return the comparison result normalized to ascending order
   */
  private static int normalizeAscending( ValueMetaInterface valueMeta, int cmp ) {
    if ( valueMeta.isSortedDescending() ) {
      return cmp < 0 ? 1 : -1;
    }
    return cmp;
  }

  /**
   * Calculate a hashCode of the content (not the index) of the data specified NOTE: This method uses a simple XOR of
   * the individual hashCodes which can result in a lot of collisions for similar types of data (e.g. [A,B] == [B,A] and
   * is not suitable for normal use. It is kept to provide backward compatibility with CombinationLookup.lookupValues()
   *
   * @param rowData The data to calculate a hashCode with
   * @return the calculated hashCode
   * @throws KettleValueException in case there is a data conversion error
   * @deprecated
   */
  @Override
  @Deprecated
  public int oldXORHashCode( Object[] rowData ) throws KettleValueException {
    int hash = 0;
    lock.readLock().lock();
    try {
      for ( int i = 0; i < size(); i++ ) {
        ValueMetaInterface valueMeta = getValueMeta( i );
        hash ^= valueMeta.hashCode( rowData[ i ] );
      }

      return hash;
    } finally {
      lock.readLock().unlock();
    }
  }

  /**
   * Calculates a simple hashCode of all the native data objects in the supplied row. This method will return a better
   * distribution of values for rows of numbers or rows with the same values in different positions. NOTE: This method
   * performs against the native values, not the values returned by ValueMeta. This means that if you have two rows with
   * different primitive values ['2008-01-01:12:30'] and ['2008-01-01:00:00'] that use a format object to change the
   * value (as Date yyyy-MM-dd), the hashCodes will be different resulting in the two rows not being considered equal
   * via the hashCode even though compare() or equals() might consider them to be.
   *
   * @param rowData The data to calculate a hashCode with
   * @return the calculated hashCode
   * @throws KettleValueException in case there is a data conversion error
   */
  /**
   * Calculates a well-distributed 32-bit deep hash code for {@code rowData} using Murmur3 mixing.
   * Mixing each element prevents linear composite-key collisions (such as {@code 31 * a + b} under
   * {@link Arrays#deepHashCode}) while preserving content-based hashing for {@code byte[]} and nested arrays.
   *
   * @param rowData The data to calculate a hashCode with
   * @return the calculated hashCode
   * @throws KettleValueException in case there is a data conversion error
   */
  @Override
  public int hashCode( Object[] rowData ) throws KettleValueException {
    if ( rowData == null ) {
      return 0;
    }
    int h = 0x811c9dc5;
    for ( Object elem : rowData ) {
      int k = elementHashCode( elem );
      k *= 0xcc9e2d51;
      k = Integer.rotateLeft( k, 15 );
      k *= 0x1b873593;
      h ^= k;
      h = Integer.rotateLeft( h, 13 ) * 5 + 0xe6546b64;
    }
    h ^= rowData.length;
    h ^= ( h >>> 16 );
    h *= 0x85ebca6b;
    h ^= ( h >>> 13 );
    h *= 0xc2b2ae35;
    h ^= ( h >>> 16 );
    return h;
  }

  /**
   * Computes a content-based hash code for a single row element, handling {@code null}, {@code byte[]},
   * nested {@code Object[]}, and primitive arrays consistently with {@link Arrays#deepHashCode}.
   *
   * @param elem the row field value (may be {@code null})
   * @return the element's hash code
   */
  private static int elementHashCode( Object elem ) {
    if ( elem == null ) {
      return 0;
    }
    if ( elem instanceof byte[] ) {
      return Arrays.hashCode( (byte[]) elem );
    }
    if ( elem instanceof Object[] ) {
      return Arrays.deepHashCode( (Object[]) elem );
    }
    if ( elem.getClass().isArray() ) {
      return Arrays.deepHashCode( new Object[] { elem } );
    }
    return elem.hashCode();
  }

  /**
   * Calculates a hashcode of the converted value of all objects in the supplied row. This method returns distinct
   * values for nulls of different data types and will return the same hashCode for different native values that have a
   * ValueMeta converting them into the same value (e.g. ['2008-01-01:12:30'] and ['2008-01-01:00:00'] as Date
   * yyyy-MM-dd)
   *
   * @param rowData The data to calculate a hashCode with
   * @return the calculated hashCode
   * @throws KettleValueException in case there is a data conversion error
   */
  @Override
  public int convertedValuesHashCode( Object[] rowData ) throws KettleValueException {
    if ( rowData == null ) {
      return 0;
    }

    int result = 1;
    lock.readLock().lock();
    try {
      for ( int i = 0; i < rowData.length; i++ ) {
        result = 31 * result + getValueMeta( i ).hashCode();
      }
      return result;
    } finally {
      lock.readLock().unlock();
    }
  }

  /**
   * Serialize a row of data to byte[]
   *
   * @param metadata the metadata to use
   * @param row      the row of data
   * @return a serialized form of the data as a byte array
   */
  public static byte[] extractData( RowMetaInterface metadata, Object[] row ) {
    try {
      ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
      DataOutputStream dataOutputStream = new DataOutputStream( byteArrayOutputStream );
      metadata.writeData( dataOutputStream, row );
      dataOutputStream.close();
      byteArrayOutputStream.close();
      return byteArrayOutputStream.toByteArray();
    } catch ( Exception e ) {
      throw new RuntimeException( "Error serializing row to byte array", e );
    }
  }

  /**
   * Create a row of data bases on a serialized format (byte[])
   *
   * @param data     the serialized data
   * @param metadata the metadata to use
   * @return a new row of data
   */
  public static Object[] getRow( RowMetaInterface metadata, byte[] data ) {
    try {
      ByteArrayInputStream byteArrayInputStream = new ByteArrayInputStream( data );
      DataInputStream dataInputStream = new DataInputStream( byteArrayInputStream );
      return metadata.readData( dataInputStream );
    } catch ( Exception e ) {
      throw new RuntimeException( "Error de-serializing row of data from byte array", e );
    }
  }

  public static Row createOriginalRow( RowMetaInterface rowMeta, Object[] rowData ) throws KettleValueException {
    Row row = new Row();

    for ( int i = 0; i < rowMeta.size(); i++ ) {
      ValueMetaInterface valueMeta = rowMeta.getValueMeta( i );
      Object valueData = rowData[ i ];

      Value value = valueMeta.createOriginalValue( valueData );
      row.addValue( value );
    }

    return row;
  }

  /**
   * @return an XML representation of the row metadata
   * @throws IOException Thrown in case there is an (Base64/GZip) encoding problem
   */
  @Override
  public String getMetaXML() throws IOException {
    StringBuilder xml = new StringBuilder();

    xml.append( "<" ).append( XML_META_TAG ).append( ">" );

    lock.readLock().lock();
    try {
      for ( int i = 0; i < size(); i++ ) {
        xml.append( getValueMeta( i ).getMetaXML() );
      }
    } finally {
      lock.readLock().unlock();
    }

    xml.append( "</" ).append( XML_META_TAG ).append( ">" );

    return xml.toString();
  }

  /**
   * Create a new row metadata object from XML
   *
   * @param node the XML node to deserialize from
   * @throws IOException Thrown in case there is an (Base64/GZip) decoding problem
   */
  public RowMeta( Node node ) throws KettleException {
    this();

    int nrValues = XMLHandler.countNodes( node, ValueMeta.XML_META_TAG );
    for ( int i = 0; i < nrValues; i++ ) {
      ValueMeta valueMetaSource = new ValueMeta( XMLHandler.getSubNodeByNr( node, ValueMeta.XML_META_TAG, i ) );
      ValueMetaInterface valueMeta = ValueMetaFactory.createValueMeta( valueMetaSource.getName(), valueMetaSource.getType(),
        valueMetaSource.getLength(), valueMetaSource.getPrecision() );
      ValueMetaFactory.cloneInfo( valueMetaSource, valueMeta );
      addValueMeta( valueMeta );
    }
  }

  /**
   * @param rowData the row of data to serialize as XML
   * @return an XML representation of the row data
   * @throws IOException Thrown in case there is an (Base64/GZip) encoding problem
   */
  @Override
  public String getDataXML( Object[] rowData ) throws IOException {
    StringBuilder xml = new StringBuilder();

    xml.append( "<" ).append( XML_DATA_TAG ).append( ">" );

    lock.readLock().lock();
    try {
      for ( int i = 0; i < size(); i++ ) {
        xml.append( getValueMeta( i ).getDataXML( rowData[ i ] ) );
      }
    } finally {
      lock.readLock().unlock();
    }

    xml.append( "</" ).append( XML_DATA_TAG ).append( ">" );

    return xml.toString();
  }

  /**
   * Convert an XML node into binary data using the row metadata supplied.
   *
   * @param node The data row node
   * @return a row of data, converted from XML
   * @throws IOException Thrown in case there is an (Base64/GZip) decoding problem
   */
  @Override
  public Object[] getRow( Node node ) throws KettleException {
    lock.readLock().lock();
    try {
      Object[] rowData = RowDataUtil.allocateRowData( size() );

      for ( int i = 0; i < size(); i++ ) {
        Node valueDataNode = XMLHandler.getSubNodeByNr( node, ValueMeta.XML_DATA_TAG, i );
        rowData[ i ] = getValueMeta( i ).getValue( valueDataNode );
      }
      return rowData;
    } finally {
      lock.readLock().unlock();
    }
  }

  @VisibleForTesting
  static class RowMetaCache {
    @VisibleForTesting
    final Map<String, Integer> mapping;

    RowMetaCache() {
      this( new ConcurrentHashMap<String, Integer>() );
    }

    /**
     * Copy constructor for clone
     *
     * @param rowMetaCache
     */
    RowMetaCache( RowMetaCache rowMetaCache ) {
      this( new ConcurrentHashMap<>( rowMetaCache.mapping ) );
    }

    RowMetaCache( Map<String, Integer> mapping ) {
      this.mapping = mapping;
    }

    void invalidate() {
      mapping.clear();
    }

    void storeMapping( String name, int index ) {
      if ( Utils.isEmpty( name ) ) {
        return;
      }
      mapping.put( name.toLowerCase(), index );
    }

    void replaceMapping( String old, String current, int index ) {
      removeMapping( old );
      storeMapping( current, index );
    }

    void removeMapping( String toRemove ) {
      if ( !Utils.isEmpty( toRemove ) ) {
        mapping.remove( toRemove.toLowerCase() );
      }
    }

    void updateFrom( int idx, ValueMetaInterface[] metas ) {
      for ( int i = idx; i < metas.length; i++ ) {
        storeMapping( metas[ i ].getName(), i );
      }
    }

    Integer findAndCompare( String name, ValueMetaInterface[] metas ) {
      if ( Utils.isEmpty( name ) ) {
        return null;
      }

      name = name.toLowerCase();
      Integer index = mapping.get( name );
      if ( index != null ) {
        if ( index < 0 || index >= metas.length || !name.equalsIgnoreCase( metas[ index ].getName() ) ) {
          mapping.remove( name );
          index = null;
        }
      }
      return index;
    }

  }
}

