# AGENTS.md

Spring Boot 4 (parent 4.2.1) reactive backend on **Java 25** (enforced by the maven-enforcer plugin).
Single Maven module, package `guru.springframework.spring6reactivemongo`. It is an OAuth2 JWT
resource server exposing a reactive REST API backed by MongoDB (Reactive Mongo), packaged as Docker
image and Helm chart.

## Build & test commands

- Full build: `./mvnw clean verify` — format checks, unit (`*Test`, surefire) + IT (`*IT`, failsafe)
  tests, Helm lint/template, `spring-boot:start`/`stop` app boot and OpenAPI generation
  (`springdoc-openapi-maven-plugin`). `./mvnw verify` also runs the unit tests.
- Unit tests only: `./mvnw test`. Single test: `./mvnw test -Dtest=BeerRestTest#methodName`.
- `./mvnw clean install` additionally builds the Docker image and packages the Helm chart into
  `target/helm/repo/`. Skip the Docker build with `-Dskip.docker.build=true` /
  `-Dskip.start.stop.springboot=true` (also skips the spring-boot app boot and the springdoc OpenAPI
  generation that depends on it).
- Start locally: `./mvnw spring-boot:run` (app on `:8083`, requires auth-server on `:9000`).

After changing code, always verify: run the relevant Maven goal above and report its output
(evidence, not just "done").

## Sandbox build quirk (background)

This sandbox mounts the repo via filesystem passthrough, which blocks symlinks — Spotless's
`npm install` (prettier) would fail with `EPERM` unless npm skips bin links. The sandbox kit sets
`npm_config_bin_links=false` globally (`spec.yaml` → `environment.variables`), so no manual export
is needed here. On a normal host (Windows/CI) this does not apply either.

## Formatting is enforced (fails the `validate` phase)

- Java: Spring Java Format → fix with `./mvnw spring-javaformat:apply`.
- Everything else (pom.xml, `**/*.md`, json, `src/main/resources/application*.yaml`, `**/*.sh`):
  Spotless → fix with `./mvnw spotless:apply`.
- Spotless flexmark also formats markdown, so this file and any `.md` edits must stay flexmark-clean;
  run `./mvnw spotless:apply` after editing markdown.

## External dependency gotcha

- The auth-server (`spring-6-auth-server`) is resolved from the auth-server project's GitHub Packages
  (`maven.pkg.github.com`) / Helm repo (`repo.repsy.io/user08694146/helm-dboeckli`). Without a PAT in
  `~/.m2/settings.xml` (server id `github`) the build cannot resolve the snapshot dependency.

## Test conventions

- Naming matters: `*Test` = unit (surefire), `*IT` = integration (failsafe). A `*Test` class will
  not run during `verify`'s failsafe phase and vice versa.
- Unit tests (`*Test`) do not start containers.
- Integration tests (`*IT`) use Testcontainers for MongoDB (`TestMongoDockerContainer`, `mongo:9.0.9`)
  and the auth server (`AuthServerDockerContainer`, `MongoExtension`).
  `Spring6ReactiveMongoApplicationComposeIT` starts `compose.yaml` via Testcontainers `ComposeContainer`
  (dynamic host ports, own compose project); the existing Testcontainers tests remain unchanged.
  Docker is required for `verify`.
- `compose.yaml` keeps the dev defaults (`MONGODB_HOST_PORT=27018`, `AUTH_SERVER_HOST_PORT=9000`).
  The Maven `spring-boot:start`/`stop` execution keeps using `compose.yaml` via
  `spring.docker.compose.*` (profile `docker-with-compose`) for the app boot and `springdoc-openapi`
  generation. No test uses `spring.docker.compose.*`.
- Assertions are reactive (WebTestClient / StepVerifier); do not block reactor chains.

## Architecture

- Layered reactive flow: `web/rest` (router/handler) → `service` → `repository` (reactive Mongo).
- Bootstrap data in `bootstrap/`, health indicators in `config/health/`.
- The app is an OAuth2 JWT resource server; issuer URI `http://localhost:9000`.

## Helm / Deploy

- Chart in `helm-charts/`, packaged to `target/helm/repo/<artifactId>-chart-<version>.tgz`, release
  name = chart dir name, namespace `spring-6-reactive-mongo`.
- CI (`.github/workflows/`): `maven-build.yml` builds + deploys snapshots and triggers
  `deploy-and-test-cluster.yml` (in-cluster, using the auth-server chart from Repro).
- CI pins Helm `v4.3.3` via `azure/setup-helm@v5.1.0` before the first Helm call (runner default is
  Helm 3). The sandbox kit ships Helm 4 as `helm`, so `-Dhelm.executable=helm4` is no longer needed.
- Dependency updates are managed via `.github/dependabot.yml` and `.github/renovate.json`; validate
  changes with `renovate-config-validator`.