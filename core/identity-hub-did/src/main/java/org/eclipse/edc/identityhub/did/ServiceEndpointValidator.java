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

package org.eclipse.edc.identityhub.did;

import org.eclipse.edc.iam.did.spi.document.Service;
import org.eclipse.edc.spi.result.Result;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collection;
import java.util.HashSet;

/**
 * Checks the service entries of a DID document as required by
 * <a href="https://www.w3.org/TR/did-1.0/#services">DID Core</a>: every entry has an {@code id} that is a URI, a
 * {@code type} and a {@code serviceEndpoint}, and no two entries have the same {@code id}.
 */
public class ServiceEndpointValidator {

    public Result<Void> validate(Service service) {
        if (service == null) {
            return Result.failure("A service endpoint must not be null.");
        }
        if (!isAbsoluteUri(service.getId())) {
            return Result.failure("The ID '%s' of a service endpoint must be a URI.".formatted(service.getId()));
        }
        if (isBlank(service.getType())) {
            return Result.failure("The service endpoint '%s' must have a type.".formatted(service.getId()));
        }
        if (isBlank(service.getServiceEndpoint())) {
            return Result.failure("The service endpoint '%s' must have a serviceEndpoint.".formatted(service.getId()));
        }
        return Result.success();
    }

    public Result<Void> validate(Collection<Service> services) {
        var ids = new HashSet<String>();
        for (var service : services) {
            var result = validate(service);
            if (result.failed()) {
                return result;
            }
            if (!ids.add(service.getId())) {
                return Result.failure("The ID '%s' is used by more than one service endpoint.".formatted(service.getId()));
            }
        }
        return Result.success();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private boolean isAbsoluteUri(String value) {
        if (isBlank(value)) {
            return false;
        }
        try {
            return new URI(value).isAbsolute();
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
