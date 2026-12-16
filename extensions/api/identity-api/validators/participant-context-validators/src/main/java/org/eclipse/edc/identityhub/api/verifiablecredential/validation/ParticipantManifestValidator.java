/*
 *  Copyright (c) 2024 Metaform Systems, Inc.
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

package org.eclipse.edc.identityhub.api.verifiablecredential.validation;

import org.eclipse.edc.identityhub.api.keypair.validation.KeyDescriptorValidator;
import org.eclipse.edc.identityhub.spi.did.DidWebParser;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.eclipse.edc.identityhub.spi.participantcontext.model.ParticipantManifest;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.util.string.StringUtils;
import org.eclipse.edc.validator.spi.ValidationResult;
import org.eclipse.edc.validator.spi.Validator;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.eclipse.edc.validator.spi.ValidationResult.failure;
import static org.eclipse.edc.validator.spi.ValidationResult.success;
import static org.eclipse.edc.validator.spi.Violation.violation;

/**
 * Validates a {@link ParticipantManifest}: the participant context ID must be set and the DID must be syntactically valid.
 * Key descriptors are optional, but each of them must pass the {@link KeyDescriptorValidator}, and every usage they declare
 * needs at least one active key. A did:web DID must be spelled exactly as the {@link DidWebParser} derives it from the URL it
 * maps to, and must not contain an IP address.
 */
public class ParticipantManifestValidator implements Validator<ParticipantManifest> {
    private static final String ID_CHARS = "(?:[A-Za-z0-9._-]|%[0-9A-Fa-f]{2})";
    /**
     * DID syntax as per <a href="https://www.w3.org/TR/did-1.0/#did-syntax">DID Core</a>
     */
    private static final Pattern DID_PATTERN = Pattern.compile("did:[a-z0-9]+:(?:%1$s*:)*%1$s+".formatted(ID_CHARS));
    /**
     * did:web identifiers must not contain empty segments, see <a href="https://w3c-ccg.github.io/did-method-web/#method-specific-identifier">did:web</a>
     */
    private static final Pattern DID_WEB_PATTERN = Pattern.compile("did:web:%1$s+(?::%1$s+)*".formatted(ID_CHARS));
    /**
     * The host of a did:web DID as the did:web endpoint serves it: lowercase DNS labels, and "%3A" as port separator.
     */
    private static final Pattern DID_WEB_HOST_PATTERN = Pattern.compile("(?<host>[a-z0-9-]+(?:\\.[a-z0-9-]+)*)(?:%3A(?<port>[0-9]+))?");
    /**
     * A host whose last label is a number is an IPv4 address, see <a href="https://url.spec.whatwg.org/#ends-in-a-number-checker">WHATWG URL</a>.
     */
    private static final Pattern IP_ADDRESS_HOST_PATTERN = Pattern.compile("(?:.*\\.)?(?:[0-9]+|0x[0-9a-f]*)");
    private final KeyDescriptorValidator keyDescriptorValidator;
    private final DidWebParser didWebParser;

    public ParticipantManifestValidator(Monitor monitor, DidWebParser didWebParser) {
        this.keyDescriptorValidator = new KeyDescriptorValidator(monitor);
        this.didWebParser = didWebParser;
    }

    @Override
    public ValidationResult validate(ParticipantManifest input) {
        if (input == null) {
            return failure(violation("input was null.", "."));
        }

        if (StringUtils.isNullOrBlank(input.getParticipantContextId())) {
            return failure(violation("participantContextId cannot be null or empty.", "participantContextId"));
        }
        if (StringUtils.isNullOrBlank(input.getDid())) {
            return failure(violation("DID cannot be null or empty.", "did"));
        }
        if (!isValidDid(input.getDid())) {
            return failure(violation("DID '%s' is not a valid DID.".formatted(input.getDid()), "did"));
        }
        if (input.getDid().startsWith("did:web:")) {
            var didWebResult = validateDidWeb(input.getDid());
            if (didWebResult.failed()) {
                return didWebResult;
            }
        }

        var mergedResult = input.getKeys().stream()
                .map(keyDescriptorValidator::validate)
                .reduce(ValidationResult::merge)
                .orElse(success());
        if (mergedResult.failed()) {
            return failure(violation("key descriptor is invalid: %s".formatted(mergedResult.getFailureDetail()), "key"));
        }

        return validateActiveKeys(input.getKeys());
    }

    private ValidationResult validateActiveKeys(Set<KeyDescriptor> keys) {
        var usagesWithoutActiveKey = EnumSet.noneOf(KeyPairUsage.class);
        keys.forEach(key -> usagesWithoutActiveKey.addAll(key.getUsage()));
        keys.stream().filter(KeyDescriptor::isActive).forEach(key -> usagesWithoutActiveKey.removeAll(key.getUsage()));
        if (usagesWithoutActiveKey.isEmpty()) {
            return success();
        }
        var usages = usagesWithoutActiveKey.stream().map(KeyPairUsage::toString).collect(Collectors.joining(", "));
        return failure(violation("at least one key must be active for every usage, but there is none for: %s.".formatted(usages), "keys"));
    }

    private static boolean isValidDid(String did) {
        var pattern = did.startsWith("did:web:") ? DID_WEB_PATTERN : DID_PATTERN;
        return pattern.matcher(did).matches();
    }

    private ValidationResult validateDidWeb(String did) {
        var segments = did.substring("did:web:".length()).split(":");
        var hostMatcher = DID_WEB_HOST_PATTERN.matcher(segments[0]);
        if (!hostMatcher.matches()) {
            return failure(violation("did:web DID '%s' must have a lowercase host and '%%3A' as port separator.".formatted(did), "did"));
        }
        var host = hostMatcher.group("host");
        if (IP_ADDRESS_HOST_PATTERN.matcher(host).matches()) {
            return failure(violation("did:web DID '%s' must not contain an IP address.".formatted(did), "did"));
        }

        var port = hostMatcher.group("port");
        var authority = port == null ? host : host + ":" + port;
        var path = String.join("/", Arrays.asList(segments).subList(1, segments.length));
        if (did.equals(parseDidWebUrl("https://%s/%s".formatted(authority, path)))) {
            return success();
        }
        return failure(violation("did:web DID '%s' does not map to a URL under which its DID document is served.".formatted(did), "did"));
    }

    private @Nullable String parseDidWebUrl(String url) {
        try {
            return didWebParser.parse(URI.create(url), UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
