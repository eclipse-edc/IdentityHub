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

package org.eclipse.edc.identityhub.store.sql.credentialrequest.schema;

import org.eclipse.edc.identityhub.spi.credential.request.store.HolderCredentialRequestStore;
import org.eclipse.edc.identityhub.statemachine.IdentityHubStateMachineConfiguration;
import org.eclipse.edc.identityhub.store.sql.credentialrequest.schema.schema.postgres.PostgresDialectStatements;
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

import static org.eclipse.edc.sql.SqlPersistenceFeature.FEATURE_KEY;
import static org.eclipse.edc.sql.SqlPersistenceFeature.POSTGRES;

/**
 * Provides the SQL-backed {@link HolderCredentialRequestStore} and registers its schema with the
 * {@link SqlSchemaBootstrapper}. Falls back to the {@link PostgresDialectStatements} if no
 * {@link HolderCredentialRequestStoreStatements} are provided. The store leases requests in the name of the runtime ID,
 * for the duration set by {@code edc.iam.credential.request.state-machine.lease-duration-millis}. Bound to
 * {@code edc.feature.persistence=postgres}.
 */
@Extension(value = SqlHolderCredentialRequestStoreExtension.NAME, featureKey = FEATURE_KEY, featureValue = POSTGRES)
public class SqlHolderCredentialRequestStoreExtension implements ServiceExtension {
    public static final String NAME = "Holder Credential Request SQL Store Extension";

    @Setting(description = "The datasource to be used", defaultValue = DataSourceRegistry.DEFAULT_DATASOURCE, key = "edc.sql.store.credentialrequest.datasource")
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
    private HolderCredentialRequestStoreStatements statements;
    @Inject
    private SqlSchemaBootstrapper sqlSchemaBootstrapper;

    // the state machine of the credential requests leases them for as long as it may take to process a batch of them
    @Configuration(context = "edc.iam.credential.request")
    private IdentityHubStateMachineConfiguration stateMachineConfiguration;

    @Inject
    private Clock clock;


    @Override
    public void initialize(ServiceExtensionContext context) {
        sqlSchemaBootstrapper.addStatementFromResource(dataSourceName, "holder-credential-request-schema.sql");
    }

    @Provider
    public HolderCredentialRequestStore createSqlStore(ServiceExtensionContext context) {
        return new SqlHolderCredentialRequestStore(dataSourceRegistry, dataSourceName, transactionContext, typemanager::getMapper,
                queryExecutor, getStatementImpl(), context.getRuntimeId(), clock, stateMachineConfiguration.leaseDuration());
    }

    private HolderCredentialRequestStoreStatements getStatementImpl() {
        return statements != null ? statements : new PostgresDialectStatements(clock);
    }

}
