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

package org.eclipse.edc.iam.decentralizedclaims.sts;

import org.eclipse.edc.iam.decentralizedclaims.sts.service.EmbeddedSecureTokenService;
import org.eclipse.edc.identityhub.spi.authentication.ParticipantSecureTokenService;
import org.eclipse.edc.identityhub.spi.keypair.KeyPairService;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.jwt.spi.signer.JwsSignerProvider;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.runtime.metamodel.annotation.Provider;
import org.eclipse.edc.runtime.metamodel.annotation.Setting;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.token.JwtGenerationService;
import org.eclipse.edc.transaction.spi.TransactionContext;

import java.time.Clock;
import java.util.concurrent.TimeUnit;


/**
 * Provides the {@link EmbeddedSecureTokenService} as default {@link ParticipantSecureTokenService}, so that Self-Issued
 * ID tokens are created in this runtime. Their validity is configured with {@code edc.iam.sts.token.expiration}.
 */
@Extension(value = EmbeddedStsServiceExtension.NAME)
public class EmbeddedStsServiceExtension implements ServiceExtension {
    public static final String NAME = "Local (embedded) STS Account Service Extension";
    private static final int DEFAULT_STS_TOKEN_EXPIRATION_MIN = 5;
    @Inject
    private Clock clock;
    @Inject
    private JwsSignerProvider externalSigner;
    @Setting(description = "Self-issued ID Token expiration in minutes. By default is 5 minutes", defaultValue = "" + DEFAULT_STS_TOKEN_EXPIRATION_MIN, key = "edc.iam.sts.token.expiration")
    private long stsTokenExpirationMin;
    @Inject
    private TransactionContext transactionContext;
    @Inject
    private KeyPairService keyPairService;
    @Inject
    private IdentityHubParticipantContextService participantContextService;
    private EmbeddedSecureTokenService embeddedSts;

    @Override
    public String name() {
        return NAME;
    }

    @Provider(isDefault = true)
    public ParticipantSecureTokenService secureTokenService() {
        if (embeddedSts == null) {
            embeddedSts = new EmbeddedSecureTokenService(transactionContext, TimeUnit.MINUTES.toSeconds(stsTokenExpirationMin), new JwtGenerationService(externalSigner), clock, keyPairService, participantContextService);
        }
        return embeddedSts;
    }
}
