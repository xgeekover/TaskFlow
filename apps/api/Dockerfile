# =============================================================================
# TaskFlow API 이미지 (P8-T14) — 멀티 스테이지: 래퍼 ./gradlew bootJar → JRE 21 실행
#
#   docker build -f apps/api/Dockerfile -t taskflow-api:<태그> .      # 컨텍스트 = 저장소 루트
#
# - 설정은 실행할 때 환경 변수로만 준다(D-036). 이미지에는 비밀·접속 정보가 없고, 비밀이 아닌 기본값
#   SPRING_PROFILES_ACTIVE=prod 와 JVM 메모리 옵션만 있다. prod 프로필에서는 ProductionSettingsInitializer 가
#   TASKFLOW_DB_*(DB TLS 의 TASKFLOW_DB_SSL_MODE·TASKFLOW_DB_SSL_CA 포함)·TASKFLOW_MAIL_*·TASKFLOW_APP_BASE_URL·
#   TASKFLOW_STORAGE_DIR·TASKFLOW_TRUSTED_PROXIES 가 빠지거나 비면 이름을 모두 알려 주고 기동을 거부한다(신뢰 프록시
#   대역은 CIDR 목록이 아니어도 거부 — P8-FIX-B2) — 개발 기본값(공개된 개발 비밀번호, Secure 꺼진 쿠키)으로 뜨는 일이 없다.
# - 기반 이미지는 정확한 태그 + 다이제스트(OCI index — amd64·arm64)로 고정한다(D-002 원칙). 태그만 바꾸지 말고
#   레지스트리에서 다이제스트를 다시 조회해 둘을 함께 바꾼다(`docker buildx imagetools inspect <이미지>:<태그>`).
# - JVM 옵션(P8-FIX-B5 ⑦)은 인자 파일 /opt/taskflow/jvm.options 에 있고 ENTRYPOINT 가 `java @/opt/taskflow/jvm.options` 로 읽는다.
#   환경 변수로 주지 않는 이유: java 런처는 JDK_JAVA_OPTIONS 가 있으면(빈 값이어도) 표준 오류에 "NOTE: Picked up JDK_JAVA_OPTIONS: …",
#   JVM 은 JAVA_TOOL_OPTIONS 가 있으면 "Picked up JAVA_TOOL_OPTIONS: …" 를 먼저 찍어 로그 첫 줄이 JSON 이 아니게 된다(21.0.13 확인).
#   바꾸는 법(운영자):
#     ① 파일째 바꾼다 — `docker run -v /경로/jvm.options:/opt/taskflow/jvm.options:ro …`(compose 는 같은 자리에 읽기 전용 바인드).
#        한 줄에 옵션 하나, 기본 내용은 아래 RUN 줄의 두 옵션이다.
#     ② 옵션을 더하기만 할 때는 JDK_JAVA_OPTIONS 도 된다 — 단 NOTE 한 줄이 다시 생기고, 같은 옵션은 뒤에 오는 인자 파일이 이긴다
#        (JDK_JAVA_OPTIONS=-XX:MaxRAMPercentage=50 이어도 75 — 확인). 값을 바꾸려면 ①.
#     ③ 명령 전체는 `docker run --entrypoint …`(그때는 /__cacert_entrypoint.sh 를 앞에 두어야 USE_SYSTEM_CA_CERTS 가 동작한다).
#   USE_SYSTEM_CA_CERTS 를 켜면 기반 이미지 진입점이 자기 안내 줄("Using a temporary truststore …"·keytool 출력)을 찍고
#   JAVA_TOOL_OPTIONS(신뢰 저장소)를 내보내 JVM 의 "Picked up JAVA_TOOL_OPTIONS" 줄도 생긴다 — 그때는 첫 줄들이 JSON 이 아니다
#   (기반 이미지 동작, 확인. 이 이미지의 기본 실행·compose 는 켜지 않는다).
# =============================================================================

# --- 빌드: JDK 21 + Gradle 래퍼 ----------------------------------------------------------
# 빌드 JVM 이 Java 21 이라 toolchain(languageVersion 21)은 현재 JVM 을 쓰고 JDK 를 내려받지 않는다.
FROM eclipse-temurin:21.0.13_9-jdk-resolute@sha256:7d760d0aecb9f6dc319583802bdb32ed55234e6c79a0e8ae56077ec4da382f22 AS build

WORKDIR /workspace/apps/api

# 빌드 스크립트·래퍼를 소스보다 먼저 복사한다 — 소스만 바뀌면 이 층은 재사용된다.
# 래퍼는 gradle-wrapper.properties 의 distributionSha256Sum 으로 배포본을 검증한다.
COPY apps/api/gradlew apps/api/build.gradle apps/api/settings.gradle ./
COPY apps/api/gradle/ ./gradle/

# bootJar 에는 main 소스만 필요하다. 테스트(src/test)와 테스트가 읽는 정본 파일(contracts/·deploy/)은 이미지 빌드에서
# 쓰지 않는다 — 테스트는 CI·로컬의 ./gradlew build 가 돌린다(이미지 빌드에서 테스트를 다시 돌리지 않는다).
COPY apps/api/src/main/ ./src/main/

# ~/.gradle(래퍼 배포본·의존성 캐시)은 BuildKit 캐시 마운트 — 다음 빌드가 다시 내려받지 않고, 캐시 내용은 이미지 층에 남지 않는다.
# 실행할 jar 는 boot jar 하나다(-plain.jar 제외 — CI 의 E2E jar 선택 규칙과 같다). 정확히 하나가 아니면 빌드를 실패시킨다.
RUN --mount=type=cache,id=taskflow-api-gradle,target=/root/.gradle,sharing=locked \
    ./gradlew --no-daemon --console=plain bootJar \
 && jars="$(find build/libs -maxdepth 1 -type f -name '*.jar' ! -name '*-plain.jar')" \
 && test "$(printf '%s\n' "$jars" | grep -c .)" -eq 1 \
 && cp "$jars" /workspace/taskflow-api.jar

# --- 실행: JRE 21 (javac·Gradle·소스 없음) --------------------------------------------------
FROM eclipse-temurin:21.0.13_9-jre-resolute@sha256:f8622d0220c9e218d7a33f24a7b9e1ad6bc726085f8b0ae74e1adf85f67f05c4

# 전용 비루트 사용자(uid/gid 10001 — 숫자로 고정해 오케스트레이터의 runAsNonRoot 검사가 확인할 수 있게).
# 첨부 저장 디렉터리는 이 사용자만 쓸 수 있다. 운영에서는 TASKFLOW_STORAGE_DIR=/var/lib/taskflow/attachments 로 가리키고
# 그 자리에 영속 볼륨을 마운트한다(P8-T15 compose). 경로를 이미지 ENV 로 굽지 않는다 — 설정은 실행 환경이 준다.
# VOLUME 은 선언하지 않는다: 실제 경로는 TASKFLOW_STORAGE_DIR 이 정하고, VOLUME 은 실행마다 이름 없는 볼륨을 남긴다.
# 그 밖의 쓰기는 /tmp(multipart 임시 파일·Tomcat 작업 디렉터리)뿐이고 로그는 stdout/stderr 다.
RUN groupadd --gid 10001 taskflow \
 && useradd --uid 10001 --gid 10001 --no-create-home --home-dir /nonexistent --shell /usr/sbin/nologin --no-log-init taskflow \
 && install -d -o 10001 -g 10001 -m 0750 /var/lib/taskflow /var/lib/taskflow/attachments

WORKDIR /opt/taskflow

# JVM 옵션 인자 파일(P8-FIX-B5 ⑦ — 머리 주석: 왜 환경 변수가 아닌가·바꾸는 법). root 소유 0644 — 앱 사용자는 읽기만 한다.
#  -XX:MaxRAMPercentage=75.0   : 힙 상한 = 컨테이너 메모리 한도의 75 %
#  -XX:+ExitOnOutOfMemoryError : 메모리 부족이면 멈춘 채 남지 않고 종료(재시작은 오케스트레이터)
RUN printf '%s\n' '-XX:MaxRAMPercentage=75.0' '-XX:+ExitOnOutOfMemoryError' > /opt/taskflow/jvm.options \
 && chmod 0644 /opt/taskflow/jvm.options

# jar 는 root 소유(0644) — 앱 사용자는 읽기만 한다.
COPY --from=build /workspace/taskflow-api.jar /opt/taskflow/taskflow-api.jar

USER 10001:10001

# 비밀이 아닌 기본값만(Queen 결정 A1) — 실행할 때 덮어쓸 수 있다. JVM 옵션은 환경 변수가 아니라 인자 파일이다(머리 주석 — P8-FIX-B5 ⑦).
#  - SPRING_PROFILES_ACTIVE=prod : 운영 프로필 — 필수 변수 검사, 세션 쿠키 항상 Secure(application-prod.yml)
ENV SPRING_PROFILES_ACTIVE=prod

# SERVER_PORT 기본값(application.yml) — 바꾸면 헬스체크도 같은 변수를 따른다.
EXPOSE 8090

# /actuator/health(DB 포함 — D-033)가 UP 일 때만 성공. DOWN 은 503 이라 curl -f 가 실패하고, 본문의 UP 도 확인한다.
# start-period 는 빈 DB 에 Flyway V1~V10 적용 + JVM 기동을 덮는다(실측은 P8-T14 진행 기록). 그동안은 start-interval 간격으로 확인한다.
HEALTHCHECK --interval=30s --timeout=5s --start-period=120s --start-interval=3s --retries=3 \
    CMD curl -fsS --max-time 4 "http://127.0.0.1:${SERVER_PORT:-8090}/actuator/health" | grep -q '"status":"UP"'

# exec 형식 — 기반 이미지 진입점(USE_SYSTEM_CA_CERTS 를 주면 /certificates 의 CA 를 JVM 신뢰 저장소에 더한다 — 비루트는
# 임시 저장소)이 마지막에 exec 하므로 java 가 PID 1 이 되어 SIGTERM 을 직접 받는다(Spring Boot 정상 종료). JVM 옵션은 인자 파일(@).
ENTRYPOINT ["/__cacert_entrypoint.sh", "java", "@/opt/taskflow/jvm.options", "-jar", "/opt/taskflow/taskflow-api.jar"]
