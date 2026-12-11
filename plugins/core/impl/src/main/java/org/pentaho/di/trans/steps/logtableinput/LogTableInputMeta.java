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

package org.pentaho.di.trans.steps.logtableinput;

import java.util.List;

import org.pentaho.di.core.CheckResult;
import org.pentaho.di.core.CheckResultInterface;
import org.pentaho.di.core.annotations.Step;
import org.pentaho.di.core.bowl.Bowl;
import org.pentaho.di.core.database.DatabaseMeta;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.exception.KettleStepException;
import org.pentaho.di.core.exception.KettleXMLException;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaFactory;
import org.pentaho.di.core.util.Utils;
import org.pentaho.di.core.variables.VariableSpace;
import org.pentaho.di.core.xml.XMLHandler;
import org.pentaho.di.core.Const;
import org.pentaho.di.i18n.BaseMessages;
import org.pentaho.di.repository.ObjectId;
import org.pentaho.di.repository.Repository;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.step.BaseStepMeta;
import org.pentaho.di.trans.step.StepDataInterface;
import org.pentaho.di.trans.step.StepInterface;
import org.pentaho.di.trans.step.StepMeta;
import org.pentaho.di.trans.step.StepMetaInterface;
import org.pentaho.metastore.api.IMetaStore;
import org.w3c.dom.Node;

/**
 * Reads rows from a table (typically a PDI log table) whose connection, schema and table name, object type and
 * "last run date" filter all come from fields of the incoming rows, so one step can read many tables.
 * The selected columns are configured as a grid (source column, optional alternate source column, output name,
 * type). Rows are streamed: nothing is buffered. The output is the input row plus the configured fields.
 */
@Step( id = "LogTableInput", i18nPackageName = "org.pentaho.di.trans.steps.logtableinput",
  name = "LogTableInput.Name", description = "LogTableInput.Description",
  categoryDescription = "i18n:org.pentaho.di.trans.step:BaseStep.Category.Input" )
public class LogTableInputMeta extends BaseStepMeta implements StepMetaInterface {
  private static Class<?> PKG = LogTableInputMeta.class; // for i18n purposes, needed by Translator2!!

  public static final String DEFAULT_PRIMARY_OBJECT_TYPE = "transformation";

  private String connectionField;
  private String schemaField;
  private String tableField;
  private String objectTypeField;
  private String lastRunDateField;
  private String filterColumn;
  private String primaryObjectType;
  private boolean skipRowsWithErrors;
  private String[] sourceColumns = new String[0];
  private String[] alternateColumns = new String[0];
  private String[] fieldNames = new String[0];
  private String[] fieldTypes = new String[0];

  public LogTableInputMeta() {
    super();
  }

  @Override
  public void loadXML( Node stepnode, List<DatabaseMeta> databases, IMetaStore metaStore )
    throws KettleXMLException {
    connectionField = XMLHandler.getTagValue( stepnode, "connection_field" );
    schemaField = XMLHandler.getTagValue( stepnode, "schema_field" );
    tableField = XMLHandler.getTagValue( stepnode, "table_field" );
    objectTypeField = XMLHandler.getTagValue( stepnode, "object_type_field" );
    lastRunDateField = XMLHandler.getTagValue( stepnode, "last_run_date_field" );
    filterColumn = XMLHandler.getTagValue( stepnode, "filter_column" );
    primaryObjectType = XMLHandler.getTagValue( stepnode, "primary_object_type" );
    skipRowsWithErrors = "Y".equalsIgnoreCase( XMLHandler.getTagValue( stepnode, "skip_rows_with_errors" ) );
    Node fields = XMLHandler.getSubNode( stepnode, "fields" );
    int n = XMLHandler.countNodes( fields, "field" );
    allocate( n );
    for ( int i = 0; i < n; i++ ) {
      Node f = XMLHandler.getSubNodeByNr( fields, "field", i );
      sourceColumns[i] = Const.NVL( XMLHandler.getTagValue( f, "column" ), "" );
      alternateColumns[i] = Const.NVL( XMLHandler.getTagValue( f, "alternate_column" ), "" );
      fieldNames[i] = Const.NVL( XMLHandler.getTagValue( f, "name" ), "" );
      fieldTypes[i] = Const.NVL( XMLHandler.getTagValue( f, "type" ), "String" );
    }
  }

  private void allocate( int n ) {
    sourceColumns = new String[n];
    alternateColumns = new String[n];
    fieldNames = new String[n];
    fieldTypes = new String[n];
  }

  @Override
  public String getXML() {
    StringBuilder retval = new StringBuilder( 300 );
    retval.append( "    " ).append( XMLHandler.addTagValue( "connection_field", connectionField ) );
    retval.append( "    " ).append( XMLHandler.addTagValue( "schema_field", schemaField ) );
    retval.append( "    " ).append( XMLHandler.addTagValue( "table_field", tableField ) );
    retval.append( "    " ).append( XMLHandler.addTagValue( "object_type_field", objectTypeField ) );
    retval.append( "    " ).append( XMLHandler.addTagValue( "last_run_date_field", lastRunDateField ) );
    retval.append( "    " ).append( XMLHandler.addTagValue( "filter_column", filterColumn ) );
    retval.append( "    " ).append( XMLHandler.addTagValue( "primary_object_type", primaryObjectType ) );
    retval.append( "    " ).append( XMLHandler.addTagValue( "skip_rows_with_errors", skipRowsWithErrors ) );
    retval.append( "    <fields>" ).append( Const.CR );
    for ( int i = 0; i < fieldNames.length; i++ ) {
      retval.append( "      <field>" ).append( Const.CR );
      retval.append( "        " ).append( XMLHandler.addTagValue( "column", sourceColumns[i] ) );
      retval.append( "        " ).append( XMLHandler.addTagValue( "alternate_column", alternateColumns[i] ) );
      retval.append( "        " ).append( XMLHandler.addTagValue( "name", fieldNames[i] ) );
      retval.append( "        " ).append( XMLHandler.addTagValue( "type", fieldTypes[i] ) );
      retval.append( "      </field>" ).append( Const.CR );
    }
    retval.append( "    </fields>" ).append( Const.CR );
    return retval.toString();
  }

  @Override
  public void readRep( Repository rep, IMetaStore metaStore, ObjectId idStep, List<DatabaseMeta> databases )
    throws KettleException {
    connectionField = rep.getStepAttributeString( idStep, "connection_field" );
    schemaField = rep.getStepAttributeString( idStep, "schema_field" );
    tableField = rep.getStepAttributeString( idStep, "table_field" );
    objectTypeField = rep.getStepAttributeString( idStep, "object_type_field" );
    lastRunDateField = rep.getStepAttributeString( idStep, "last_run_date_field" );
    filterColumn = rep.getStepAttributeString( idStep, "filter_column" );
    primaryObjectType = rep.getStepAttributeString( idStep, "primary_object_type" );
    skipRowsWithErrors = rep.getStepAttributeBoolean( idStep, "skip_rows_with_errors" );
    int n = rep.countNrStepAttributes( idStep, "field_name" );
    allocate( n );
    for ( int i = 0; i < n; i++ ) {
      sourceColumns[i] = Const.NVL( rep.getStepAttributeString( idStep, i, "field_column" ), "" );
      alternateColumns[i] = Const.NVL( rep.getStepAttributeString( idStep, i, "field_alternate_column" ), "" );
      fieldNames[i] = Const.NVL( rep.getStepAttributeString( idStep, i, "field_name" ), "" );
      fieldTypes[i] = Const.NVL( rep.getStepAttributeString( idStep, i, "field_type" ), "String" );
    }
  }

  @Override
  public void saveRep( Repository rep, IMetaStore metaStore, ObjectId idTransformation, ObjectId idStep )
    throws KettleException {
    rep.saveStepAttribute( idTransformation, idStep, "connection_field", connectionField );
    rep.saveStepAttribute( idTransformation, idStep, "schema_field", schemaField );
    rep.saveStepAttribute( idTransformation, idStep, "table_field", tableField );
    rep.saveStepAttribute( idTransformation, idStep, "object_type_field", objectTypeField );
    rep.saveStepAttribute( idTransformation, idStep, "last_run_date_field", lastRunDateField );
    rep.saveStepAttribute( idTransformation, idStep, "filter_column", filterColumn );
    rep.saveStepAttribute( idTransformation, idStep, "primary_object_type", primaryObjectType );
    rep.saveStepAttribute( idTransformation, idStep, "skip_rows_with_errors", skipRowsWithErrors );
    for ( int i = 0; i < fieldNames.length; i++ ) {
      rep.saveStepAttribute( idTransformation, idStep, i, "field_column", sourceColumns[i] );
      rep.saveStepAttribute( idTransformation, idStep, i, "field_alternate_column", alternateColumns[i] );
      rep.saveStepAttribute( idTransformation, idStep, i, "field_name", fieldNames[i] );
      rep.saveStepAttribute( idTransformation, idStep, i, "field_type", fieldTypes[i] );
    }
  }

  @Override
  public void setDefault() {
    connectionField = null;
    schemaField = null;
    tableField = null;
    objectTypeField = null;
    lastRunDateField = null;
    filterColumn = null;
    primaryObjectType = DEFAULT_PRIMARY_OBJECT_TYPE;
    skipRowsWithErrors = false;
    allocate( 0 );
  }

  @Override
  public void getFields( Bowl bowl, RowMetaInterface inputRowMeta, String name, RowMetaInterface[] info,
    StepMeta nextStep, VariableSpace space, Repository repository, IMetaStore metaStore )
    throws KettleStepException {
    for ( int i = 0; i < fieldNames.length; i++ ) {
      if ( !isActive( i ) ) {
        continue;
      }
      ValueMetaInterface v;
      try {
        v = ValueMetaFactory.createValueMeta( fieldNames[i], ValueMetaFactory.getIdForValueMeta( fieldTypes[i] ) );
      } catch ( Exception e ) {
        throw new KettleStepException( e );
      }
      v.setOrigin( name );
      inputRowMeta.addValueMeta( v );
    }
  }

  /** A grid row contributes a column only if it has both a source column and an output name. */
  public boolean isActive( int i ) {
    return !Utils.isEmpty( fieldNames[i] ) && !Utils.isEmpty( sourceColumns[i] );
  }

  @Override
  public void check( List<CheckResultInterface> remarks, TransMeta transMeta, StepMeta stepMeta,
    RowMetaInterface prev, String[] input, String[] output, RowMetaInterface info, VariableSpace space,
    Repository repository, IMetaStore metaStore ) {
    if ( prev == null || prev.size() == 0 ) {
      remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_ERROR,
        BaseMessages.getString( PKG, "LogTableInputMeta.CheckResult.NoInputField" ), stepMeta ) );
      return;
    }
    checkField( remarks, stepMeta, prev, connectionField, "Connection", true );
    checkField( remarks, stepMeta, prev, tableField, "Table", true );
    checkField( remarks, stepMeta, prev, objectTypeField, "ObjectType", false );
    checkField( remarks, stepMeta, prev, schemaField, "Schema", false );
    checkField( remarks, stepMeta, prev, lastRunDateField, "LastRunDate", false );
    boolean anyActive = false;
    for ( int i = 0; i < fieldNames.length; i++ ) {
      anyActive |= isActive( i );
    }
    if ( !anyActive ) {
      remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_ERROR,
        BaseMessages.getString( PKG, "LogTableInputMeta.CheckResult.NoColumns" ), stepMeta ) );
    }
    if ( !Utils.isEmpty( lastRunDateField ) && Utils.isEmpty( filterColumn ) ) {
      remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_ERROR,
        BaseMessages.getString( PKG, "LogTableInputMeta.CheckResult.NoFilterColumn" ), stepMeta ) );
    }
  }

  private void checkField( List<CheckResultInterface> remarks, StepMeta stepMeta, RowMetaInterface prev,
    String field, String key, boolean required ) {
    if ( Utils.isEmpty( field ) ) {
      if ( required ) {
        remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_ERROR,
          BaseMessages.getString( PKG, "LogTableInputMeta.CheckResult." + key + "FieldMissing" ), stepMeta ) );
      }
    } else if ( prev.searchValueMeta( field ) == null ) {
      remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_ERROR,
        BaseMessages.getString( PKG, "LogTableInputMeta.CheckResult.FieldNotFound", field ), stepMeta ) );
    } else {
      remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_OK,
        BaseMessages.getString( PKG, "LogTableInputMeta.CheckResult.FieldFound", field ), stepMeta ) );
    }
  }

  @Override
  public StepInterface getStep( StepMeta stepMeta, StepDataInterface stepDataInterface, int cnr,
    TransMeta transMeta, Trans trans ) {
    return new LogTableInput( stepMeta, stepDataInterface, cnr, transMeta, trans );
  }

  @Override
  public StepDataInterface getStepData() {
    return new LogTableInputData();
  }

  @Override
  public boolean supportsErrorHandling() {
    return true;
  }

  public String getConnectionField() {
    return connectionField;
  }

  public void setConnectionField( String connectionField ) {
    this.connectionField = connectionField;
  }

  public String getSchemaField() {
    return schemaField;
  }

  public void setSchemaField( String schemaField ) {
    this.schemaField = schemaField;
  }

  public String getTableField() {
    return tableField;
  }

  public void setTableField( String tableField ) {
    this.tableField = tableField;
  }

  public String getObjectTypeField() {
    return objectTypeField;
  }

  public void setObjectTypeField( String objectTypeField ) {
    this.objectTypeField = objectTypeField;
  }

  public String getLastRunDateField() {
    return lastRunDateField;
  }

  public void setLastRunDateField( String lastRunDateField ) {
    this.lastRunDateField = lastRunDateField;
  }

  public String getFilterColumn() {
    return filterColumn;
  }

  public void setFilterColumn( String filterColumn ) {
    this.filterColumn = filterColumn;
  }

  public String getPrimaryObjectType() {
    return primaryObjectType;
  }

  public void setPrimaryObjectType( String primaryObjectType ) {
    this.primaryObjectType = primaryObjectType;
  }

  public boolean isSkipRowsWithErrors() {
    return skipRowsWithErrors;
  }

  public void setSkipRowsWithErrors( boolean skipRowsWithErrors ) {
    this.skipRowsWithErrors = skipRowsWithErrors;
  }

  public String[] getSourceColumns() {
    return sourceColumns;
  }

  public void setSourceColumns( String[] sourceColumns ) {
    this.sourceColumns = sourceColumns;
  }

  public String[] getAlternateColumns() {
    return alternateColumns;
  }

  public void setAlternateColumns( String[] alternateColumns ) {
    this.alternateColumns = alternateColumns;
  }

  public String[] getFieldNames() {
    return fieldNames;
  }

  public void setFieldNames( String[] fieldNames ) {
    this.fieldNames = fieldNames;
  }

  public String[] getFieldTypes() {
    return fieldTypes;
  }

  public void setFieldTypes( String[] fieldTypes ) {
    this.fieldTypes = fieldTypes;
  }
}
