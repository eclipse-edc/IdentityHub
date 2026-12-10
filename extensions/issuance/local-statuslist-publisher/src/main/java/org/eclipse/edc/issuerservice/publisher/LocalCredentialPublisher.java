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
 *       Metaform Systems Inc. - unpublishing status list credentials
 *
 */

package org.eclipse.edc.issuerservice.publisher;

import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListCredentialPublisher;
import org.eclipse.edc.spi.result.Result;

import java.util.function.Supplier;

import static org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListCredentialUrl.createUrl;

/**
 * {@link StatusListCredentialPublisher} for status list credentials that this runtime serves itself, through the
 * {@code StatusListCredentialController}. Publishing does not copy the credential anywhere: it is served from the
 * {@code CredentialStore}, at the URL that identifies it. The base URL is resolved each time a public URL is created.
 */
public class LocalCredentialPublisher implements StatusListCredentialPublisher {
    private final Supplier<String> baseUrl;

    public LocalCredentialPublisher(String baseUrl) {
        this(() -> baseUrl);
    }

    public LocalCredentialPublisher(Supplier<String> baseUrl) {
        this.baseUrl = baseUrl;
    }

    @Override
    public Result<String> publish(VerifiableCredentialResource verifiableCredentialResource) {
        // the status list credential is served from the credential store, at the URL that identifies it
        return Result.success(verifiableCredentialResource.getVerifiableCredential().credential().getId());
    }

    @Override
    public Result<Void> unpublish(VerifiableCredentialResource verifiableCredentialResource) {
        // nothing to remove: only credentials that are stored as published are served
        return Result.success();
    }

    @Override
    public String publicUrl(String statusListId) {
        return createUrl(baseUrl.get(), statusListId);
    }

}
