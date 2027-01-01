# Built from the root of the project, which is what docker compose does:
#   docker build -f simulator/Dockerfile .

# The web panel.
FROM node:22.23.1-alpine3.23@sha256:8516dce0483394d5708d4b2ee6cacb79fb1d617ea4e2787c2120bcca92ce372e AS ui
WORKDIR /ui
COPY simulator/ui/package.json simulator/ui/package-lock.json ./
RUN --mount=type=cache,id=industrial-lab-npm,target=/root/.npm,sharing=locked \
    npm ci --no-audit --no-fund
COPY simulator/ui ./
RUN npm run build

# The jar with the panel inside, split into layers. Tests run outside, with scripts/mvn.sh verify.
# The cache of Maven is locked so that the three applications do not compile at the same time.
FROM maven:3.9.16-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build
WORKDIR /src
COPY pom.xml ./
COPY simulator/pom.xml simulator/
COPY gateway/pom.xml gateway/
COPY alarms/pom.xml alarms/
COPY simulator/src/main simulator/src/main
COPY --from=ui /ui/dist simulator/ui/dist
RUN --mount=type=cache,id=industrial-lab-m2,target=/root/.m2,sharing=locked \
    MAVEN_OPTS=-Xmx512m mvn --batch-mode --no-transfer-progress -pl simulator -am package \
      -Dmaven.test.skip=true \
    && cp simulator/target/simulator-*.jar /src/app.jar \
    && java -Djarmode=tools -jar /src/app.jar extract --layers --destination /src/extracted

FROM eclipse-temurin:21.0.12_8-jre-alpine@sha256:1a29e1fe337eb28b5bec30f0ee8ed29f0ff80ab6f75dcf9313efe82911065a52
# /app/data is where a volume goes: a new named volume takes its owner from here.
RUN addgroup -S -g 10001 app && adduser -S -D -H -u 10001 -G app app \
    && mkdir -p /app/data && chown app:app /app/data
WORKDIR /app
COPY --from=build /src/extracted/dependencies/ ./
COPY --from=build /src/extracted/spring-boot-loader/ ./
COPY --from=build /src/extracted/snapshot-dependencies/ ./
COPY --from=build /src/extracted/application/ ./
USER 10001:10001
# It listens on 127.0.0.1 unless told otherwise; compose.yaml does, to be reached from outside.
EXPOSE 8091 4840 5020
HEALTHCHECK --interval=5s --timeout=3s --start-period=60s --start-interval=1s --retries=3 \
    CMD wget -q -O /dev/null http://127.0.0.1:8091/actuator/health || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=50", "-XX:+ExitOnOutOfMemoryError", "-jar", "app.jar"]
