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

package org.pentaho.di.ui.trans.steps.logtableinput;

import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CCombo;
import org.eclipse.swt.events.ModifyEvent;
import org.eclipse.swt.events.ModifyListener;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.events.ShellAdapter;
import org.eclipse.swt.events.ShellEvent;
import org.eclipse.swt.layout.FormAttachment;
import org.eclipse.swt.layout.FormData;
import org.eclipse.swt.layout.FormLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.annotations.PluginDialog;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.util.Utils;
import org.pentaho.di.i18n.BaseMessages;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.step.BaseStepMeta;
import org.pentaho.di.trans.step.StepDialogInterface;
import org.pentaho.di.core.row.value.ValueMetaFactory;
import org.pentaho.di.trans.steps.logtableinput.LogTableDefaults;
import org.pentaho.di.trans.steps.logtableinput.LogTableInputMeta;
import org.pentaho.di.ui.core.widget.ColumnInfo;
import org.pentaho.di.ui.core.widget.TableView;
import org.eclipse.swt.widgets.TableItem;
import org.pentaho.di.ui.core.dialog.ErrorDialog;
import org.pentaho.di.ui.trans.step.BaseStepDialog;

@PluginDialog( id = "LogTableInput", image = "LTI.svg", pluginType = PluginDialog.PluginType.STEP,
  documentationUrl = "" )
public class LogTableInputDialog extends BaseStepDialog implements StepDialogInterface {
  private static Class<?> PKG = LogTableInputDialog.class; // for i18n purposes, needed by Translator2!!

  private static final String[] LABEL_KEYS = { "Connection", "Schema", "Table", "ObjectType", "LastRunDate" };

  private final LogTableInputMeta input;
  private TableView wGrid;
  private Text wFilterColumn;
  private Text wPrimaryType;
  private Button wSkipErrors;
  private CCombo wDefaults;
  private final CCombo[] wFields = new CCombo[LABEL_KEYS.length];

  public LogTableInputDialog( Shell parent, Object in, TransMeta transMeta, String sname ) {
    super( parent, (BaseStepMeta) in, transMeta, sname );
    input = (LogTableInputMeta) in;
  }

  @Override
  public String open() {
    Shell parent = getParent();
    Display display = parent.getDisplay();

    shell = new Shell( parent, SWT.DIALOG_TRIM | SWT.RESIZE | SWT.MAX | SWT.MIN );
    props.setLook( shell );
    setShellImage( shell, input );

    ModifyListener lsMod = new ModifyListener() {
      public void modifyText( ModifyEvent e ) {
        input.setChanged();
      }
    };
    changed = input.hasChanged();

    FormLayout formLayout = new FormLayout();
    formLayout.marginWidth = Const.FORM_MARGIN;
    formLayout.marginHeight = Const.FORM_MARGIN;
    shell.setLayout( formLayout );
    shell.setText( BaseMessages.getString( PKG, "LogTableInputDialog.Shell.Title" ) );

    int middle = props.getMiddlePct();
    int margin = Const.MARGIN;

    wlStepname = new Label( shell, SWT.RIGHT );
    wlStepname.setText( BaseMessages.getString( PKG, "LogTableInputDialog.Stepname.Label" ) );
    props.setLook( wlStepname );
    fdlStepname = new FormData();
    fdlStepname.left = new FormAttachment( 0, 0 );
    fdlStepname.right = new FormAttachment( middle, -margin );
    fdlStepname.top = new FormAttachment( 0, margin );
    wlStepname.setLayoutData( fdlStepname );
    wStepname = new Text( shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER );
    wStepname.setText( stepname );
    props.setLook( wStepname );
    wStepname.addModifyListener( lsMod );
    fdStepname = new FormData();
    fdStepname.left = new FormAttachment( middle, 0 );
    fdStepname.top = new FormAttachment( 0, margin );
    fdStepname.right = new FormAttachment( 100, 0 );
    wStepname.setLayoutData( fdStepname );

    Control last = wStepname;
    for ( int i = 0; i < LABEL_KEYS.length; i++ ) {
      Label label = new Label( shell, SWT.RIGHT );
      label.setText( BaseMessages.getString( PKG, "LogTableInputDialog." + LABEL_KEYS[i] + ".Label" ) );
      props.setLook( label );
      FormData fdl = new FormData();
      fdl.left = new FormAttachment( 0, 0 );
      fdl.right = new FormAttachment( middle, -margin );
      fdl.top = new FormAttachment( last, margin );
      label.setLayoutData( fdl );

      CCombo combo = new CCombo( shell, SWT.BORDER );
      combo.setToolTipText( BaseMessages.getString( PKG, "LogTableInputDialog." + LABEL_KEYS[i] + ".Tooltip" ) );
      props.setLook( combo );
      combo.addModifyListener( lsMod );
      FormData fd = new FormData();
      fd.left = new FormAttachment( middle, 0 );
      fd.top = new FormAttachment( last, margin );
      fd.right = new FormAttachment( 100, 0 );
      combo.setLayoutData( fd );
      wFields[i] = combo;
      last = combo;
    }
    loadInputFields();

    wPrimaryType = addText( "PrimaryType", lsMod, middle, margin, last );
    wFilterColumn = addText( "FilterColumn", lsMod, middle, margin, wPrimaryType );

    wSkipErrors = new Button( shell, SWT.CHECK );
    wSkipErrors.setText( BaseMessages.getString( PKG, "LogTableInputDialog.SkipErrors.Label" ) );
    wSkipErrors.setToolTipText( BaseMessages.getString( PKG, "LogTableInputDialog.SkipErrors.Tooltip" ) );
    props.setLook( wSkipErrors );
    FormData fdSkip = new FormData();
    fdSkip.left = new FormAttachment( middle, 0 );
    fdSkip.top = new FormAttachment( wFilterColumn, margin );
    wSkipErrors.setLayoutData( fdSkip );
    wSkipErrors.addListener( SWT.Selection, e -> input.setChanged() );

    Label wlDefaults = new Label( shell, SWT.RIGHT );
    wlDefaults.setText( BaseMessages.getString( PKG, "LogTableInputDialog.Defaults.Label" ) );
    props.setLook( wlDefaults );
    FormData fdld = new FormData();
    fdld.left = new FormAttachment( 0, 0 );
    fdld.right = new FormAttachment( middle, -margin );
    fdld.top = new FormAttachment( wSkipErrors, margin );
    wlDefaults.setLayoutData( fdld );
    Button wGetDefaults = new Button( shell, SWT.PUSH );
    wGetDefaults.setText( BaseMessages.getString( PKG, "LogTableInputDialog.GetDefaults.Button" ) );
    FormData fdb = new FormData();
    fdb.right = new FormAttachment( 100, 0 );
    fdb.top = new FormAttachment( wSkipErrors, margin );
    wGetDefaults.setLayoutData( fdb );
    wDefaults = new CCombo( shell, SWT.BORDER | SWT.READ_ONLY );
    wDefaults.setItems( defaultNames() );
    wDefaults.select( 0 );
    props.setLook( wDefaults );
    FormData fdd = new FormData();
    fdd.left = new FormAttachment( middle, 0 );
    fdd.right = new FormAttachment( wGetDefaults, -margin );
    fdd.top = new FormAttachment( wSkipErrors, margin );
    wDefaults.setLayoutData( fdd );
    wGetDefaults.addListener( SWT.Selection, e -> applyDefaults() );

    ColumnInfo[] colinf = new ColumnInfo[] {
      new ColumnInfo( BaseMessages.getString( PKG, "LogTableInputDialog.Column.Source" ),
        ColumnInfo.COLUMN_TYPE_TEXT, false ),
      new ColumnInfo( BaseMessages.getString( PKG, "LogTableInputDialog.Column.Alternate" ),
        ColumnInfo.COLUMN_TYPE_TEXT, false ),
      new ColumnInfo( BaseMessages.getString( PKG, "LogTableInputDialog.Column.Name" ),
        ColumnInfo.COLUMN_TYPE_TEXT, false ),
      new ColumnInfo( BaseMessages.getString( PKG, "LogTableInputDialog.Column.Type" ),
        ColumnInfo.COLUMN_TYPE_CCOMBO, ValueMetaFactory.getValueMetaNames() ) };
    wGrid = new TableView( transMeta, shell, SWT.BORDER | SWT.FULL_SELECTION | SWT.MULTI, colinf,
      Math.max( input.getFieldNames().length, 1 ), lsMod, props );
    FormData fdg = new FormData();
    fdg.left = new FormAttachment( 0, 0 );
    fdg.right = new FormAttachment( 100, 0 );
    fdg.top = new FormAttachment( wDefaults, margin );
    fdg.bottom = new FormAttachment( 100, -50 );
    wGrid.setLayoutData( fdg );
    last = wGrid;

    wOK = new Button( shell, SWT.PUSH );
    wOK.setText( BaseMessages.getString( PKG, "System.Button.OK" ) );
    wCancel = new Button( shell, SWT.PUSH );
    wCancel.setText( BaseMessages.getString( PKG, "System.Button.Cancel" ) );
    setButtonPositions( new Button[] { wOK, wCancel }, margin, last );

    wOK.addListener( SWT.Selection, e -> ok() );
    wCancel.addListener( SWT.Selection, e -> cancel() );
    wStepname.addSelectionListener( new SelectionAdapter() {
      public void widgetDefaultSelected( SelectionEvent e ) {
        ok();
      }
    } );
    shell.addShellListener( new ShellAdapter() {
      public void shellClosed( ShellEvent e ) {
        cancel();
      }
    } );

    setSize();
    getData();
    input.setChanged( changed );

    shell.open();
    while ( !shell.isDisposed() ) {
      if ( !display.readAndDispatch() ) {
        display.sleep();
      }
    }
    return stepname;
  }

  private Text addText( String key, ModifyListener lsMod, int middle, int margin, Control above ) {
    Label label = new Label( shell, SWT.RIGHT );
    label.setText( BaseMessages.getString( PKG, "LogTableInputDialog." + key + ".Label" ) );
    props.setLook( label );
    FormData fdl = new FormData();
    fdl.left = new FormAttachment( 0, 0 );
    fdl.right = new FormAttachment( middle, -margin );
    fdl.top = new FormAttachment( above, margin );
    label.setLayoutData( fdl );
    Text text = new Text( shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER );
    text.setToolTipText( BaseMessages.getString( PKG, "LogTableInputDialog." + key + ".Tooltip" ) );
    props.setLook( text );
    text.addModifyListener( lsMod );
    FormData fd = new FormData();
    fd.left = new FormAttachment( middle, 0 );
    fd.top = new FormAttachment( above, margin );
    fd.right = new FormAttachment( 100, 0 );
    text.setLayoutData( fd );
    return text;
  }

  private static String[] defaultNames() {
    LogTableDefaults[] values = LogTableDefaults.values();
    String[] names = new String[values.length];
    for ( int i = 0; i < values.length; i++ ) {
      names[i] = values[i].name();
    }
    return names;
  }

  private void applyDefaults() {
    LogTableInputMeta tmp = new LogTableInputMeta();
    LogTableDefaults.valueOf( wDefaults.getText() ).applyTo( tmp );
    wFilterColumn.setText( tmp.getFilterColumn() );
    loadGrid( tmp );
    input.setChanged();
  }

  private void loadGrid( LogTableInputMeta source ) {
    wGrid.clearAll( false );
    for ( int i = 0; i < source.getFieldNames().length; i++ ) {
      TableItem item = new TableItem( wGrid.table, SWT.NONE );
      item.setText( 1, Const.NVL( source.getSourceColumns()[i], "" ) );
      item.setText( 2, Const.NVL( source.getAlternateColumns()[i], "" ) );
      item.setText( 3, Const.NVL( source.getFieldNames()[i], "" ) );
      item.setText( 4, Const.NVL( source.getFieldTypes()[i], "" ) );
    }
    wGrid.removeEmptyRows();
    wGrid.setRowNums();
    wGrid.optWidth( true );
  }

  private void loadInputFields() {
    try {
      RowMetaInterface r = transMeta.getPrevStepFields( stepname );
      if ( r != null ) {
        for ( CCombo combo : wFields ) {
          combo.setItems( r.getFieldNames() );
        }
      }
    } catch ( KettleException ke ) {
      new ErrorDialog( shell, BaseMessages.getString( PKG, "LogTableInputDialog.FailedToGetFields.DialogTitle" ),
        BaseMessages.getString( PKG, "LogTableInputDialog.FailedToGetFields.DialogMessage" ), ke );
    }
  }

  public void getData() {
    wFields[0].setText( Const.NVL( input.getConnectionField(), "" ) );
    wFields[1].setText( Const.NVL( input.getSchemaField(), "" ) );
    wFields[2].setText( Const.NVL( input.getTableField(), "" ) );
    wFields[3].setText( Const.NVL( input.getObjectTypeField(), "" ) );
    wFields[4].setText( Const.NVL( input.getLastRunDateField(), "" ) );
    wPrimaryType.setText( Const.NVL( input.getPrimaryObjectType(), "" ) );
    wSkipErrors.setSelection( input.isSkipRowsWithErrors() );
    wFilterColumn.setText( Const.NVL( input.getFilterColumn(), "" ) );
    loadGrid( input );
    wStepname.selectAll();
    wStepname.setFocus();
  }

  private void cancel() {
    stepname = null;
    input.setChanged( changed );
    dispose();
  }

  private void ok() {
    if ( Utils.isEmpty( wStepname.getText() ) ) {
      return;
    }
    input.setConnectionField( wFields[0].getText() );
    input.setSchemaField( wFields[1].getText() );
    input.setTableField( wFields[2].getText() );
    input.setObjectTypeField( wFields[3].getText() );
    input.setLastRunDateField( wFields[4].getText() );
    input.setPrimaryObjectType( wPrimaryType.getText() );
    input.setSkipRowsWithErrors( wSkipErrors.getSelection() );
    input.setFilterColumn( wFilterColumn.getText() );
    int n = wGrid.nrNonEmpty();
    String[] sources = new String[n];
    String[] alternates = new String[n];
    String[] names = new String[n];
    String[] types = new String[n];
    for ( int i = 0; i < n; i++ ) {
      TableItem item = wGrid.getNonEmpty( i );
      sources[i] = item.getText( 1 );
      alternates[i] = item.getText( 2 );
      names[i] = item.getText( 3 );
      types[i] = item.getText( 4 );
    }
    input.setSourceColumns( sources );
    input.setAlternateColumns( alternates );
    input.setFieldNames( names );
    input.setFieldTypes( types );
    stepname = wStepname.getText();
    dispose();
  }
}
