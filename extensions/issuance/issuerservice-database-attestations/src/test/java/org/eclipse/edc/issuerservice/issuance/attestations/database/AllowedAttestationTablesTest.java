/*
 *  Copyright (c) 2026 Metaform Systems Inc.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Metaform Systems Inc. - initial API and implementation
 *
 */

package org.eclipse.edc.issuerservice.issuance.attestations.database;

import org.eclipse.edc.issuerservice.issuance.database.AllowedAttestationTables;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AllowedAttestationTablesTest {

    private final AllowedAttestationTables tables = new AllowedAttestationTables(List.of(
            new AllowedAttestationTables.Entry("ds1", "membership", "participant_context_id"),
            new AllowedAttestationTables.Entry("ds2", "public.onboarding", "pc_id")));

    @Test
    void find_allowedTable() {
        assertThat(tables.find("ds2", "public.onboarding"))
                .isEqualTo(new AllowedAttestationTables.Entry("ds2", "public.onboarding", "pc_id"));
    }

    @Test
    void find_ignoresCaseOfTableName() {
        assertThat(tables.find("ds1", "MEMBERSHIP")).isNotNull();
    }

    @Test
    void find_tableOnOtherDataSource_isNull() {
        assertThat(tables.find("ds2", "membership")).isNull();
    }

    @Test
    void find_otherSchema_isNull() {
        assertThat(tables.find("ds1", "other.membership")).isNull();
        assertThat(tables.find("ds2", "onboarding")).isNull();
    }

    @Test
    void find_null_isNull() {
        assertThat(tables.find(null, "membership")).isNull();
        assertThat(tables.find("ds1", null)).isNull();
    }

    @Test
    void isEmpty() {
        assertThat(new AllowedAttestationTables(List.of()).isEmpty()).isTrue();
        assertThat(tables.isEmpty()).isFalse();
    }
}
