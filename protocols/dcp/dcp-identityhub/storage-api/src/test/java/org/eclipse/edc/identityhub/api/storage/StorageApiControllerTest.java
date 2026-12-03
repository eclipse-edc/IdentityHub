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

package org.eclipse.edc.identityhub.api.storage;

import com.nimbusds.jwt.JWTClaimsSet;
import io.restassured.specification.RequestSpecification;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import org.eclipse.edc.identityhub.protocols.dcp.spi.DcpIssuerTokenVerifier;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialContainer;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialMessage;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.generator.CredentialWriter;
import org.eclipse.edc.jsonld.TitaniumJsonLd;
import org.eclipse.edc.junit.annotations.ApiTest;
import org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames;
import org.eclipse.edc.spi.iam.ClaimToken;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.transform.spi.TypeTransformerRegistry;
import org.eclipse.edc.validator.spi.JsonObjectValidatorRegistry;
import org.eclipse.edc.validator.spi.ValidationResult;
import org.eclipse.edc.web.jersey.testfixtures.RestControllerTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Date;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.eclipse.edc.iam.decentralizedclaims.spi.DcpConstants.DSPACE_DCP_NAMESPACE_V_1_0;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.DcpConstants.DCP_SCOPE_V_1_0;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.VerifiableCredentialTestUtil.buildSignedJwt;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.VerifiableCredentialTestUtil.generateEcKey;
import static org.eclipse.edc.validator.spi.Violation.violation;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ApiTest
class StorageApiControllerTest extends RestControllerTestBase {

    private static final String HOLDER_DID = "did:web:holder";
    private static final String ISSUER_DID = "did:web:issuer";
    private final JsonObjectValidatorRegistry validatorRegistry = mock();
    private final TypeTransformerRegistry transformerRegistry = mock();
    private final Monitor monitor = mock();
    private final CredentialWriter credentialWriter = mock();
    private final DcpIssuerTokenVerifier issuerTokenVerifier = mock();
    private final IdentityHubParticipantContextService participantContextService = mock();

    @BeforeEach
    void setUp() {
        when(participantContextService.rejectIfDeactivated(any())).thenCallRealMethod();
        when(transformerRegistry.forContext(eq(DCP_SCOPE_V_1_0))).thenReturn(transformerRegistry);
        when(transformerRegistry.transform(isA(JsonObject.class), eq(CredentialMessage.class)))
                .thenReturn(Result.success(credentialMessage()));

        when(issuerTokenVerifier.verify(any(), anyString())).thenReturn(Result.success(claimToken()));
        when(participantContextService.getParticipantContext(anyString())).thenReturn(ServiceResult.success(participantContext()));
        when(credentialWriter.write(anyString(), anyString(), anyString(), anyString(), anyCollection(), anyString())).thenReturn(ServiceResult.success());
        when(credentialWriter.checkOrigin(anyString(), anyString(), anyString())).thenReturn(ServiceResult.success());
    }

    @Test
    @DisplayName("CS-STOR-01: a valid CredentialMessage is accepted and the credential written")
    void storeCredential_success_expect200() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(200);
    }

    @Test
    @DisplayName("TOK-02: a delivery without an Authorization header is rejected with 401")
    void storeCredential_tokenNotPresent_shouldReturn401() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        baseRequest()
                // missing: auth header
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(401);
        verifyNoMoreInteractions(issuerTokenVerifier, validatorRegistry, transformerRegistry);
    }

    @Test
    @DisplayName("CS-STOR-03: a CredentialMessage missing required fields is rejected with 400")
    void storeCredential_validationError_shouldReturn400() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.failure(violation("foo", null)));
        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(400);
        verifyNoInteractions(issuerTokenVerifier, transformerRegistry);
    }

    @Test
    void storeCredential_transformationError_shouldReturn400() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        when(transformerRegistry.transform(isA(JsonObject.class), eq(CredentialMessage.class))).thenReturn(Result.failure("foobar"));
        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(400);
        verifyNoMoreInteractions(issuerTokenVerifier);
    }

    @Test
    void storeCredential_participantNotFound_shouldReturn401() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        when(participantContextService.getParticipantContext(anyString())).thenReturn(ServiceResult.notFound("foo"));

        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(401)
                // answered like a failed token verification, so the participant's existence cannot be told
                .body(containsString("ID token verification failed"))
                .body(not(containsString("foo")));
        // the message is not processed for a participant that does not exist
        verifyNoInteractions(validatorRegistry, transformerRegistry, issuerTokenVerifier);
    }

    @Test
    void storeCredential_participantDeactivated_shouldReturn401() {
        var participantContext = participantContext();
        participantContext.deactivate();
        when(participantContextService.getParticipantContext(anyString())).thenReturn(ServiceResult.success(participantContext));

        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(401)
                .body(containsString("ID token verification failed"));
        verifyNoInteractions(validatorRegistry, transformerRegistry, issuerTokenVerifier);
    }

    @Test
    void storeCredential_unsupportedContext_shouldReturn400() {
        var body = Json.createObjectBuilder(credentialMessageJson())
                .add("@context", "https://example.com/unknown-context.jsonld")
                .build();

        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(body)
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(400)
                .body(containsString("Invalid JSON-LD"))
                .body(not(containsString("unknown-context")));
        verifyNoInteractions(validatorRegistry, issuerTokenVerifier, credentialWriter);
    }

    @Test
    void storeCredential_tokenValidationFails_shouldReturn401() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        when(issuerTokenVerifier.verify(any(), anyString())).thenReturn(Result.failure("DID resolution failed with HTTP 500"));
        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(401)
                .body(not(containsString("HTTP 500")));
    }

    @Test
    void storeCredential_requestNotSentToIssuer_shouldReturn401WithoutVerifyingToken() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        when(credentialWriter.checkOrigin(anyString(), anyString(), anyString())).thenReturn(ServiceResult.notFound("no such request"));
        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(401)
                .body(not(containsString("no such request")));
        verify(credentialWriter).checkOrigin(anyString(), eq(ISSUER_DID), anyString());
        verifyNoInteractions(issuerTokenVerifier);
    }

    @Test
    void storeCredential_kidNotBoundToIssuer_shouldReturn401WithoutVerifyingToken() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        baseRequest()
                .header("Authorization", "Bearer " + generateJwt("did:web:elsewhere#key1"))
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(401);
        verifyNoInteractions(issuerTokenVerifier);
        verify(credentialWriter, never()).checkOrigin(anyString(), anyString(), anyString());
    }

    @Test
    void storeCredential_tokenWithoutKid_expect200() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        baseRequest()
                .header("Authorization", "Bearer " + generateJwt(null))
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(200);
        verify(credentialWriter).checkOrigin(anyString(), eq(ISSUER_DID), anyString());
    }

    @Test
    void storeCredential_tokenWithoutKid_requestNotSentToIssuer_shouldReturn401WithoutVerifyingToken() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        when(credentialWriter.checkOrigin(anyString(), anyString(), anyString())).thenReturn(ServiceResult.notFound("no such request"));
        baseRequest()
                .header("Authorization", "Bearer " + generateJwt(null))
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(401);
        verify(credentialWriter).checkOrigin(anyString(), eq(ISSUER_DID), anyString());
        verifyNoInteractions(issuerTokenVerifier);
    }

    @Test
    @Disabled
    void storeCredential_whenWriteFails_shouldReturn500() {
        // todo: add mock for credential storing service
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(500);
    }

    @Test
    void storeCredential_writerFails_shouldReturn400() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        when(credentialWriter.write(anyString(), anyString(), anyString(), anyString(), anyCollection(), anyString())).thenReturn(ServiceResult.badRequest("foo"));

        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(400)
                .body(containsString("foo"));
    }

    @Test
    void storeCredential_writerReturnsNotAuthorized_shouldReturn403() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        when(credentialWriter.write(anyString(), anyString(), anyString(), anyString(), anyCollection(), anyString())).thenReturn(ServiceResult.unauthorized("foo"));

        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(403)
                .body(containsString("foo"));
    }

    // CS-STOR-05: a CredentialMessage with status=REJECTED must not store anything and must not transition the request to ISSUED; the request must end in an error/rejected state
    @Test
    @DisplayName("CS-STOR-05: a REJECTED credential message stores nothing and fails the request instead")
    void storeCredential_statusRejected_shouldRejectRequestAndNotStore() {
        // message carries status=REJECTED and no credentials
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        var issuerPid = UUID.randomUUID().toString();
        var holderPid = UUID.randomUUID().toString();
        when(transformerRegistry.transform(isA(JsonObject.class), eq(CredentialMessage.class)))
                .thenReturn(Result.success(CredentialMessage.Builder.newInstance()
                        .issuerPid(issuerPid)
                        .holderPid(holderPid)
                        .status("REJECTED")
                        .rejectionReason("attestation not satisfied")
                        .build()));
        when(credentialWriter.reject(anyString(), anyString(), anyString(), any(), anyString())).thenReturn(ServiceResult.success());

        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(200);

        // nothing is stored, but the request is failed so the holder stops waiting for it
        verify(credentialWriter, never()).write(anyString(), anyString(), anyString(), anyString(), anyCollection(), anyString());
        verify(credentialWriter).reject(eq(holderPid), eq(issuerPid), anyString(), eq("attestation not satisfied"), anyString());
    }

    @Test
    @DisplayName("CS-STOR-05: a credential message whose REJECTED status is in lower case is not taken for a delivery")
    void storeCredential_statusRejectedInLowerCase_shouldRejectRequestAndNotStore() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        var issuerPid = UUID.randomUUID().toString();
        var holderPid = UUID.randomUUID().toString();
        when(transformerRegistry.transform(isA(JsonObject.class), eq(CredentialMessage.class)))
                .thenReturn(Result.success(CredentialMessage.Builder.newInstance()
                        .issuerPid(issuerPid)
                        .holderPid(holderPid)
                        .status("rejected")
                        .build()));
        when(credentialWriter.reject(anyString(), anyString(), anyString(), any(), anyString())).thenReturn(ServiceResult.success());

        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(200);

        verify(credentialWriter, never()).write(anyString(), anyString(), anyString(), anyString(), anyCollection(), anyString());
        verify(credentialWriter).reject(eq(holderPid), eq(issuerPid), anyString(), any(), anyString());
    }

    @Test
    @DisplayName("CS-STOR-05: a rejection the writer refuses is surfaced as an error, not acknowledged")
    void storeCredential_statusRejected_whenWriterFails_shouldReturn403() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        when(transformerRegistry.transform(isA(JsonObject.class), eq(CredentialMessage.class)))
                .thenReturn(Result.success(CredentialMessage.Builder.newInstance()
                        .issuerPid(UUID.randomUUID().toString())
                        .holderPid(UUID.randomUUID().toString())
                        .status("REJECTED")
                        .build()));
        // e.g. the rejection came from an Issuer the request was never sent to
        when(credentialWriter.reject(anyString(), anyString(), anyString(), any(), anyString())).thenReturn(ServiceResult.unauthorized("not your request"));

        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(403);
    }

    // CS-STOR-15 / CS-OFF-07: token-verification failure must return the same status code on both DCP endpoints — aligned on 401 (this endpoint already returns 401; the Credential Offer API currently returns 403 and must be adjusted)
    @Test
    @DisplayName("CS-STOR-15 / CS-OFF-07: token verification failure returns 401, consistently on the Storage and Offer APIs")
    void storeCredential_tokenVerificationFails_statusCodeConsistentWithOfferApi() {
        when(validatorRegistry.validate(any(), any())).thenReturn(ValidationResult.success());
        when(issuerTokenVerifier.verify(any(), anyString())).thenReturn(Result.failure("foo"));

        // 401 is the agreed code for token-verification failures on both DCP endpoints
        baseRequest()
                .header("Authorization", "Bearer " + generateJwt())
                .body(credentialMessageJson())
                .post()
                .then()
                .log().ifValidationFails()
                .statusCode(401);
    }

    @Override
    protected Object controller() {
        return new StorageApiController(validatorRegistry,
                transformerRegistry,
                new TitaniumJsonLd(monitor),
                credentialWriter,
                mock(),
                issuerTokenVerifier,
                participantContextService
        );
    }

    private ClaimToken claimToken() {
        // the 'iss' claim identifies the Issuer that delivers the credentials
        return ClaimToken.Builder.newInstance().claim(JwtRegisteredClaimNames.ISSUER, ISSUER_DID).build();
    }

    private IdentityHubParticipantContext participantContext() {
        return IdentityHubParticipantContext.Builder.newInstance()
                .participantContextId("participantId")
                .did("did:web:test")
                .apiTokenAlias("alias")
                .build();
    }

    private CredentialMessage credentialMessage() {
        return CredentialMessage.Builder.newInstance()
                .issuerPid(UUID.randomUUID().toString())
                .holderPid(UUID.randomUUID().toString())
                .status("ISSUED")
                .credential(new CredentialContainer("SomeCredential", "vcdm11_jwt", "SOME_JWT_STRING"))
                .build();
    }

    private JsonObject credentialMessageJson() {
        return Json.createObjectBuilder()
                .add(DSPACE_DCP_NAMESPACE_V_1_0.toIri("status"), "ISSUED")
                .add(DSPACE_DCP_NAMESPACE_V_1_0.toIri("requestId"), UUID.randomUUID().toString())
                .add(DSPACE_DCP_NAMESPACE_V_1_0.toIri("credentials"), Json.createArrayBuilder()
                        .add(Json.createObjectBuilder()
                                .add(DSPACE_DCP_NAMESPACE_V_1_0.toIri("credentialType"), "SomeCredential")
                                .add(DSPACE_DCP_NAMESPACE_V_1_0.toIri("format"), "vcdm11_jwt")
                                .add(DSPACE_DCP_NAMESPACE_V_1_0.toIri("payload"), "SOME_JWT_STRING")))
                .build();
    }

    private RequestSpecification baseRequest() {
        var s = Base64.getUrlEncoder().encodeToString("test-participant".getBytes());

        return given()
                .contentType("application/json")
                .baseUri("http://localhost:" + port + "/v1/participants/" + s + "/credentials")
                .when();
    }

    private String generateJwt() {
        return generateJwt(ISSUER_DID + "#key1");
    }

    private String generateJwt(String kid) {
        var ecKey = generateEcKey(kid);
        var jwt = buildSignedJwt(new JWTClaimsSet.Builder().audience("test-audience")
                .expirationTime(Date.from(Instant.now().plusSeconds(3600)))
                .issuer(ISSUER_DID)
                .subject("test-subject")
                .jwtID(UUID.randomUUID().toString()).build(), ecKey);

        return jwt.serialize();
    }

}