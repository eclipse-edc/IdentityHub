/*
 *  Copyright (c) 2026 Metaform Systems, Inc.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Metaform Systems, Inc. - initial API and implementation
 *
 */

package org.eclipse.edc.identityhub.api.validation;

import jakarta.json.Json;
import org.eclipse.edc.jsonld.spi.JsonLdKeywords;
import org.junit.jupiter.api.Test;

import static org.eclipse.edc.iam.decentralizedclaims.spi.DcpConstants.DSPACE_DCP_NAMESPACE_V_1_0;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialObject.CREDENTIAL_OBJECT_CREDENTIAL_TYPE_TERM;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialObject.CREDENTIAL_OBJECT_OFFER_REASON_TERM;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialObject.CREDENTIAL_OBJECT_TERM;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;

class CredentialObjectValidatorTest {

    private static final String TYPE = DSPACE_DCP_NAMESPACE_V_1_0.toIri(CREDENTIAL_OBJECT_TERM);
    private final CredentialObjectValidator validator = new CredentialObjectValidator();

    @Test
    void validate_sparse_idOnly() {
        var credentialObject = Json.createObjectBuilder()
                .add(JsonLdKeywords.ID, "test-id")
                .build();

        assertThat(validator.validate(credentialObject)).isSucceeded();
    }

    @Test
    void validate_sparse_idAndType() {
        var credentialObject = Json.createObjectBuilder()
                .add(JsonLdKeywords.ID, "test-id")
                .add(JsonLdKeywords.TYPE, Json.createArrayBuilder().add(TYPE))
                .build();

        assertThat(validator.validate(credentialObject)).isSucceeded();
    }

    @Test
    void validate_withCredentialType() {
        var credentialObject = Json.createObjectBuilder()
                .add(JsonLdKeywords.ID, "test-id")
                .add(JsonLdKeywords.TYPE, Json.createArrayBuilder().add(TYPE))
                .add(DSPACE_DCP_NAMESPACE_V_1_0.toIri(CREDENTIAL_OBJECT_CREDENTIAL_TYPE_TERM), "MembershipCredential")
                .build();

        assertThat(validator.validate(credentialObject)).isSucceeded();
    }

    @Test
    void validate_notSparse_withoutCredentialType() {
        var credentialObject = Json.createObjectBuilder()
                .add(JsonLdKeywords.ID, "test-id")
                .add(JsonLdKeywords.TYPE, Json.createArrayBuilder().add(TYPE))
                .add(DSPACE_DCP_NAMESPACE_V_1_0.toIri(CREDENTIAL_OBJECT_OFFER_REASON_TERM), "reissuance")
                .build();

        assertThat(validator.validate(credentialObject)).isFailed()
                .detail().contains("must contain a 'credentialType' property");
    }

    @Test
    void validate_withoutId() {
        var credentialObject = Json.createObjectBuilder()
                .add(JsonLdKeywords.TYPE, Json.createArrayBuilder().add(TYPE))
                .build();

        assertThat(validator.validate(credentialObject)).isFailed()
                .detail().contains("must contain an '@id' property");
    }

    @Test
    void validate_null() {
        assertThat(validator.validate(null)).isFailed();
    }
}
