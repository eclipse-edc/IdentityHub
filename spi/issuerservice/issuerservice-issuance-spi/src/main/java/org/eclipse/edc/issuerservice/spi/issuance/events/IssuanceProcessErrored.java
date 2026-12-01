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

package org.eclipse.edc.issuerservice.spi.issuance.events;

import com.fasterxml.jackson.annotation.JsonCreator;
import tools.jackson.databind.annotation.JsonPOJOBuilder;

/**
 * Published when an issuance process has failed for good, i.e. its credentials could not be generated or delivered.
 */
public class IssuanceProcessErrored extends IssuanceEvent {
    private String errorMessage;

    public String getErrorMessage() {
        return errorMessage;
    }

    @Override
    public String name() {
        return "issuance.errored";
    }

    @JsonPOJOBuilder(withPrefix = "")
    public static class Builder extends IssuanceEvent.Builder<IssuanceProcessErrored, Builder> {

        protected Builder() {
            super(new IssuanceProcessErrored());
        }

        @JsonCreator
        public static Builder newInstance() {
            return new Builder();
        }

        public Builder errorMessage(String errorMessage) {
            event.errorMessage = errorMessage;
            return self();
        }

        @Override
        public Builder self() {
            return this;
        }
    }
}
