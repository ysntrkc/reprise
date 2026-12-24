# Split from `build` below so that CI can cache this stage and only this stage. The two halves
# behave completely differently in a cache: everything here is keyed on the POMs, so it stays
# byte-identical until a dependency actually changes, and a cache entry for it is written once
# and then reused. The `package` half below is keyed on sources, and its output — a Spring Boot
# fat jar, which is not byte-reproducible — differs on every single build, so caching it wrote
# ~185 MB that nothing could ever reuse. `.github/workflows/ci.yml` caches `deps` alone; see
# "Actions storage budget" in docs/reprise-cicd.md for what that cost when it did not.
FROM maven:3.9-eclipse-temurin-25 AS deps
# Maven Central answers 429 to a runner whose shared address is over its limit. Maven retries
# that, but its default of 3 gives up after 30 seconds, which failed `build` twice in a row. The
# wait grows by 5 seconds each time, so 10 retries hold on for about four and a half minutes.
ENV MAVEN_ARGS="-Daether.connector.http.retryHandler.count=10"
WORKDIR /src
COPY pom.xml ./
COPY api/pom.xml api/
COPY config config
RUN mvn -B -pl api -am dependency:go-offline

FROM deps AS build
COPY api/src api/src
RUN mvn -B -pl api -am package -DskipTests

FROM eclipse-temurin:25-jre-alpine AS runtime
# The base image lags its own distribution's security updates by however long it is between
# publishes, so the scan job fails on OS packages that Alpine has already fixed and this image
# has not yet picked up. Upgrading at build time takes those fixes without waiting for a new
# base tag. Kept in the same layer as the user creation so the image gains no layer for it.
#
# This only works if the layer actually runs. A build cache keyed on the base digest and this
# command string will reuse it indefinitely — both are unchanged by a new CVE — so the upgrade
# stops happening exactly when it is needed, with nothing in the build output saying so beyond
# the word CACHED. `.github/workflows/ci.yml` therefore passes `no-cache-filters: runtime`.
# Any other pipeline building this file owes the same exclusion.
RUN apk upgrade --no-cache && addgroup -S app && adduser -S app -G app
WORKDIR /app
COPY --from=build /src/api/target/*.jar app.jar
RUN mkdir -p /app/data/exports /app/data/media && chown -R app:app /app
USER app
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
  CMD wget -qO- http://localhost:8080/actuator/health/readiness | grep -q UP || exit 1
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-jar","/app/app.jar"]
