/*
 *  Copyright (c) 2024 Bayerische Motoren Werke Aktiengesellschaft (BMW AG)
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Bayerische Motoren Werke Aktiengesellschaft (BMW AG) - initial API and implementation
 *
 */

package org.eclipse.edc.iam.decentralizedclaims.sts.store;

import org.eclipse.edc.iam.decentralizedclaims.sts.spi.model.StsAccount;
import org.eclipse.edc.iam.decentralizedclaims.sts.spi.store.StsAccountStore;
import org.eclipse.edc.iam.decentralizedclaims.sts.store.schema.StsClientStatements;
import org.eclipse.edc.spi.persistence.EdcPersistenceException;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.sql.QueryExecutor;
import org.eclipse.edc.sql.store.AbstractSqlStore;
import org.eclipse.edc.transaction.datasource.spi.DataSourceRegistry;
import org.eclipse.edc.transaction.spi.TransactionContext;
import org.jetbrains.annotations.NotNull;
import tools.jackson.databind.ObjectMapper;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static java.lang.String.format;

/**
 * SQL-backed {@link StsAccountStore}. Table and column names are taken from the {@link StsClientStatements}. Creating an
 * account whose ID or client ID is taken, or that otherwise conflicts with an existing row, yields an already-exists
 * result.
 */
public class SqlStsAccountStore extends AbstractSqlStore implements StsAccountStore {

    private final StsClientStatements statements;

    public SqlStsAccountStore(DataSourceRegistry dataSourceRegistry, String dataSourceName, TransactionContext transactionContext,
                              Supplier<ObjectMapper> objectMapperSupplier, StsClientStatements statements, QueryExecutor queryExecutor) {
        super(dataSourceRegistry, dataSourceName, transactionContext, objectMapperSupplier, queryExecutor);
        this.statements = statements;
    }

    @Override
    public StoreResult<StsAccount> create(StsAccount client) {
        return transactionContext.execute(() -> {
            try (var connection = getConnection()) {
                if (findById(connection, client.getId()) != null || findByClientIdId(connection, client.getClientId()) != null) {
                    return StoreResult.alreadyExists(alreadyExistsMessage(client));
                }

                var inserted = queryExecutor.execute(connection, statements.getInsertTemplate(),
                        client.getId(),
                        client.getName(),
                        client.getClientId(),
                        client.getDid(),
                        client.getSecretAlias(),
                        client.getCreatedAt(),
                        client.getParticipantContextId()
                );
                if (inserted == 0) {
                    return StoreResult.alreadyExists(alreadyExistsMessage(client));
                }

                return StoreResult.success(client);
            } catch (Exception e) {
                throw new EdcPersistenceException(e);
            }
        });
    }

    @Override
    public StoreResult<Void> update(StsAccount stsAccount) {
        return transactionContext.execute(() -> {
            try (var connection = getConnection()) {
                return updateInternal(connection, stsAccount) == 0
                        ? StoreResult.notFound(format(CLIENT_NOT_FOUND_BY_ID_TEMPLATE, stsAccount.getId()))
                        : StoreResult.success();
            } catch (Exception e) {
                throw new EdcPersistenceException(e.getMessage(), e);
            }
        });
    }

    @Override
    public @NotNull Stream<StsAccount> findAll(QuerySpec spec) {
        return transactionContext.execute(() -> {
            Objects.requireNonNull(spec);

            try {
                var queryStmt = statements.createQuery(spec);
                return queryExecutor.query(getConnection(), true, this::mapResultSet, queryStmt.getQueryAsString(), queryStmt.getParameters());
            } catch (SQLException exception) {
                throw new EdcPersistenceException(exception);
            }
        });
    }

    @Override
    public StoreResult<StsAccount> findById(String id) {
        return transactionContext.execute(() -> {
            try (var connection = getConnection()) {
                var client = findById(connection, id);
                if (client == null) {
                    return StoreResult.notFound(format(CLIENT_NOT_FOUND_BY_ID_TEMPLATE, id));
                }
                return StoreResult.success(client);
            } catch (Exception e) {
                throw new EdcPersistenceException(e);
            }
        });
    }

    @Override
    public StoreResult<StsAccount> findByClientId(String clientId) {
        return transactionContext.execute(() -> {
            try (var connection = getConnection()) {
                var client = findByClientIdId(connection, clientId);
                if (client == null) {
                    return StoreResult.notFound(format(CLIENT_NOT_FOUND_BY_CLIENT_ID_TEMPLATE, clientId));
                }
                return StoreResult.success(client);
            } catch (Exception e) {
                throw new EdcPersistenceException(e);
            }
        });
    }

    @Override
    public StoreResult<StsAccount> deleteById(String id) {
        return transactionContext.execute(() -> {
            try (var connection = getConnection()) {
                var entity = findById(connection, id);
                if (entity != null) {
                    queryExecutor.execute(connection, statements.getDeleteByIdTemplate(), id);
                    return StoreResult.success(entity);
                } else {
                    return StoreResult.notFound(format(CLIENT_NOT_FOUND_BY_ID_TEMPLATE, id));
                }

            } catch (Exception e) {
                throw new EdcPersistenceException(e.getMessage(), e);
            }
        });
    }

    private int updateInternal(Connection connection, StsAccount stsAccount) {
        return queryExecutor.execute(connection, statements.getUpdateTemplate(),
                stsAccount.getName(),
                stsAccount.getClientId(),
                stsAccount.getDid(),
                stsAccount.getSecretAlias(),
                stsAccount.getCreatedAt(),
                stsAccount.getParticipantContextId(),
                stsAccount.getId());
    }

    private String alreadyExistsMessage(StsAccount client) {
        return "An STS account with ID '%s' or client ID '%s' already exists.".formatted(client.getId(), client.getClientId());
    }

    private StsAccount findById(Connection connection, String id) {
        var sql = statements.getFindByTemplate();
        return queryExecutor.single(connection, false, this::mapResultSet, sql, id);
    }

    private StsAccount findByClientIdId(Connection connection, String id) {
        var sql = statements.getFindByClientIdTemplate();
        return queryExecutor.single(connection, false, this::mapResultSet, sql, id);
    }

    private StsAccount mapResultSet(ResultSet resultSet) throws Exception {
        return StsAccount.Builder.newInstance()
                .id(resultSet.getString(statements.getIdColumn()))
                .did(resultSet.getString(statements.getDidColumn()))
                .name(resultSet.getString(statements.getNameColumn()))
                .clientId(resultSet.getString(statements.getClientIdColumn()))
                .secretAlias(resultSet.getString(statements.getSecretAliasColumn()))
                .createdAt(resultSet.getLong(statements.getCreatedAtColumn()))
                .participantContextId(resultSet.getString(statements.getParticipantContextIdColumn()))
                .build();
    }
}
