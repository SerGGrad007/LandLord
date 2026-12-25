FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /workspace

COPY gradlew gradle.properties settings.gradle.kts build.gradle.kts .editorconfig ./
COPY gradle ./gradle
COPY kotlin-js-store ./kotlin-js-store
COPY backend ./backend
COPY shared ./shared
COPY web ./web

RUN sed -i 's/\r$//' gradlew && chmod +x gradlew
RUN --mount=type=cache,target=/root/.gradle,sharing=locked ./gradlew --no-daemon :backend:installDist

FROM eclipse-temurin:21-jre-jammy AS runtime

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl gosu \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 landlord \
    && useradd --uid 10001 --gid landlord --no-create-home --shell /usr/sbin/nologin landlord \
    && mkdir -p /app/data \
    && chown -R landlord:landlord /app

COPY --from=build /workspace/backend/build/install/backend /opt/landlord
COPY docker/entrypoint.sh /usr/local/bin/landlord-entrypoint
RUN sed -i 's/\r$//' /usr/local/bin/landlord-entrypoint && chmod 755 /usr/local/bin/landlord-entrypoint
WORKDIR /app
ENV HOST=0.0.0.0 PORT=8080 SITE_PORT=8081 DATA_DIR=/app/data
EXPOSE 8080 8081
ENTRYPOINT ["/usr/local/bin/landlord-entrypoint"]
