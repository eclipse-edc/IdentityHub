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
 *       Metaform Systems Inc. - deleting credentials
 *       Metaform Systems Inc. - authorize list requests once per participant context
 *
 */

package org.eclipse.edc.issuerservice.api.admin.credentials.v1.unstable;

import io.restassured.specification.RequestSpecification;
import org.eclipse.edc.api.auth.spi.AuthorizationService;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialSubject;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.Issuer;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.identityhub.api.Versions;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VcStatus;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.issuerservice.api.admin.credentials.v1.unstable.model.CredentialOfferDto;
import org.eclipse.edc.issuerservice.api.admin.credentials.v1.unstable.model.VerifiableCredentialResourceDto;
import org.eclipse.edc.issuerservice.spi.credentials.CredentialStatusService;
import org.eclipse.edc.issuerservice.spi.credentials.IssuerCredentialOfferService;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.web.jersey.testfixtures.RestControllerTestBase;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesRegex;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class IssuerCredentialsAdminApiControllerTest extends RestControllerTestBase {

    public static final String CREDENTIAL_OBJECT_ID = "test-id";
    private static final String PARTICIPANT_ID = "test-participant";
    private static final String PARTICIPANT_ID_ENCODED = Base64.getUrlEncoder().encodeToString(PARTICIPANT_ID.getBytes());
    private final CredentialStatusService credentialStatusService = mock();
    private final AuthorizationService authorizationService = mock();
    private final IssuerCredentialOfferService credentialOfferService = mock();

    @BeforeEach
    void setUp() {
        when(authorizationService.authorize(any(), anyString(), anyString(), any())).thenReturn(ServiceResult.success());
        when(credentialOfferService.sendCredentialOffer(anyString(), anyString(), anyCollection(), any())).thenReturn(ServiceResult.success());
    }

    @Test
    void queryCredentials() {
        when(credentialStatusService.queryCredentials(any(QuerySpec.class)))
                .thenReturn(ServiceResult.success(List.of(createCredential(), createCredential())));

        var credentials = baseRequest()
                .body("{}")
                .post("/query")
                .then()
                .log().ifError()
                .statusCode(200)
                .extract().body().as(VerifiableCredentialResourceDto[].class);

        assertThat(credentials).hasSize(2).allMatch(it -> it.id() != null);
    }

    @Test
    void queryCredentials_whenNoResult() {
        when(credentialStatusService.queryCredentials(any(QuerySpec.class)))
                .thenReturn(ServiceResult.success(Collections.emptyList()));

        var credentials = baseRequest()
                .body("{}")
                .post("/query")
                .then()
                .statusCode(200)
                .extract().body().as(VerifiableCredentialResourceDto[].class);

        assertThat(credentials).isEmpty();
    }

    @Test
    void queryCredentials_notAuthorized_expect403() {
        when(authorizationService.authorize(any(), anyString(), anyString(), any())).thenReturn(ServiceResult.unauthorized("test-message"));

        baseRequest()
                .body("{}")
                .post("/query")
                .then()
                .log().ifValidationFails()
                .statusCode(403);

        verify(authorizationService).authorize(any(), eq(PARTICIPANT_ID_ENCODED), eq(PARTICIPANT_ID_ENCODED), eq(IdentityHubParticipantContext.class));
        verifyNoInteractions(credentialStatusService);
    }

    @Test
    void queryCredentials_limitAboveMaximum_reducedToMaximum() {
        when(credentialStatusService.queryCredentials(any())).thenReturn(ServiceResult.success(List.of()));

        baseRequest()
                .body("{\"limit\": 1001}")
                .post("/query")
                .then()
                .log().ifValidationFails()
                .statusCode(200);

        verify(credentialStatusService).queryCredentials(argThat(query -> query.getLimit() == 1000));
    }

    @Test
    void revokeCredential_whenAlreadyRevoked() {
        when(credentialStatusService.revokeCredential(eq(PARTICIPANT_ID_ENCODED), anyString()))
                .thenReturn(ServiceResult.success());

        baseRequest()
                .post("/test-credential/revoke")
                .then()
                .statusCode(204)
                .body(notNullValue());
    }


    @Test
    void revokeCredential_whenNotFound() {
        when(credentialStatusService.revokeCredential(eq(PARTICIPANT_ID_ENCODED), anyString()))
                .thenReturn(ServiceResult.notFound("foo"));

        baseRequest()
                .post("/test-credential/revoke")
                .then()
                .statusCode(404)
                .body(containsString("not found"));
    }

    @Test
    void deleteCredential() {
        when(credentialStatusService.deleteCredential(eq(PARTICIPANT_ID_ENCODED), anyString()))
                .thenReturn(ServiceResult.success());

        baseRequest()
                .delete("/test-credential")
                .then()
                .statusCode(204);

        verify(credentialStatusService).deleteCredential(PARTICIPANT_ID_ENCODED, "test-credential");
    }

    @Test
    void deleteCredential_whenNotFound() {
        when(credentialStatusService.deleteCredential(eq(PARTICIPANT_ID_ENCODED), anyString()))
                .thenReturn(ServiceResult.notFound("foo"));

        baseRequest()
                .delete("/test-credential")
                .then()
                .statusCode(404)
                .body(containsString("not found"));
    }

    @Test
    void deleteCredential_whenWrongUsage() {
        when(credentialStatusService.deleteCredential(eq(PARTICIPANT_ID_ENCODED), anyString()))
                .thenReturn(ServiceResult.badRequest("wrong usage"));

        baseRequest()
                .delete("/test-credential")
                .then()
                .statusCode(400)
                .body(containsString("wrong usage"));
    }

    @Test
    void deleteCredential_whenNotAuthorized() {
        when(authorizationService.authorize(any(), anyString(), anyString(), any())).thenReturn(ServiceResult.unauthorized("not yours"));

        baseRequest()
                .delete("/test-credential")
                .then()
                .statusCode(403);

        verifyNoInteractions(credentialStatusService);
    }

    @Test
    void suspendCredential() {
        baseRequest()
                .post("/test-credential-id/suspend")
                .then()
                .statusCode(501);
        verifyNoInteractions(credentialStatusService);
    }

    @Test
    void resumeCredential() {
        baseRequest()
                .post("/test-credential-id/resume")
                .then()
                .statusCode(501);
        verifyNoInteractions(credentialStatusService);
    }

    @Test
    void checkRevocationStatus_whenNotRevoked() {
        when(credentialStatusService.getCredentialStatus(eq(PARTICIPANT_ID_ENCODED), eq("test-credential-id")))
                .thenReturn(ServiceResult.success());
        baseRequest()
                .get("/test-credential-id/status")
                .then()
                .statusCode(200)
                .body(matchesRegex(".*\"status\":.*null.*"));
    }

    @Test
    void checkRevocationStatus_whenRevoked() {
        when(credentialStatusService.getCredentialStatus(eq(PARTICIPANT_ID_ENCODED), eq("test-credential-id")))
                .thenReturn(ServiceResult.success("revocation"));

        baseRequest()
                .get("/test-credential-id/status")
                .then()
                .statusCode(200)
                .body(matchesRegex(".*\"status\":.*\"revocation\".*"));
    }

    @Test
    void checkRevocationStatus_whenNotFound() {
        when(credentialStatusService.getCredentialStatus(eq(PARTICIPANT_ID_ENCODED), eq("test-credential-id")))
                .thenReturn(ServiceResult.notFound("foo"));

        baseRequest()
                .get("/test-credential-id/status")
                .then()
                .statusCode(404)
                .body(notNullValue());

    }

    @Test
    void sendCredentialOffer() {
        baseRequest()
                .body(new CredentialOfferDto("holder", List.of(CREDENTIAL_OBJECT_ID), null))
                .post("/offer")
                .then()
                .log().ifValidationFails()
                .statusCode(204);

        verify(credentialOfferService).sendCredentialOffer(anyString(), eq("holder"), anyCollection(), any());
    }

    @Test
    void sendCredentialOffer_whenHolderNotFound() {
        when(authorizationService.authorize(any(), anyString(), anyString(), any()))
                .thenReturn(ServiceResult.notFound("holder"));
        baseRequest()
                .body(new CredentialOfferDto("holder", List.of(CREDENTIAL_OBJECT_ID), null))
                .post("/offer")
                .then()
                .log().ifValidationFails()
                .statusCode(404)
                .body(containsString("Object of type Holder with ID=holder was not found"));

        verify(authorizationService).authorize(any(), anyString(), anyString(), any());
        verifyNoMoreInteractions(authorizationService, credentialOfferService);
    }

    @Test
    void sendCredentialOffer_whenNotAuthorized() {
        when(authorizationService.authorize(any(), anyString(), anyString(), any()))
                .thenReturn(ServiceResult.unauthorized("barbaz"));
        baseRequest()
                .body(new CredentialOfferDto("holder", List.of(CREDENTIAL_OBJECT_ID), null))
                .post("/offer")
                .then()
                .log().ifValidationFails()
                .statusCode(403)
                .body(containsString("barbaz"));

        verify(authorizationService).authorize(any(), anyString(), anyString(), any());
        verifyNoMoreInteractions(authorizationService, credentialOfferService);
    }

    @Test
    void sendCredentialOffer_whenServiceFails() {
        when(credentialOfferService.sendCredentialOffer(anyString(), anyString(), anyCollection(), any()))
                .thenReturn(ServiceResult.notFound("foo"));
        baseRequest()
                .body(new CredentialOfferDto("holder", List.of(CREDENTIAL_OBJECT_ID), null))
                .post("/offer")
                .then()
                .log().ifValidationFails()
                .statusCode(400)
                .body(containsString("foo"));

        verify(credentialOfferService).sendCredentialOffer(anyString(), eq("holder"), anyCollection(), any());
    }

    @Override
    protected Object controller() {
        return new IssuerCredentialsAdminApiController(authorizationService, credentialStatusService, credentialOfferService);
    }

    private @NotNull VerifiableCredentialResource createCredential() {
        var cred = VerifiableCredential.Builder.newInstance()
                .issuanceDate(Instant.now())
                .id(UUID.randomUUID().toString())
                .type("VerifiableCredential")
                .credentialSubject(CredentialSubject.Builder.newInstance().id(UUID.randomUUID().toString()).claim("foo", "bar").build())
                .issuer(new Issuer(UUID.randomUUID().toString()))
                .build();
        return VerifiableCredentialResource.Builder.newHolder()
                .state(VcStatus.ISSUED)
                .issuerId("issuer-id")
                .holderId("holder-id")
                .credential(new VerifiableCredentialContainer("JWT_STRING", CredentialFormat.VC1_0_JWT, cred))
                .build();
    }

    private RequestSpecification baseRequest() {
        return given()
                .contentType("application/json")
                .baseUri("http://localhost:" + port + Versions.STABLE + "/participants/%s/credentials".formatted(PARTICIPANT_ID_ENCODED))
                .when();
    }
}
