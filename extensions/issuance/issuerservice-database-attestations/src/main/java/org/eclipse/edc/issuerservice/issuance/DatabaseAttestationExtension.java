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
 *       Metaform Systems Inc. - restrict database attestations to tables allowed by the operator
 *
 */

package org.eclipse.edc.issuerservice.issuance;

import org.eclipse.edc.issuerservice.issuance.database.AllowedAttestationTables;
import org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSourceFactory;
import org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSourceValidator;
import org.eclipse.edc.issuerservice.issuance.database.SqlIdentifiers;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationDefinitionValidatorRegistry;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationSourceFactoryRegistry;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.runtime.metamodel.annotation.Setting;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.spi.system.configuration.Config;
import org.eclipse.edc.spi.types.TypeManager;
import org.eclipse.edc.sql.QueryExecutor;
import org.eclipse.edc.transaction.datasource.spi.DataSourceRegistry;
import org.eclipse.edc.transaction.spi.TransactionContext;

import static org.eclipse.edc.issuerservice.issuance.DatabaseAttestationExtension.NAME;
import static org.eclipse.edc.sql.SqlPersistenceFeature.FEATURE_KEY;
import static org.eclipse.edc.sql.SqlPersistenceFeature.POSTGRES;

/**
 * Registers the {@link DatabaseAttestationSourceFactory} and the {@link DatabaseAttestationSourceValidator} for
 * attestations of type {@code database}. Bound to {@code edc.feature.persistence=postgres}.
 * <p>
 * Database attestations can only read from tables that the operator lists under {@link #CONFIG_PREFIX}. Without any
 * entry, no database attestation definition can be created.
 */
@Extension(value = NAME, featureKey = FEATURE_KEY, featureValue = POSTGRES)
public class DatabaseAttestationExtension implements ServiceExtension {

    public static final String NAME = "Database Attestations Extension";
    public static final String DATABASE_ATTESTATION_TYPE = "database";

    public static final String CONFIG_PREFIX = "edc.issuer.attestations.database";
    public static final String TABLE_ALIAS = CONFIG_PREFIX + ".<alias>.";
    public static final String DEFAULT_PARTICIPANT_COLUMN = "participant_context_id";

    @Setting(context = TABLE_ALIAS, description = "Name of the datasource that holds a table that database attestations may read from")
    public static final String DATASOURCE_SUFFIX = "datasource";

    @Setting(context = TABLE_ALIAS, description = "Name of a table that database attestations may read from, optionally qualified with a schema name")
    public static final String TABLE_SUFFIX = "table";

    @Setting(context = TABLE_ALIAS, required = false, defaultValue = DEFAULT_PARTICIPANT_COLUMN,
            description = "Column of the table that holds the ID of the participant context that owns a row. A database attestation only reads rows of its own participant context.")
    public static final String PARTICIPANT_COLUMN_SUFFIX = "participant-column";

    @Inject
    private AttestationSourceFactoryRegistry registry;
    @Inject
    private AttestationDefinitionValidatorRegistry validatorRegistry;
    @Inject
    private TransactionContext transactionContext;
    @Inject
    private QueryExecutor queryExecutor;
    @Inject
    private DataSourceRegistry dataSourceRegistry;
    @Inject
    private TypeManager typeManager;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void initialize(ServiceExtensionContext context) {
        var monitor = context.getMonitor().withPrefix("DatabaseAttestations");
        var allowedTables = readAllowedTables(context.getConfig(CONFIG_PREFIX));
        if (allowedTables.isEmpty()) {
            monitor.info("No tables configured under '%s': database attestations are disabled".formatted(CONFIG_PREFIX));
        }

        registry.registerFactory(DATABASE_ATTESTATION_TYPE, new DatabaseAttestationSourceFactory(transactionContext, queryExecutor, dataSourceRegistry, typeManager::getMapper, allowedTables));
        validatorRegistry.registerValidator(DATABASE_ATTESTATION_TYPE, new DatabaseAttestationSourceValidator(dataSourceRegistry, transactionContext, queryExecutor, allowedTables, monitor));
    }

    private AllowedAttestationTables readAllowedTables(Config config) {
        var entries = config.partition().map(this::readEntry).toList();
        return new AllowedAttestationTables(entries);
    }

    private AllowedAttestationTables.Entry readEntry(Config config) {
        var dataSourceName = config.getString(DATASOURCE_SUFFIX);
        var tableName = config.getString(TABLE_SUFFIX);
        var participantColumn = config.getString(PARTICIPANT_COLUMN_SUFFIX, DEFAULT_PARTICIPANT_COLUMN);
        if (!SqlIdentifiers.isValidTableName(tableName)) {
            throw new EdcException("Invalid table name '%s' in '%s'".formatted(tableName, config.currentNode()));
        }
        if (!SqlIdentifiers.isValidColumnName(participantColumn)) {
            throw new EdcException("Invalid participant column '%s' in '%s'".formatted(participantColumn, config.currentNode()));
        }
        return new AllowedAttestationTables.Entry(dataSourceName, tableName, participantColumn);
    }
}
