# Implementation Plan: Start Without a Configuration File

**Branch**: `019-start-without-config` | **Date**: 2026-12-25 | **Spec**: [spec.md](spec.md)

## Summary

`main` turns arguments and environment into a configuration source and a set of overrides. The loader produces defaults when the source allows an absent file and applies the overrides, so startup and reload behave alike. The image declares its default path in an environment variable instead of a `CMD` argument.

## Technical Context

**Language/Version**: Java 25, Gradle multi-module

**Primary Dependencies**: none added

**Storage**: the YAML file

**Testing**: JUnit 5 and AssertJ; in-process and socket tests; Testcontainers (`containerTest`)

**Target Platform**: host installs; JVM and native images

**Performance Goals**: none new. Two file-existence checks at startup and reload; no hot path, no new user-facing operation, so no new budget or load test. Spec 016 SC-005 (native start within 1 s) still applies.

**Constraints**: a given path behaves as today; existing public constructors keep requiring the file

**Scale/Scope**: about five production classes and the Dockerfile

## Constitution Check

| Principle | Status |
|---|---|
| I. Code quality | Pass: resolution of arguments and environment is one small class with no static state |
| II. Testing | Pass: tests first; failure paths for each refusal |
| III. UX consistency | Pass: errors reuse `Refusing to start:`; the changed image behaviour is documented and 016's contract amended |
| IV. Performance | Pass: see Performance Goals |

Re-checked after design: unchanged.

## Design

- `jircd-core`, `config/`: `ConfigurationSource` and `Overrides` ([data-model.md](data-model.md)). `ConfigurationLoader` loads from a source and applies overrides ([research.md](research.md) R2, R3). `ConfigurationReloader` takes the source and tracks whether a file has been loaded; `configPath()` stays.
- `jircd-server`: `LaunchSettings` resolves `(args, environment map)` into source and overrides (R1). `main` uses it; a new application constructor takes the result. The warning is logged at the end of `start()` and by a reload listener, with the bound port; a package-private default-port seam lets tests start on an ephemeral one.
- `Dockerfile`: `ENV JIRCD_IMAGE_CONFIG`, no `CMD`, in both runtime stages.
- Story 1 needs the source and `LaunchSettings` for the argument and image default only; story 2 adds `JIRCD_CONFIG` and the overrides.

## Project Structure

```text
specs/019-start-without-config/   spec, plan, research, data-model, quickstart, contracts/, tasks
jircd-core/src/{main,test}/java/net/jircd/core/config/
jircd-server/src/{main,test}/java/net/jircd/server/
jircd-integration-tests/src/test/java/net/jircd/integration/{,container/}
Dockerfile, README.md, site/src/content/docs/{index.mdx,admin/}, specs/001-ircv3-server/ and specs/016-container-deployment/
```
