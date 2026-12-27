/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2001-2005 Julian Hyde
 * Copyright (C) 2005-2020 Hitachi Vantara and others
 * All Rights Reserved.
 *
 * For more information please visit the Project: Hitachi Vantara - Mondrian
 *
 * ---- All changes after Fork in 2023 ------------------------
 *
 * Project: Eclipse daanse
 *
 * Copyright (c) 2023 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors after Fork in 2023:
 *   SmartCity Jena - initial
 *   Stefan Bischof (bipolis.org) - initial
 */

package org.eclipse.daanse.rolap.common.connection;

import java.io.PrintWriter;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicLong;


import org.eclipse.daanse.mdx.model.api.expression.MdxExpression;
import org.eclipse.daanse.mdx.parser.api.MdxParser;
import org.eclipse.daanse.olap.api.Command;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.access.Role;
import org.eclipse.daanse.olap.api.cache.CacheControl;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.execution.Execution;
import org.eclipse.daanse.olap.api.execution.ExecutionContext;
import org.eclipse.daanse.olap.api.execution.Statement;
import org.eclipse.daanse.olap.api.query.component.Expression;
import org.eclipse.daanse.olap.api.query.component.Query;
import org.eclipse.daanse.olap.api.query.component.QueryAxis;
import org.eclipse.daanse.olap.api.query.component.QueryComponent;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.api.result.Scenario;
import org.eclipse.daanse.olap.common.ExecuteDurationUtil;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.connection.ConnectionBase;
import org.eclipse.daanse.olap.core.AbstractBasicContext;
import org.eclipse.daanse.olap.exceptions.FailedToParseQueryException;
import org.eclipse.daanse.olap.exceptions.QueryCanceledException;
import org.eclipse.daanse.olap.exceptions.QueryTimeoutException;
import org.eclipse.daanse.olap.exceptions.ResourceLimitExceededException;
import org.eclipse.daanse.olap.exceptions.ResultLimitExceededException;
import org.eclipse.daanse.olap.execution.ExecutionImpl;
import org.eclipse.daanse.olap.execution.StatementImpl;
import org.eclipse.daanse.olap.query.component.QueryImpl;
import org.eclipse.daanse.olap.query.component.TransactionCommandImpl;
import org.eclipse.daanse.rolap.api.RolapContext;
import org.eclipse.daanse.rolap.common.RolapUtil;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.catalog.RolapCatalogCache;
import org.eclipse.daanse.rolap.common.catalog.SqlCatalog;
import org.eclipse.daanse.rolap.common.result.RolapResult;
import org.eclipse.daanse.olap.execution.InternalStatement;
import org.eclipse.daanse.olap.execution.ReentrantInternalStatement;
import org.eclipse.daanse.olap.result.NonEmptyResult;
import org.eclipse.daanse.rolap.common.writeback.ScenarioImpl;
import org.eclipse.daanse.olap.util.FauxMemoryMonitor;
import org.eclipse.daanse.olap.util.MemoryMonitor;
import org.eclipse.daanse.olap.util.NotificationMemoryMonitor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.eclipse.daanse.olap.runtime.MemberBudget;

public abstract class AbstractRolapConnection extends ConnectionBase {
  private static final Logger LOGGER =
    LoggerFactory.getLogger( AbstractRolapConnection.class );
  private static final AtomicLong ID_GENERATOR = new AtomicLong();


  protected final ConnectionProps connectionProps;

  private RolapContext context = null;
  protected final SqlCatalog catalog;
  private CatalogReader schemaReader;
  private Role role;
  private Locale locale = Locale.getDefault();   private Scenario scenario;
  private boolean closed = false;
  private final long id;
  private final Statement internalStatement;


  /**
   * Creates a RolapConnection.
   *
   * Only RolapCatalogCache calls this with
   * schema != null (to create a schema's internal connection).
   * Other uses retrieve a schema from the cache based upon
   * the Catalog property.
   *
   * @param context      context
   *
   * @param connectionProps  ConnectionProps
   *
   */
    protected AbstractRolapConnection(RolapContext context, SqlCatalog catalog, ConnectionProps connectionProps) {
        this.context = context;
        this.id = ID_GENERATOR.getAndIncrement();

        assert connectionProps != null;

        this.connectionProps = connectionProps;

        // Register this connection before we register its internal statement.
        context.addConnection( this );
        if ( catalog == null ) {
            Statement bootstrapStatement = createInternalStatement( false, this);
            final ExecutionImpl execution = new ExecutionImpl( bootstrapStatement, ExecuteDurationUtil.executeDurationValue(context) );

            catalog = ExecutionContext.where(execution.asContext(), () -> {
                // TODO: switch from schemareader to catalogreader;
                return ((RolapCatalogCache) context.getCatalogCache()).getOrCreateCatalog(connectionProps);
            });
            bootstrapStatement.close();
            this.internalStatement = catalog.getInternalConnection().getInternalStatement();
        } else {
            this.internalStatement = createInternalStatement( true,this);
        }
        this.catalog = catalog;
        // Set the locale.
        this.locale = connectionProps.locale();
    }
 
   /**
   * Returns the identifier of this connection. Unique within the lifetime of
   * this JVM.
   *
   * @return Identifier of this connection
   */
	@Override
  public long getId() {
    return id;
  }

  @Override
protected Logger getLogger() {
    return LOGGER;
  }


  @Override
public void close() {
    if ( !closed ) {
      closed = true;
      closeStatements();
      ( (AbstractBasicContext<?>) context ).getAggregationManager().removeSegmentCacheManager( this );
      context.removeConnection( this );
    }
    if ( internalStatement != null ) {
      internalStatement.close();
    }
  }

  @Override
public Catalog getCatalog() {
    return catalog.catalog();
  }

  /** The pool entry this connection reads: the element tree and the family's bindings. */
  public SqlCatalog sqlCatalog() {
    return catalog;
  }

@Override
public Locale getLocale() {
    return locale;
  }

  @Override
public CatalogReader getCatalogReader() {
    return schemaReader;
  }

  @Override
public CacheControl getCacheControl( PrintWriter pw ) {
	  AbstractBasicContext abc = (AbstractBasicContext) context;
    return abc.getAggregationManager().getCacheControl( this, pw );
  }

  /**
   * Executes a Query.
   *
   * @param query Query parse tree
   * @throws ResourceLimitExceededException if some resource limit specified
   *                                        in the property file was exceeded
   * @throws QueryCanceledException         if query was canceled during execution
   * @throws QueryTimeoutException          if query exceeded timeout specified in
   *                                        the property file
   * @deprecated Use {@link #execute(ExecutionImpl)}.
   */
  @Deprecated
@Override
public Result execute( Query query ) {
    final Statement statement = query.getStatement();
    ExecutionImpl execution = new ExecutionImpl( statement, ExecuteDurationUtil.budgetOf( statement ) );
    return execute( execution );
  }

  /**
   * Executes a statement.
   *
   * @param execution Execution context (includes statement, query)
   * @throws ResourceLimitExceededException if some resource limit specified
   *                                        in the property file was exceeded
   * @throws QueryCanceledException         if query was canceled during execution
   * @throws QueryTimeoutException          if query exceeded timeout specified in
   *                                        the property file
   */
  @Override
  public Result execute( final Execution execution ) {
    return
      context.getResultShepherd()
        .shepherdExecution(
          execution,
          new Callable<>() {
            @Override
			public Result call() throws Exception {
              return executeInternal( execution );
            }
          } );
  }

  private Result executeInternal( final Execution execution ) {
    final Statement statement = execution.getDaanseStatement();
    // an execution still running from an earlier execute is let go, not ended: it runs on and ends at its own end.
    // Ended here, its segment loads were swept and their SQL cancelled under the
    // displaced query ("Failed to load segment... INTERRUPT")
    synchronized ( statement ) {
      final Execution previousExecution =
        statement.getCurrentExecution();
      if ( previousExecution != null ) {
        statement.displace( previousExecution );
      }
    }
    final Query query = statement.getQuery();
    final MemoryMonitor.Listener listener = new MemoryMonitor.Listener() {
      @Override
	public void memoryUsageNotification( long used, long max ) {
        execution.setOutOfMemory(
          new StringBuilder("OutOfMemory used=")
              .append(used)
              .append(", max=")
              .append(max)
              .append(" for query: ")
              .append(query.toString())
              .toString()
            // connection string can contain user name and password
            //+ " for connection: "
            //+ getConnectString()
        );
      }
    };

	MemoryMonitor mm = context.getConfig().memoryMonitor() ? new NotificationMemoryMonitor() : new FauxMemoryMonitor();

    final long currId = execution.getId();
    try {
      mm.addListener( listener, context.getConfig().memoryMonitorThreshold() );
      // Check to see if we must punt
      execution.checkCancelOrTimeout();

      if ( LOGGER.isDebugEnabled() ) {
        LOGGER.debug( Util.unparse( query ) );
      }

      if ( RolapUtil.MDX_LOGGER.isDebugEnabled() ) {
        RolapUtil.MDX_LOGGER.debug( new StringBuilder().append(currId)
            .append(": ").append(Util.unparse( query )).toString() );
      }

      Result result = ExecutionContext.where(execution.asContext(), () -> {
        statement.start( execution );
        Star.of( query.getCube() ).clearWorkingStores();
        RolapResult  rolapResult = new RolapResult( execution, true );
        Result res = rolapResult;
        int i = 0;
        for ( QueryAxis axis : query.getAxes() ) {
          if ( axis.isNonEmpty() ) {
              res = new NonEmptyResult( res, execution, i );
          }
          ++i;
        }
        Star.of( query.getCube() ).clearWorkingStores();
        return res;
      });
      statement.end( execution );
      return result;
    } catch ( ResultLimitExceededException e ) {
      // query has been punted
      throw e;
    } catch ( Exception e ) {
      try {
        if ( !execution.isCancelOrTimeout() ) {
          // an execution that ends with an exception ends as ERROR, not DONE, as in the provider
          if ( execution instanceof ExecutionImpl running ) {
            running.fail();
          }
          statement.end( execution );
        }
      } catch ( Exception e1 ) {
        // We can safely ignore that cleanup exception.
        // If an error is encountered here, it means that
        // one was already encountered at statement.start()
        // above and the exception we will throw after the
        // cleanup is the same as the original one.
      }
      String queryString;
      try {
        queryString = Util.unparse( query );
      } catch ( Exception e1 ) {
        queryString = "?";
      }
      throw Util.newError(
        e,
        new StringBuilder("Error while executing query [").append(queryString).append("]").toString() );
    } finally {
      mm.removeListener( listener );
      // a cube that keeps no members reads them again in the next query (CubeCachePolicies)
      sqlCatalog().forgetMembersNotKept( query );
      // the members the catalog's loaders may hold are bounded when a query has ended
      MemberBudget.enforceAfter( query );
      if ( RolapUtil.MDX_LOGGER.isDebugEnabled() ) {
        final Duration elapsed = execution.getElapsedMillis();
        RolapUtil.MDX_LOGGER.debug(
          new StringBuilder().append(currId).append(": exec: ").append(elapsed.toMillis()).append(" ms").toString() );
      }
    }
  }

  @Override
public void setRole( Role role ) {
    assert role != null;

    this.role = role;
    this.schemaReader = catalog.reader( context, role );
  }

  @Override
public Role getRole() {
    Util.assertPostcondition( role != null, "role != null" );

    return role;
  }

  public void setScenario( Scenario scenario ) {
    this.scenario = scenario;
  }

  @Override
  public Scenario getScenario() {
    return scenario;
  }


  @Override
public QueryComponent parseStatement(String query ) {
    Statement statement = createInternalStatement( false ,this);
    final ExecutionImpl execution = new ExecutionImpl( statement, ExecuteDurationUtil.executeDurationValue(statement.getConnection().getContext()) );

    return ExecutionContext.where(execution.asContext(), () -> {
      QueryComponent queryPart;
        //TODO migrate to parser
        if ("BEGIN TRANSACTION".equalsIgnoreCase(query)) {
            queryPart = new TransactionCommandImpl(Command.BEGIN);
        } else if ("COMMIT TRANSACTION".equalsIgnoreCase(query)) {
            queryPart = new TransactionCommandImpl(Command.COMMIT);
        } else if ("ROLLBACK TRANSACTION".equalsIgnoreCase(query)) {
            queryPart = new TransactionCommandImpl(Command.ROLLBACK);
        } else{
            queryPart =
                parseStatement(statement, query, context.getFunctionService(), false);
        }
      if ( queryPart instanceof QueryImpl q) {
          q.setOwnStatement( true );
      } else {
        if ( statement != null ) {
          statement.close();
        }
      }
      return queryPart;
    });
  }

  @Override
public Expression parseExpression( String expr ) {
    if ( getLogger().isDebugEnabled() ) {
        String msg  = Util.NL + expr;
        getLogger().debug(msg);
    }
    try {
      MdxParser mdxParser = context.getMdxParserProvider().newParser(expr, context.getFunctionService().getPropertyWords());
      MdxExpression expression = mdxParser.parseExpression();
      return getExpressionProvider().createExpression(expression);
    } catch ( Throwable exception ) {
      throw new FailedToParseQueryException( expr, exception );
    }
  }

  @Override
public Statement getInternalStatement() {
    if ( internalStatement == null ) {
      return catalog.getInternalConnection().getInternalStatement();
    } else {
      return internalStatement;
    }
  }

  protected Statement createInternalStatement( boolean reentrant, Connection connection ) {
    final Statement statement =
      reentrant
        ? new ReentrantInternalStatement(connection)
        : new InternalStatement(connection);
    context.addStatement( statement );
    return statement;
  }

  @Override
public Context<?> getContext() {
      return context;
    }

  /**
   * Helper method to allow olap4j wrappers to implement
   * org.olap4j.OlapConnection#createScenario().
   * <p>
   * The scenario is not registered with the catalog. Registering adds a
   * calculated member to the shared catalog's cubes with no way to remove it
   * again, and this runs on nearly every request - a catalog that did declare a
   * "Scenario" hierarchy would accumulate one member per request forever. A
   * caller that wants the {@code [Scenario]} member mechanism registers
   * deliberately; see {@link ScenarioImpl#register}.
   *
   * @return new Scenario
   */
  public Scenario createScenario() {
    return new ScenarioImpl();
  }

  //TODO: Extract a statement between connection and Resuolt without the query
  @Override
  public Statement createStatement() {
    StatementImpl statement = new StatementImpl(this);
    // registered with the context as Mondrian registers every statement it hands out: the context announces its start,
    // its close the end, and the connection's close closes it, so a client's statement -- every one XMLA runs -- has a
    // start event and its executions a statement above them
    context.addStatement( statement );
    return statement;
  }
}
