#!/bin/sh
set -eu

for path in /app/data /app/data/staging /app/data/deployments; do
    if [ -L "$path" ]; then
        printf '%s\n' "Storage directory must not be a symbolic link: $path" >&2
        exit 1
    fi
done

mkdir -p /app/data/staging /app/data/deployments
chown 10001:10001 /app/data /app/data/staging /app/data/deployments
exec gosu landlord /opt/landlord/bin/backend
