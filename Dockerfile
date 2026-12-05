# SPDX-License-Identifier: AGPL-3.0-or-later
FROM eclipse-temurin:17-jdk AS build
WORKDIR /src
COPY . .
RUN ./gradlew --no-daemon :server:installDist -x test

FROM eclipse-temurin:17-jre
RUN useradd --system --uid 10001 anvilfit
COPY --from=build /src/server/build/install/server /opt/anvilfit
USER anvilfit
EXPOSE 8080
ENTRYPOINT ["/opt/anvilfit/bin/server"]
