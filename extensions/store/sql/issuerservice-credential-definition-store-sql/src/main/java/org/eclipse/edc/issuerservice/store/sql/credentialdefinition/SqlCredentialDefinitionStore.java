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
 *       Metaform Systems Inc. - multiple DCP profiles per issuer
 *
 */

package org.eclipse.edc.issuerservice.store.sql.credentialdefinition;

import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.store.CredentialDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialRuleDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.model.MappingDefinition;
import org.eclipse.edc.spi.persistence.EdcPersistenceException;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.sql.QueryExecutor;
import org.eclipse.edc.sql.store.AbstractSqlStore;
import org.eclipse.edc.transaction.datasource.spi.DataSourceRegistry;
import org.eclipse.edc.transaction.spi.TransactionContext;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.type.MapType;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import static java.util.Optional.ofNullable;
import static org.eclipse.edc.spi.result.StoreResult.alreadyExists;
import static org.eclipse.edc.spi.result.StoreResult.success;
import static tools.jackson.databind.type.TypeFactory.createDefaultInstance;


/**
 * SQL-based {@link CredentialDefinition} store intended for use with PostgreSQL
 */
public class SqlCredentialDefinitionStore extends AbstractSqlStore implements CredentialDefinitionStore {

    private final CredentialDefinitionStoreStatements statements;
    private final Clock clock;

    public SqlCredentialDefinitionStore(DataSourceRegistry dataSourceRegistry,
                                        String dataSourceName,
                                        TransactionContext transactionContext,
                                        Supplier<ObjectMapper> objectMapperSupplier,
                                        QueryExecutor queryExecutor,
                                        CredentialDefinitionStoreStatements statements,
                                        Clock clock) {
        super(dataSourceRegistry, dataSourceName, transactionContext, objectMapperSupplier, queryExecutor);
        this.statements = statements;
        this.clock = clock;
    }

    @Override
    public StoreResult<CredentialDefinition> findById(String participantContextId, String id) {
        return transactionContext.execute(() -> {
            try (var connection = getConnection()) {
                return ofNullable(findByIdInternal(connection, participantContextId, id))
                        .map(StoreResult::success)
                        .orElseGet(() -> StoreResult.notFound(notFoundErrorMessage(id)));
            } catch (SQLException e) {
                throw new EdcPersistenceException(e);
            }
        });
    }

    @Override
    public StoreResult<Void> create(CredentialDefinition credentialDefinition) {
        var id = credentialDefinition.getId();
        return transactionContext.execute(() -> {
            try (var connection = getConnection()) {
                if (findByIdInternal(connection, credentialDefinition.getParticipantContextId(), id) != null) {
                    return alreadyExists(alreadyExistsErrorMessage(id));
                }

                var stmt = statements.getInsertTemplate();
                var inserted = queryExecutor.execute(connection, stmt,
                        credentialDefinition.getId(),
                        credentialDefinition.getParticipantContextId(),
                        credentialDefinition.getCredentialType(),
                        toJson(credentialDefinition.getAttestations()),
                        toJson(credentialDefinition.getRules()),
                        toJson(credentialDefinition.getMappings()),
                        toJson(credentialDefinition.getJsonSchema()),
                        toJson(credentialDefinition.getAdditionalContext()),
                        toJson(credentialDefinition.getPrivateProperties()),
                        credentialDefinition.getJsonSchemaUrl(),
                        credentialDefinition.getValidity(),
                        credentialDefinition.getProfile(),
                        credentialDefinition.getCreatedAt(),
                        credentialDefinition.getCreatedAt()
                );
                if (inserted == 0) {
                    return alreadyExists(alreadyExistsErrorMessage(id));
                }
                return success();

            } catch (SQLException e) {
                throw new EdcPersistenceException(e);
            }
        });
    }

    @Override
    public StoreResult<Void> update(CredentialDefinition credentialDefinition) {
        var id = credentialDefinition.getId();

        Objects.requireNonNull(credentialDefinition);
        Objects.requireNonNull(id);
        return transactionContext.execute(() -> {
            try (var connection = getConnection()) {
                if (findByIdInternal(connection, credentialDefinition.getParticipantContextId(), id) == null) {
                    return StoreResult.notFound(notFoundErrorMessage(id));
                }

                queryExecutor.execute(connection,
                        statements.getUpdateTemplate(),
                        credentialDefinition.getCredentialType(),
                        toJson(credentialDefinition.getAttestations()),
                        toJson(credentialDefinition.getRules()),
                        toJson(credentialDefinition.getMappings()),
                        toJson(credentialDefinition.getJsonSchema()),
                        toJson(credentialDefinition.getAdditionalContext()),
                        toJson(credentialDefinition.getPrivateProperties()),
                        credentialDefinition.getJsonSchemaUrl(),
                        credentialDefinition.getValidity(),
                        credentialDefinition.getProfile(),
                        clock.millis(),
                        credentialDefinition.getParticipantContextId(),
                        credentialDefinition.getId()
                );
                return StoreResult.success();

            } catch (SQLException e) {
                throw new EdcPersistenceException(e);
            }
        });
    }

    @Override
    public StoreResult<Collection<CredentialDefinition>> query(QuerySpec querySpec) {
        return transactionContext.execute(() -> {
            try (var connection = getConnection()) {
                var query = statements.createQuery(querySpec);
                return success(queryExecutor.query(connection, true, this::mapResultSet, query.getQueryAsString(), query.getParameters()).toList());
            } catch (SQLException e) {
                throw new EdcPersistenceException(e);
            }
        });
    }

    @Override
    public StoreResult<Void> deleteById(String participantContextId, String id) {
        Objects.requireNonNull(id);
        return transactionContext.execute(() -> {
            try (var connection = getConnection()) {
                if (findByIdInternal(connection, participantContextId, id) != null) {
                    var stmt = statements.getDeleteByIdTemplate();
                    queryExecutor.execute(connection, stmt, participantContextId, id);
                    return success();
                }
                return StoreResult.notFound(notFoundErrorMessage(id));
            } catch (SQLException e) {
                throw new EdcPersistenceException(e);
            }
        });
    }

    private CredentialDefinition findByIdInternal(Connection connection, String participantContextId, String id) {
        return transactionContext.execute(() -> {
            var stmt = statements.getFindByIdTemplate();
            return queryExecutor.single(connection, false, this::mapResultSet, stmt, participantContextId, id);
        });
    }

    private CredentialDefinition mapResultSet(ResultSet resultSet) throws Exception {

        return CredentialDefinition.Builder.newInstance()
                .id(resultSet.getString(statements.getIdColumn()))
                .participantContextId(resultSet.getString(statements.getParticipantContextIdColumn()))
                .credentialType(resultSet.getString(statements.getCredentialTypeColumn()))
                .attestations(fromJson(resultSet.getString(statements.getAttestationsColumn()), listOf(String.class)))
                .rules(fromJson(resultSet.getString(statements.getRulesColumn()), listOf(CredentialRuleDefinition.class)))
                .mappings(fromJson(resultSet.getString(statements.getMappingsColumn()), listOf(MappingDefinition.class)))
                .additionalContext(fromJson(resultSet.getString(statements.getAdditionalContextColumn()), listOf(String.class)))
                .privateProperties(fromJson(resultSet.getString(statements.getPrivatePropertiesColumn()), map()))
                .jsonSchema(resultSet.getString(statements.getJsonSchemaColumn()))
                .jsonSchemaUrl(resultSet.getString(statements.getJsonSchemaUrlColumn()))
                .validity(resultSet.getLong(statements.getValidityColumn()))
                .profile(resultSet.getString(statements.getProfileColumn()))
                .createdAt(resultSet.getLong(statements.getCreateTimestampColumn()))
                .build();
    }

    private MapType map() {
        return createDefaultInstance().constructMapType(Map.class, String.class, Object.class);
    }
}
