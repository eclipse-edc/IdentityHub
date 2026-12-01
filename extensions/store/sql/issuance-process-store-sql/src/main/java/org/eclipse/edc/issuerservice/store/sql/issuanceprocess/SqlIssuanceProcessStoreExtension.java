/*
 *  Copyright (c) 2025 Cofinity-X
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Cofinity-X - initial API and implementation
 *
 */

package org.eclipse.edc.issuerservice.store.sql.issuanceprocess;

import org.eclipse.edc.identityhub.statemachine.IdentityHubStateMachineConfiguration;
import org.eclipse.edc.issuerservice.spi.issuance.process.store.IssuanceProcessStore;
import org.eclipse.edc.issuerservice.store.sql.issuanceprocess.schema.postgres.PostgresDialectStatements;
import org.eclipse.edc.runtime.metamodel.annotation.Configuration;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.runtime.metamodel.annotation.Provider;
import org.eclipse.edc.runtime.metamodel.annotation.Setting;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.spi.types.TypeManager;
import org.eclipse.edc.sql.QueryExecutor;
import org.eclipse.edc.sql.bootstrapper.SqlSchemaBootstrapper;
import org.eclipse.edc.transaction.datasource.spi.DataSourceRegistry;
import org.eclipse.edc.transaction.spi.TransactionContext;

import java.time.Clock;

import static org.eclipse.edc.issuerservice.store.sql.issuanceprocess.SqlIssuanceProcessStoreExtension.NAME;
import static org.eclipse.edc.sql.SqlPersistenceFeature.FEATURE_KEY;
import static org.eclipse.edc.sql.SqlPersistenceFeature.POSTGRES;

/**
 * Provides the SQL-backed {@link IssuanceProcessStore} and registers its schema with the {@link SqlSchemaBootstrapper}.
 * Falls back to the {@link PostgresDialectStatements} if no {@link IssuanceProcessStoreStatements} are provided. The
 * store leases processes in the name of the runtime ID, for the duration set by
 * {@code edc.issuer.issuance.state-machine.lease-duration-millis}. Bound to {@code edc.feature.persistence=postgres}.
 */
@Extension(value = NAME, featureKey = FEATURE_KEY, featureValue = POSTGRES)
public class SqlIssuanceProcessStoreExtension implements ServiceExtension {
    public static final String NAME = "Issuance Process SQL Store Extension";

    @Setting(description = "The datasource to be used", defaultValue = DataSourceRegistry.DEFAULT_DATASOURCE, key = "edc.sql.store.issuanceprocess.datasource")
    private String dataSourceName;

    @Inject
    private DataSourceRegistry dataSourceRegistry;
    @Inject
    private TransactionContext transactionContext;
    @Inject
    private TypeManager typemanager;
    @Inject
    private QueryExecutor queryExecutor;
    @Inject(required = false)
    private IssuanceProcessStoreStatements statements;
    @Inject
    private SqlSchemaBootstrapper sqlSchemaBootstrapper;

    // the state machine of the issuance processes leases them for as long as it may take to process a batch of them
    @Configuration(context = "edc.issuer.issuance")
    private IdentityHubStateMachineConfiguration stateMachineConfiguration;

    @Inject
    private Clock clock;


    @Override
    public void initialize(ServiceExtensionContext context) {
        sqlSchemaBootstrapper.addStatementFromResource(dataSourceName, "issuance-process-schema.sql");
    }

    @Provider
    public IssuanceProcessStore createSqlStore(ServiceExtensionContext context) {
        return new SqlIssuanceProcessStore(dataSourceRegistry, dataSourceName, transactionContext, typemanager::getMapper,
                queryExecutor, getStatementImpl(), context.getRuntimeId(), clock, stateMachineConfiguration.leaseDuration());
    }

    private IssuanceProcessStoreStatements getStatementImpl() {
        return statements != null ? statements : new PostgresDialectStatements(clock);
    }

}
