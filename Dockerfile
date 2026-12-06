# SPDX-License-Identifier: AGPL-3.0-or-later
FROM node:24-alpine AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web/ ./
RUN npm run build

FROM eclipse-temurin:17-jdk AS build
WORKDIR /src
COPY . .
RUN ./gradlew --no-daemon :server:installDist -x test

FROM eclipse-temurin:17-jre
RUN useradd --system --uid 10001 anvilfit \
    && mkdir -p /var/lib/anvilfit && chown anvilfit /var/lib/anvilfit && chmod 700 /var/lib/anvilfit
COPY --from=build /src/server/build/install/server /opt/anvilfit
COPY --from=web /web/dist /opt/anvilfit/web
ENV ANVILFIT_WEB_DIR=/opt/anvilfit/web
# Key for photos stored encrypted in the database; created on first start. Back it up separately.
ENV ANVILFIT_MEDIA_KEY_FILE=/var/lib/anvilfit/media.key
ENV ANVILFIT_PUSH_KEY_FILE=/var/lib/anvilfit/push.key
USER anvilfit
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080 && printf 'GET /health HTTP/1.0\\r\\n\\r\\n' >&3 && grep -q ' 200 ' <&3"]
ENTRYPOINT ["/opt/anvilfit/bin/server"]
