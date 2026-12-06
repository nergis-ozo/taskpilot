---
name: java-testing
description: Workflow and checklist for testing Java and Spring Boot code with JUnit Jupiter, Mockito, web and database slices and Testcontainers (scenario matrix, Arrange-Act-Assert, assertion quality, safe database cleanup, RED/GREEN, regression comparison, negative verification). Use before writing or changing tests.
---

<!-- skill-marker: JTST-9Q2M-v1 -->

# Java testing workflow

**Precedence.** The project's CLAUDE.md and the developer-approved plan always win.
This skill describes *how* to test; it never changes what the code must do. Tests are
never modified merely to make an implementation pass.

## TST-1 Choose the level
- Unit (JUnit + Mockito): service rules, helpers, branching.
- Web slice (`@WebMvcTest(<Controller>.class)`): HTTP contract, validation, status codes,
  problem responses. Limit the slice to the controller under test and mock its service.
- Database slice (`@DataJpaTest` against the real database engine): mappings, queries,
  constraints, statement counts.
- Full HTTP (`@SpringBootTest(RANDOM_PORT)` + Testcontainers): end-to-end behavior and
  persisted state.

## TST-2 Arrange-Act-Assert
- One behavior per test; the name states the behavior and outcome.
- Arrange only what the behavior needs; one action; then assertions.

## TST-3 Scenario matrix
For every rule and every field write positive, negative and edge cases:
- limits: max accepted, max + 1 rejected; null, missing, blank, empty;
- wrong type, malformed body, missing body, unsupported media type, unknown field;
- unknown references, conflicts, empty results, pages beyond the end;
- path ids: non-numeric, zero, negative, overflow.

## TST-4 Mockito
- Stub before acting. After setup that itself calls the mock, `clearInvocations` (keeps stubbing).
- Proofs use exact verification: `verify(mock)`, `times(n)`, `never()`,
  `verifyNoMoreInteractions`, `InOrder`. Never use `atLeastOnce()` as a proof.
- Rejected requests: verify that nothing was saved, deleted or flushed.

## TST-5 Assertion quality
- Problem responses: status, title, detail, instance, content type and the exact `errors` list.
- Exact values and exact lists, not "contains" when the whole value is known.
- Check persisted state in the database, not only the response.
- Check that responses and logs contain no internal detail or sensitive input.
- Never assert inside `finally`; give waits and concurrency a bounded timeout.

## TST-6 Integration tests
- Reuse the shared Testcontainers configuration and identical context settings so the
  cached context and container are reused.
- Seed related data directly (repository or JDBC) when it is not the behavior under test.
- Use real ports and a real HTTP client; bound every timeout.

## TST-7 Database cleanup safety
- Destructive SQL runs only on a connection that has been verified to be the running
  test container, on that same connection; any doubt fails the test before deleting.
- Delete children before parents. Never point tests at a development database.

## TST-8 RED / GREEN
- Write tests first against compile-only skeletons that throw "not implemented".
- RED: record every failure and confirm it is behavioral (not compilation, context,
  Docker or configuration).
- GREEN: implement, then run the targeted classes.

## TST-9 Regression
- Run the full build (`clean verify`).
- Compare test ids against the baseline: every earlier id is still present or has a named
  successor; report exact counts.

## TST-10 Negative verification
- In disposable copies outside the repository, inject one defect per copy (removed check,
  removed fetch, wrong layer dependency, ...), run the tests that should catch it, and record
  which tests failed. Add a control copy when proving that an old assertion was weak.
- Copy only sources and build files; never secrets or local environment files.

## TST-11 Never weaken a test
- A failing test is investigated, not loosened. Changing an assertion needs a stated reason
  and developer approval when it reduces coverage.

## Definition of done
- [ ] Matrix covers positive, negative and edge cases for each rule (TST-3).
- [ ] Proof assertions are exact (TST-4, TST-5).
- [ ] RED was behavioral; GREEN passes (TST-8).
- [ ] Full build passes; all baseline test ids preserved (TST-9).
- [ ] Each negative copy was caught (TST-10).
