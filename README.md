# TaskPilot

[![CI](https://github.com/nergis-ozo/taskpilot/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/nergis-ozo/taskpilot/actions/workflows/ci.yml?query=branch%3Amain)

TaskPilot is an AI-assisted software development portfolio project: a Spring Boot REST API for **users**, **projects** and **tasks**, built with Claude Code under explicit project rules, guardrails and human approval.

## What This Project Demonstrates

- **Governed AI-assisted workflow** – Claude Code works under the project rules in [`CLAUDE.md`](CLAUDE.md) (architecture, API, domain, database, testing, security and Git rules).
- **Architecture guardrails in CI** – 12 ArchUnit rules enforce the layered architecture and run in every GitHub Actions build.
- **Custom subagents and skills** – dedicated review and documentation subagents (`.claude/agents/`) and reusable workflow checklists (`.claude/skills/`).
- **Tool permission rules** – `.claude/settings.json` allows read-only Git commands, asks before state-changing Git commands and denies destructive commands and `.env` access.
- **Automated testing** – unit, web-slice, JPA, Testcontainers integration and architecture tests; the last verified local full build ran 665 test executions without failures.
- **Human approval** – the developer approves every commit, every push and all significant decisions.

## AI-Assisted Development Workflow

Each development step follows the same sequence:

1. **Planning** – The developer defines the step and its acceptance criteria. The agent inspects the relevant project files before changing anything and asks when domain rules are unclear or contradictory (`CLAUDE.md`, sections 6 and 11).
2. **Refinement** – The plan is reviewed and refined with the developer before implementation. Significant architectural changes need developer approval.
3. **Implementation** – The agent follows the checklists of the `spring-boot-rest-api` and `java-testing` skills.
4. **Testing** – The agent runs the full build, `./mvnw clean verify`, including the ArchUnit checks, and reports the actual results.
5. **Subagent review** – After the full build passes, the `security-reviewer` and `test-reviewer` subagents review the change.
6. **Human approval** – The developer reviews the Git diff and approves each commit and each push. Final approval belongs to the developer.

`CLAUDE.md` also requires developer approval for destructive database operations (section 7) and asks the agent not to invent business rules, to report missing or conflicting context, and to report incomplete work and risks (sections 6 and 11).

### Architecture Violation Experiment

To verify the CI guardrail, a temporary commit on a separate branch (`feature/ci-negative-architecture`) added a `TaskController` method that depended on `TaskRepository`. This violates the layer rules: controllers must not access repositories. The GitHub Actions CI pipeline failed on this commit, as intended. The experiment branch was then discarded and was not merged.

### Custom Subagents

Defined in `.claude/agents/`:

| Name | Role | Tools |
|---|---|---|
| `security-reviewer` | Reviews validation, uniqueness handling, exception handling, sensitive-data exposure and logging after the full build passes | Read, Grep, Glob |
| `test-reviewer` | Reviews acceptance-criteria coverage, positive and negative scenarios, edge cases, concurrency and regression risks after the full build passes | Read, Grep, Glob |
| `documentation-writer` | Writes and updates this README from the actual code and configuration | Read, Grep, Glob, Write, Edit |
| `postman-collection-writer` | Writes and updates the Postman collection from the actual controllers and DTOs | Read, Grep, Glob, Write, Edit |

- `security-reviewer` and `test-reviewer` are read-only, and this is **technically enforced** by their configured tool list: they have no Write or Edit tool.
- `documentation-writer` and `postman-collection-writer` have Write and Edit. Their single-file ownership (`README.md`, respectively `postman/TaskPilot.postman_collection.json`) is **instruction-based**: it is defined in their agent prompts, not enforced by the tool configuration.
- None of the subagents has a shell tool, so none has shell or Git access.

### Custom Skills

Defined in `.claude/skills/`:

- `spring-boot-rest-api` – workflow and checklist for adding or changing a REST resource (contract table, record DTOs with Bean Validation, mapper, transactional service, thin controller, fetching, errors, pagination, architecture checks).
- `java-testing` – workflow and checklist for JUnit Jupiter, Mockito, web and database slice and Testcontainers tests (scenario matrix, assertion quality, safe database cleanup, RED/GREEN, regression comparison, negative verification).

### Tool Permissions

`.claude/settings.json` defines the rules for both Bash and PowerShell:

- **Allowed without asking:** read-only Git commands such as `git status`, `git diff --name-only`, `git log --oneline -5`.
- **Ask first:** `git add`, `git commit`, `git push`, `git reset`, `git rm`, `git mv`.
- **Denied:** reading or editing `.env` files; force or destructive pushes and pushes to `main`; amending or skipping hooks on commits; hard reset, restore, checkout, clean, rebase and branch deletion; `docker compose down -v`, Docker volume/system prune; direct `mysql` access, including through `docker compose exec mysql`.

These are pattern-based permission rules that act as guardrails, not absolute guarantees.

## Architecture

TaskPilot follows a layered architecture (see `CLAUDE.md`, section 3):

- Controllers delegate business logic to services and never access repositories directly.
- Services hold the business logic and must not depend on controllers.
- Repositories handle data access and must not depend on services or controllers.
- No circular dependencies; constructor injection is preferred.
- DTOs are used for requests and responses; JPA entities are never exposed.
- Exception handling is centralized.

### Package layout

```
src/main/java/com/taskpilot/
├── TaskPilotApplication.java
├── controller/   REST controllers (UserController, ProjectController, TaskController)
├── service/      Business logic and transactions (UserService, ProjectService, TaskService, PageRequests)
├── repository/   Spring Data JPA repositories
├── domain/       JPA entities (BaseEntity, User, Project, Task) and TaskStatus
├── dto/          Request/response records, PageResponse, summaries, custom deserializers
├── mapper/       Entity-to-DTO mappers
└── exception/    GlobalExceptionHandler and application exceptions
src/main/resources/
├── application.yml
└── db/migration/ Flyway scripts V1-V3
```

### Architecture tests

`src/test/java/com/taskpilot/architecture/ArchitectureTests.java` enforces 12 ArchUnit rules on the production classes:

1. Every class is `TaskPilotApplication` or lives in one of the approved packages (`controller`, `service`, `repository`, `domain`, `dto`, `mapper`, `exception`); nested packages need developer approval.
2. First-level packages are free of cycles.
3. No field injection (`@Autowired`, `@Value`, `@Resource`, `@Inject` on fields).
4. `@Transactional` (Spring or Jakarta) is declared only in the `service` package.
5. `domain` does not depend on `dto`, `service`, `controller`, `mapper` or `repository`.
6. `@Entity` and `@MappedSuperclass` types reside in `domain`.
7. Spring Data repositories and `@Repository` classes reside in `repository`.
8. `@ControllerAdvice` classes reside in `exception`.
9. `dto` does not depend on any other project package.
10. Layer access: Controller is accessed by no layer; Service only by Controller; Repository and Mapper only by Service; Domain only by Service, Repository and Mapper; Dto only by Controller, Service and Mapper; Exception only by Service and Controller.
11. Controllers do not depend on `domain`, `repository`, `mapper`, `jakarta.persistence`, `org.springframework.data` or `org.springframework.jdbc`.
12. `@Controller`-annotated classes reside in `controller`.

## Testing and CI

Run the full build with all tests and the architecture checks:

```bash
./mvnw clean verify        # Windows: mvnw.cmd clean verify
```

Docker must be running: database tests start a `mysql:8.4` container through Testcontainers (`TestcontainersConfiguration`, `@ServiceConnection`), so they do not need `DB_*` variables.

Test suites under `src/test/java/com/taskpilot/`:

- `service/` – unit tests with JUnit Jupiter and Mockito, plus paging and query-count tests.
- `controller/` – web-slice tests for the three controllers.
- `repository/`, `domain/` – JPA and entity mapping/persistence tests.
- `integration/` – end-to-end API tests against MySQL, including email-uniqueness concurrency tests.
- `exception/`, `dto/` – error handling, page response and deserializer tests.
- `architecture/` – the ArchUnit rules described above.
- Root package – application context, database schema and strict Jackson mode tests.

### Results

Last verified local full build: 665 test executions, 0 failures, 0 errors, 0 skipped, including 12 ArchUnit architecture checks.

The number counts test executions as reported by the build, not test methods: each case of a parameterized test and each repetition is counted separately, so the number is higher than the number of test methods.

### GitHub Actions

`.github/workflows/ci.yml` runs on pushes to `main` and `feature/**` and on pull requests to `main`:

- Runs on `ubuntu-24.04` with Temurin JDK 21 and the Maven cache, using pinned action commit SHAs, `contents: read` permissions and a 20-minute timeout.
- Removes cached Maven distributions so that the wrapper re-checks the distribution SHA-256.
- Runs `./mvnw --batch-mode --no-transfer-progress --strict-checksums clean verify`, which includes the ArchUnit architecture checks.
- Uploads `target/surefire-reports/` as an artifact (kept 7 days) when the build fails.

## Technology Stack

| Component | Version / detail | Source |
|---|---|---|
| Java | 21 | `pom.xml` (`java.version`) |
| Spring Boot | 4.1.3 (`spring-boot-starter-parent`) | `pom.xml` |
| Web | Spring Web MVC, Bean Validation | `pom.xml` |
| Persistence | Spring Data JPA / Hibernate (`ddl-auto: validate`, `open-in-view: false`, JDBC time zone UTC) | `pom.xml`, `application.yml` |
| Schema migrations | Flyway with `flyway-mysql`, scripts in `src/main/resources/db/migration` (`V1__create_users`, `V2__create_projects`, `V3__create_tasks`) | `pom.xml` |
| Database | MySQL 8.4 (`mysql:8.4` image), MySQL Connector/J | `docker-compose.yml`, `pom.xml` |
| Build | Maven Wrapper 3.3.4, Maven 3.10.2 (distribution SHA-256 pinned) | `.mvn/wrapper/maven-wrapper.properties` |
| Tests | JUnit Jupiter, Mockito (Spring Boot-managed), Testcontainers (MySQL), ArchUnit 1.5.1 | `pom.xml` |
| Container | Docker multi-stage image (Eclipse Temurin 21), Docker Compose | `Dockerfile`, `docker-compose.yml` |
| CI | GitHub Actions | `.github/workflows/ci.yml` |

Other runtime behaviour set in `application.yml`:

- Unknown JSON properties in request bodies are rejected (`fail-on-unknown-properties: true`).
- API messages, including validation messages, are always English (fixed locale `en`).
- Hibernate JDBC error messages are not logged at WARN, because they can contain rejected values.

## Prerequisites and Environment Variables

Prerequisites:

- JDK 21 (only needed to build and run outside Docker; the Maven Wrapper downloads Maven).
- Docker with Docker Compose (needed for the Compose stack and for the Testcontainers-based tests).

Application variables (read by `src/main/resources/application.yml`; there are **no defaults**):

| Variable | Purpose |
|---|---|
| `DB_URL` | JDBC URL of the MySQL database |
| `DB_USERNAME` | Database user of the application |
| `DB_PASSWORD` | Password of that database user |

Docker Compose variables (supplied through a local, uncommitted `.env` file; `.env` and `.env.*` are listed in `.gitignore` and excluded from the Docker build context):

| Variable | Purpose |
|---|---|
| `MYSQL_ROOT_PASSWORD` | Root password of the MySQL container |
| `MYSQL_PASSWORD` | Password of the `taskpilot_user` database user; also passed to the app as `DB_PASSWORD` (Compose fails if it is not set) |

Never commit credentials. Do not put secret values in this README, in `application.yml` or in `docker-compose.yml`.

## Startup

### Docker Compose (database and application)

1. Create a `.env` file in the repository root that defines `MYSQL_ROOT_PASSWORD` and `MYSQL_PASSWORD`.
2. Build and start the stack:

   ```bash
   docker compose up --build
   ```

What `docker-compose.yml` sets up:

- `mysql` service: `mysql:8.4`, database `taskpilot_db`, user `taskpilot_user`, published on `127.0.0.1:3306`, data in the named volume `taskpilot-mysql-data`, with a `mysqladmin ping` healthcheck. The healthcheck only shows that the server accepts TCP connections.
- `app` service: image `taskpilot-app:local` built from `Dockerfile`, published on `127.0.0.1:8080`, starts once `mysql` is healthy. It receives `DB_URL=jdbc:mysql://mysql:3306/taskpilot_db`, `DB_USERNAME=taskpilot_user` and `DB_PASSWORD` from `MYSQL_PASSWORD`.
- Both ports are bound to localhost only because the API has no authentication.

The `Dockerfile` is a multi-stage build. The build stage (`eclipse-temurin:21-jdk-noble`) runs the Maven Wrapper with tests skipped, because Testcontainers needs Docker; tests run in CI and with `./mvnw verify`. The runtime stage (`eclipse-temurin:21-jre-noble`) runs the JAR as the non-root user `10001:10001` and exposes port 8080. `.dockerignore` is an allow-list: only `mvnw`, `.mvn/wrapper/maven-wrapper.properties`, `pom.xml` and `src/main/` are sent to the build.

`docker compose down` stops the stack and keeps the database volume. Adding `-v` deletes the database data; the project's agent settings deny that command.

### Local run (application on the host)

1. Start a MySQL 8.4 database, for example only the Compose database service: `docker compose up -d mysql`.
2. Set `DB_URL`, `DB_USERNAME` and `DB_PASSWORD` in your shell (with the Compose database: `jdbc:mysql://localhost:3306/taskpilot_db` and user `taskpilot_user`).
3. Run the application:

   ```bash
   ./mvnw spring-boot:run        # Windows: mvnw.cmd spring-boot:run
   ```

Flyway applies the migrations at startup, and Hibernate then validates the schema (`ddl-auto: validate`).

## API Endpoint Summary

Base path: `/api/v1`. Request and response bodies are JSON. A Postman collection is available for manual exploration at [`postman/TaskPilot.postman_collection.json`](postman/TaskPilot.postman_collection.json).

### Users

| Method | Path | Body | Success |
|---|---|---|---|
| POST | `/api/v1/users` | `UserRequest` | 201 Created + relative `Location` |
| GET | `/api/v1/users?page=&size=` | – | 200, `PageResponse<UserResponse>` |
| GET | `/api/v1/users/{id}` | – | 200, `UserResponse` |
| PUT | `/api/v1/users/{id}` | `UserRequest` | 200, `UserResponse` |
| DELETE | `/api/v1/users/{id}` | – | 204 No Content |

- `UserRequest`: `name` (required, not blank, max 100), `email` (required, valid email, max 255). Values are stored exactly as submitted.
- `UserResponse`: `id`, `name`, `email`, `createdAt`, `updatedAt` (UTC).
- 409 if the email is already used by another user (on create and update, including concurrent duplicates caught by the unique constraint).
- 409 on delete if the user owns projects or is assigned to tasks.

### Projects

| Method | Path | Body | Success |
|---|---|---|---|
| POST | `/api/v1/projects` | `ProjectRequest` | 201 Created + relative `Location` |
| GET | `/api/v1/projects?page=&size=` | – | 200, `PageResponse<ProjectResponse>` |
| GET | `/api/v1/projects/{id}` | – | 200, `ProjectResponse` |
| PUT | `/api/v1/projects/{id}` | `ProjectRequest` | 200, `ProjectResponse` |
| DELETE | `/api/v1/projects/{id}` | – | 204 No Content |

- `ProjectRequest`: `name` (required, not blank, max 150), `description` (optional, max 2000; null or missing clears it), `ownerId` (required, positive, must be a JSON integer). PUT replaces all fields and can reassign the owner.
- `ProjectResponse`: `id`, `name`, `description`, `owner` (user summary), `createdAt`, `updatedAt`.
- 404 if the owner does not exist.
- 409 on delete if the project contains tasks.

### Tasks

| Method | Path | Body | Success |
|---|---|---|---|
| POST | `/api/v1/projects/{projectId}/tasks` | `TaskRequest` | 201 Created + `Location: /api/v1/tasks/{id}` |
| GET | `/api/v1/projects/{projectId}/tasks?status=&assigneeId=&page=&size=` | – | 200, `PageResponse<TaskResponse>` |
| GET | `/api/v1/tasks/{id}` | – | 200, `TaskResponse` |
| PUT | `/api/v1/tasks/{id}` | `TaskRequest` | 200, `TaskResponse` |
| PATCH | `/api/v1/tasks/{id}/status` | `TaskStatusRequest` | 200, `TaskResponse` |
| DELETE | `/api/v1/tasks/{id}` | – | 204 No Content |

- `TaskRequest`: `title` (required, not blank, max 200), `description` (optional, max 5000), `assigneeId` (optional, positive, must be a JSON integer; null or missing means unassigned). It contains no status and no project.
- `TaskStatusRequest`: `status` (required, one of `TODO`, `IN_PROGRESS`, `DONE`; request bodies accept only these exact names).
- `TaskResponse`: `id`, `title`, `description`, `status`, `project` (summary), `assignee` (summary or null), `createdAt`, `updatedAt`.
- Rules from `TaskService`:
  - A task is created under an existing project and stays in that project; there is no global task listing.
  - New tasks start with status `TODO`. Status changes only through `PATCH .../status`, and any transition is allowed. Setting the current status again changes nothing.
  - PUT replaces `title`, `description` and `assignee`; a null `assigneeId` unassigns the task.
  - All references are resolved before anything changes, so a rejected request changes nothing.
- List filters: `status` (`TODO`, `IN_PROGRESS`, `DONE`) and `assigneeId` (positive). An omitted filter is not applied.
- 404 if the project or the assignee does not exist.

### Paging

All list endpoints accept the optional query parameters `page` and `size` (`PageRequests`):

- A missing or negative `page` becomes `0`.
- A missing or non-positive `size` becomes `20`; a `size` above `100` becomes `100`.
- Results are always sorted by `id` ascending. Client sorting is not supported (a `sort` parameter is ignored).
- A page whose offset (`page × size`) exceeds `Integer.MAX_VALUE` is rejected with 400.

Response shape (`PageResponse`): `content`, `page`, `size`, `totalElements`, `totalPages`.

### Errors

`GlobalExceptionHandler` returns every error as an RFC 9457 problem response (`ProblemDetail`). Validation errors add an `errors` array of `{ field, message }` entries. Responses never contain exception messages, SQL, class names or rejected values.

| Status | When |
|---|---|
| 400 | Bean Validation failure on the body or on path/query parameters (for example a non-positive id); malformed body; unknown JSON field; wrong type or invalid enum value (the message lists the allowed values); paging offset too large |
| 404 | User, project, task, owner or assignee not found; unknown URL |
| 409 | Duplicate email; deleting a user who owns projects or is assigned to tasks; deleting a project with tasks; other data integrity violations |
| 415 | Unsupported media type |
| 500 | Unexpected error (fixed message; the method, matched route and exception chain are logged without request data) |

Other status codes raised by Spring MVC (for example 405 for an unsupported method) are also returned as problem responses.

## Scope and Limitations

- **Authentication and authorization** are intentionally outside the project scope. The API has no authentication; the Docker Compose ports are therefore bound to localhost only.
- **Production deployment** is outside the project scope. Docker Compose is intended for local development.
