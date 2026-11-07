# =============================================================================
# TaskFlow web 이미지 (P8-T14) — 멀티 스테이지: Node 24 `npm ci && npm run build` → 비루트 nginx
#
#   docker build -f apps/web/Dockerfile -t taskflow-web:<태그> .      # 컨텍스트 = 저장소 루트
#
# - nginx 가 dist 만 제공하고 /api/ 를 api 컨테이너(docker 네트워크 이름 api:8090)로 넘긴다 — 설정은
#   deploy/docker/web/nginx.conf. 브라우저는 상대 경로 /api/v1 만 부르므로 번들에 API 주소가 들어가지 않는다.
# - 이미지에 비밀·환경별 설정이 없다. 기반 이미지는 정확한 태그 + 다이제스트(OCI index — amd64·arm64)로 고정한다
#   (D-002 원칙 — 바꿀 때는 `docker buildx imagetools inspect <이미지>:<태그>` 로 다시 조회해 함께 바꾼다).
# =============================================================================

# --- 빌드: Node 24 (engines ^24.0.0) -----------------------------------------------------------
FROM node:24.22.2-trixie-slim@sha256:0820eaa85e07d0490446dd01d14707e17e6108a36988cf374899cd057eb3812d AS build

# 빌드 중 npm 의 감사·후원·업데이트 확인 요청을 끈다(빌드 결과와 무관한 네트워크 호출). 빌드 스테이지에만 있다.
ENV NPM_CONFIG_AUDIT=false \
    NPM_CONFIG_FUND=false \
    NPM_CONFIG_UPDATE_NOTIFIER=false

WORKDIR /workspace/apps/web

# 의존성 입력을 소스보다 먼저 복사한다 — lockfile 이 그대로면 npm ci 층은 재사용된다.
# .npmrc(save-exact)도 lockfile 과 같은 층이다. ~/.npm 은 BuildKit 캐시 마운트(이미지 층에 남지 않는다).
COPY apps/web/package.json apps/web/package-lock.json apps/web/.npmrc ./
RUN --mount=type=cache,id=taskflow-web-npm,target=/root/.npm,sharing=locked \
    npm ci

# prebuild(gen:api)가 ../../contracts/openapi.yaml 을 읽는다 — 저장소와 같은 상대 위치에 둔다.
COPY contracts/openapi.yaml /workspace/contracts/openapi.yaml

# 나머지 전부(src·tests·e2e·public·index.html·tsconfig*.json·vite.config.ts·playwright.config.ts·eslint.config.js):
# `tsc -b` 가 tsconfig.app/test/node 참조로 테스트·E2E·설정 파일까지 타입 검사하므로 하나라도 빠지면 컨테이너 빌드만 실패한다.
# node_modules·dist·생성물(src/api/generated)·tsbuildinfo 는 .dockerignore 가 뺀다.
COPY apps/web/ ./

RUN npm run build

# --- 실행: nginx stable (비루트 101) ---------------------------------------------------------
FROM nginx:1.30.6-alpine3.24-slim@sha256:f65ed258206d1eb6c4eb6141111715a2cf94ac0a4ec9675fc2da186f7aadb163

# 기본 사이트 설정·예제 페이지를 지운다 — 우리 nginx.conf 는 conf.d 를 include 하지 않지만 다른 설정이 이미지에 남지 않게.
RUN rm -f /etc/nginx/conf.d/default.conf \
 && rm -rf /usr/share/nginx/html

COPY deploy/docker/web/nginx.conf /etc/nginx/nginx.conf
COPY deploy/docker/web/static-headers.conf /etc/nginx/taskflow/static-headers.conf

# dist 만 복사한다(node_modules·소스·node 바이너리 없음). root 소유 — nginx 사용자는 읽기만 한다.
COPY --from=build /workspace/apps/web/dist/ /usr/share/nginx/taskflow/

# 기반 이미지의 nginx 사용자(uid/gid 101). master·worker 모두 이 사용자로 돈다.
USER 101:101

# 비특권 포트(nginx.conf `listen 8080`). 기반 이미지의 EXPOSE 80 은 상속돼 지울 수 없지만 80 에서는 듣지 않는다.
EXPOSE 8080

# nginx 자신만 확인한다(/healthz 는 nginx 가 바로 답한다 — api 에 의존하지 않음). busybox wget 은 기반 이미지에 있다.
HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --start-interval=1s --retries=3 \
    CMD wget -q -T 2 -O /dev/null http://127.0.0.1:8080/healthz || exit 1

# 기반 이미지 진입점(/docker-entrypoint.sh — conf.d 템플릿·IPv6 수신 설정을 고쳐 쓰는 스크립트)을 거치지 않고 nginx 를 바로
# 실행한다(PID 1 = nginx master). 정지 신호는 기반 이미지의 STOPSIGNAL SIGQUIT(요청을 마치고 종료)를 그대로 쓴다.
ENTRYPOINT ["nginx", "-g", "daemon off;"]
