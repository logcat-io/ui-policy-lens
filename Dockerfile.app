# syntax=docker/dockerfile:1
# 앱 이미지. 선행: e1/codegen.sh (jOOQ 생성물 + manifest). 빌드: e1/build.sh
ARG NODE_IMAGE=node:22-bookworm-slim@sha256:be979e5523c76fa4d5ca4ebd3099078f220aa47ec39c48ad5b5df9314debd6eb
ARG JDK_IMAGE=eclipse-temurin:21-jdk-noble@sha256:43151467884a80872f6b3683c08969a8d07188ce3d0c357da52bb7e931c350c1
ARG JRE_IMAGE=eclipse-temurin:21-jre-noble@sha256:d8c4be3c3bfbb003cf84ce7ad32dd73533cee8f21bd8a0a1f9a38eaddcdfd443

FROM ${NODE_IMAGE} AS frontend
WORKDIR /w
COPY package.json package-lock.json ./
COPY frontend/package.json frontend/
COPY runner/package.json runner/
RUN npm ci --workspace frontend --include-workspace-root
COPY tsconfig.base.json ./
COPY frontend frontend
RUN npm run build -w frontend

FROM ${JDK_IMAGE} AS jvm
ARG BUILD_SHA=unknown
WORKDIR /w
COPY gradlew settings.gradle.kts ./
COPY gradle gradle
COPY backend/build.gradle.kts backend/
COPY backend/src/main backend/src/main
COPY backend/src/codegen backend/src/codegen
COPY e1/lib.sh e1/verify-codegen.sh e1/
COPY e1/generated e1/generated
# Docker daemon 없이 빌드한다. 생성물이 migration·codegen 소스와 짝이 아니면 여기서 실패한다.
RUN sh e1/verify-codegen.sh
COPY --from=frontend /w/frontend/dist frontend/dist
RUN ./gradlew :backend:bootJar --no-daemon -q -PjooqPregenerated=/w/e1/generated/jooq -PlensBuildSha=${BUILD_SHA}

FROM ${JRE_IMAGE} AS runtime
RUN groupadd --system --gid 10001 lens && useradd --system --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin lens
COPY --from=jvm /w/backend/build/libs/app.jar /app/app.jar
USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8060 8061
# exec 형식: Java가 PID 1이라 SIGTERM을 직접 받는다.
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
