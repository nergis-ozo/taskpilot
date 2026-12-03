# TaskPilot - Project Instructions

## 1. Project Overview

TaskPilot is a REST API-based task management
application.

The main domain entities are:
- User
- Project
- Task

## 2. Technology Stack

- Java 21
- Spring Boot
- Spring Data JPA
- MySQL 8.4
- Maven
- Docker
- JUnit Jupiter (Spring Boot-managed version)
- Mockito
- Testcontainers
- ArchUnit
- GitHub Actions

## 3. Architecture Rules

- Follow a layered architecture.
- Maintain separation of concerns.
- Controllers must delegate business logic
  to services.
- Controllers must not access repositories
  directly.
- Services must manage business logic.
- Services must not depend on controllers.
- Repositories must handle data access.
- Repositories must not depend on services
  or controllers.
- Avoid circular dependencies.
- Follow SOLID principles.

## 4. Coding Standards

- Use meaningful class and method names.
- Follow Clean Code principles.
- Prefer constructor injection.
- Avoid unnecessary code duplication.
- Avoid unnecessary abstractions.
- Follow existing project conventions.
- Do not introduce unrelated changes.

## 5. API Standards

- Follow REST principles.
- Use DTOs for API requests and responses.
- Do not expose JPA entities directly.
- Validate incoming requests.
- Use appropriate HTTP status codes.
- Use centralized exception handling.

## 6. Domain Rules

- A Task must belong to an existing Project.
- Task statuses are:
  TODO, IN_PROGRESS, DONE.
- Newly created tasks must have TODO status.
- Do not invent undocumented business rules.
- Ask the developer when domain rules
  are unclear or contradictory.

## 7. Database Rules

- Use Spring Data JPA for data access.
- Manage transaction boundaries
  at the service layer where appropriate.
- Maintain referential integrity.
- Avoid unnecessary database queries.
- Consider N+1 query problems.
- Do not execute destructive database
  operations without developer approval.

## 8. Testing Standards

- Use JUnit Jupiter and Mockito for unit tests.
- Use Spring Boot-managed testing dependencies
  unless explicitly approved otherwise.
- Verify resolved testing dependency versions
  during project setup.
- Use Testcontainers for database
  integration tests where appropriate.
- Use ArchUnit for architecture tests.
- Cover positive and negative scenarios.
- Test relevant edge cases.
- Verify acceptance criteria.
- Do not modify tests merely to make
  incorrect implementations pass.

## 9. Security Rules

- Never hardcode credentials or secrets.
- Do not read or expose .env contents.
- Validate untrusted input.
- Do not expose sensitive information
  in logs or API responses.
- Do not bypass security mechanisms.

## 10. Git Workflow

- Keep changes focused on the current task.
- Review the Git diff before completion.
- Do not commit without developer approval.
- Do not push without developer approval.
- Do not overwrite unrelated changes.

## 11. AI Working Rules

- Inspect relevant project files before
  implementing changes.
- Verify existing conventions and dependencies.
- Report missing or conflicting context.
- Do not make critical assumptions.
- Request clarification when necessary.
- Obtain developer approval for significant
  architectural changes.
- Run relevant tests after implementation.
- Report actual test results.
- Clearly report incomplete work and risks.
- Final approval belongs to the developer.