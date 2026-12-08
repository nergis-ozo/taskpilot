---
name: spring-boot-rest-api
description: Workflow and checklist for adding or changing a REST resource in a layered Spring Boot application (contract, record DTOs with Bean Validation, mapper, transactional service, thin controller, fetching, error handling, pagination, architecture checks). Use before writing controller, service, mapper, DTO or repository code for an endpoint.
---

<!-- skill-marker: SBRA-7F3K-v1 -->

# Spring Boot REST API workflow

**Precedence.** The project's CLAUDE.md and the developer-approved plan always win.
This skill describes *how* to build an endpoint; it never adds business rules,
status codes, fields or dependencies. If something here conflicts with them, follow
them and report the conflict. If a rule the work needs is missing or unclear, ask.

Placeholders: `<Resource>` is the resource being built, `<Parent>` a resource it
references, `<base>` its URL path.

## API-1 Inspect before writing
- Read the entity, its repository and an existing endpoint of the same kind.
- List the reusable pieces: page helper, page response type, exception types,
  central exception handler, mapper conventions, test configuration.
- Check which architecture rules exist, so new classes land in the right package.
- Note anything missing or contradictory and report it instead of guessing.

## API-2 Contract table first
Write one row per endpoint before coding, and check it against the approved plan:

| Method and path | Request | Success | Errors and their cause |
|---|---|---|---|

- Every error code has a named cause (validation, unknown reference, conflict, ...).
- Collection endpoints state paging parameters and the fixed order.
- Creation returns `201` with a `Location` header; deletion returns `204` with no body.

## API-3 DTOs
- Java records in the DTO package; no entity, repository or framework persistence types.
- Bean Validation mirrors the approved limits exactly (`@NotBlank`, `@Size(max = column length)`,
  `@NotNull`, `@Positive`, `@Email`, ...). Optional fields get only the approved constraints.
- Request bodies are `@Valid`; path ids are `@Positive`.
- Unknown JSON fields stay rejected by the existing strict JSON configuration; do not relax it.
- Values are stored as submitted unless an approved rule says otherwise.
- References to other resources in a response use a small summary record, not the entity.

## API-4 Mapper
- A final class with static methods in the mapper package (or the project's existing style).
- Called only by services. Controllers never see entities.
- Reuse existing summary mappers instead of duplicating field copying.

## API-5 Service
- Class-level `@Transactional(readOnly = true)`; each write method `@Transactional`.
- Order for a write: load the target (not found) -> resolve and check every reference
  (not found) -> conflict pre-checks -> change the entity -> `saveAndFlush` / `flush`.
  A rejected request changes nothing.
- Use `saveAndFlush` (or `flush`) when a database constraint must fail inside the service
  so the central handler maps it.
- Map entities to DTOs inside the transaction (open-session-in-view is off).
- Constructor injection only; depend on repositories, not on controllers.
- Do not log request values or personal data.

## API-6 Fetching
- Every association the response reads is loaded by the same query
  (`@EntityGraph(attributePaths = ...)` or a fetch join).
- Paged queries: fetch only to-one associations this way; the count query stays free of fetch joins.
- Prove it: measure prepared-statement counts after flush + clear, for several rows with
  distinct related entities, including the mapping step.

## API-7 Controller
- Thin: validate, delegate to one service call, wrap the result.
- `ResponseEntity.created(URI.create(<base> + "/" + id))`: a relative `Location`.
- Paging parameters are bound as optional raw values and passed to the service unchanged;
  no client sort parameter is bound.
- No repository, entity or mapper dependency.

## API-8 Errors
- Throw the existing not-found and conflict exception types; let the central handler
  build the problem response.
- Never put internal messages, SQL, class names, stack traces or rejected values in a response.
- New error texts must be approved; reuse existing ones where the meaning is the same.

## API-9 Pagination
- Build page requests only through the shared helper (defaults, limits, offset checks,
  fixed sort); return the shared page response type.

## API-10 Architecture
- One class per layer package: controller, service, repository, mapper, dto, domain, exception.
- Run the architecture tests; never relax or skip a rule to make code fit.
- No circular dependencies; no new dependencies without approval.

## Definition of done
- [ ] Contract table matches the approved plan (API-2).
- [ ] DTO constraints match the approved limits (API-3).
- [ ] Rejected requests change nothing; writes flush inside the service (API-5).
- [ ] Statement counts proven for list and single reads (API-6).
- [ ] No internal detail in any response (API-8).
- [ ] Architecture tests and the full build pass (API-10).
