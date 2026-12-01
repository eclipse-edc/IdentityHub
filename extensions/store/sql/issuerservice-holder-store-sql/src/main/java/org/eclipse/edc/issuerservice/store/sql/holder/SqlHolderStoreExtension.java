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

package org.eclipse.edc.issuerservice.store.sql.holder;

import org.eclipse.edc.issuerservice.spi.holder.store.HolderStore;
import org.eclipse.edc.issuerservice.store.sql.holder.schema.postgres.PostgresDialectStatements;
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

import static org.eclipse.edc.issuerservice.store.sql.holder.SqlHolderStoreExtension.NAME;
import static org.eclipse.edc.sql.SqlPersistenceFeature.FEATURE_KEY;
import static org.eclipse.edc.sql.SqlPersistenceFeature.POSTGRES;

/**
 * Provides the SQL-backed {@link HolderStore} and registers its schema with the {@link SqlSchemaBootstrapper}. Falls back
 * to the {@link PostgresDialectStatements} if no {@link HolderStoreStatements} are provided. Bound to
 * {@code edc.feature.persistence=postgres}.
 */
@Extension(value = NAME, featureKey = FEATURE_KEY, featureValue = POSTGRES)
public class SqlHolderStoreExtension implements ServiceExtension {
    public static final String NAME = "IssuerService Holder SQL Store Extension";

    @Setting(description = "The datasource to be used", defaultValue = DataSourceRegistry.DEFAULT_DATASOURCE, key = "edc.sql.store.holder.datasource")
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
    private HolderStoreStatements statements;
    @Inject
    private SqlSchemaBootstrapper sqlSchemaBootstrapper;

    @Override
    public void initialize(ServiceExtensionContext context) {
        sqlSchemaBootstrapper.addStatementFromResource(dataSourceName, "holder-schema.sql");
    }

    @Provider
    public HolderStore createSqlStore() {
        return new SqlHolderStore(dataSourceRegistry, dataSourceName, transactionContext, typemanager::getMapper,
                queryExecutor, getStatementImpl());
    }

    private HolderStoreStatements getStatementImpl() {
        return statements != null ? statements : new PostgresDialectStatements();
    }

}
