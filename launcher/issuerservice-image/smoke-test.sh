#!/bin/sh
#
#  Copyright (c) 2026 Metaform Systems, Inc.
#
#  This program and the accompanying materials are made available under the
#  terms of the Apache License, Version 2.0 which is available at
#  https://www.apache.org/licenses/LICENSE-2.0
#
#  SPDX-License-Identifier: Apache-2.0
#
#  Contributors:
#       Metaform Systems, Inc. - initial API and implementation
#

# Starts an IssuerService image without any "edc.feature.*" key (in-memory stores, in-memory vault and the default key
# pair service) and waits until it is healthy. The container runs the way a restricted cluster runs it: with a read-only
# root file system, a writable /tmp and an arbitrary user ID of the root group. The APIs are secured with OAuth2, which
# needs the URL of a JWKS; it is not called at startup.
#
# Usage: smoke-test.sh <image>

set -eu

image="${1:?usage: smoke-test.sh <image>}"
container="issuerservice-test-$$"

cleanup() {
    docker rm -f "$container" > /dev/null 2>&1 || true
}
trap cleanup EXIT

docker run -d --name "$container" --read-only --tmpfs /tmp --user 1234567:0 \
    -e EDC_IAM_OAUTH2_JWKS_URL="https://example.com/jwks" \
    "$image" > /dev/null

# the health check of the image calls the observability API of the runtime
attempts=0
while :; do
    status=$(docker inspect --format '{{.State.Status}}/{{.State.Health.Status}}' "$container")
    case "$status" in
        running/healthy)
            break
            ;;
        running/starting) ;;
        *)
            docker logs "$container" >&2 || true
            echo "FAILED: $image is $status" >&2
            exit 1
            ;;
    esac
    attempts=$((attempts + 1))
    if [ "$attempts" -ge 60 ]; then
        docker logs "$container" >&2 || true
        echo "FAILED: $image did not become healthy in time" >&2
        exit 1
    fi
    sleep 2
done

user=$(docker exec "$container" id -u)
if [ "$user" -eq 0 ]; then
    echo "FAILED: $image runs as root" >&2
    exit 1
fi
echo "OK: $image is healthy, user ID $user"
