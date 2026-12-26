# Tasks: Start Without a Configuration File

**Input**: [spec.md](spec.md), [plan.md](plan.md), [research.md](research.md), [data-model.md](data-model.md), [contracts/startup-contract.md](contracts/startup-contract.md)

Tests come first in each story and must fail before the implementation. There is no setup or foundational phase: no new module or dependency.

Paths: `CORE` = `jircd-core/src/{main,test}/java/net/jircd/core/config`, `SERVER` = `jircd-server/src/{main,test}/java/net/jircd/server`, `IT` = `jircd-integration-tests/src/test/java/net/jircd/integration`.

## Phase 1: User Story 1 - Start without a configuration file (P1) 🎯 MVP

**Independent test**: quickstart.md sections 2 and 3.

### Tests

- [X] T001 [P] [US1] `CORE/ConfigurationSourceTest` (test): for each `ConfigurationSource.whenAbsent` (data-model.md), an absent file gives defaults or `Configuration file not found:`; a directory, dangling link, unreadable file, invalid file and unsearchable parent refuse under all three (research.md R2)
- [X] T002 [P] [US1] `CORE/ConfigurationReloaderAbsentFileTest` (test): no file then file appears (applied); invalid file appears (rejected); image default folder appears empty (rejected); file loaded then removed (rejected, configuration kept); a rejected file then removed leaves defaults (`ConfigurationSource` state, data-model.md)
- [X] T003 [P] [US1] `SERVER/LaunchSettingsTest` (test): argument is given; no argument gives `jircd.yaml` with `DEFAULTS`; non-empty `JIRCD_IMAGE_CONFIG` gives that path with `DEFAULTS_UNLESS_FOLDER`; empty counts as unset; an argument equal to the image path is given
- [X] T004 [P] [US1] `SERVER/DefaultStartWarningTest` (test, runs in `./gradlew build`): start the application from a `DEFAULTS` source with no file, after `useDefaultListenerPortForTesting(0)` (the package-private seam of T009, so nothing binds 6667), capturing the log with a `ListAppender` as `SighupReloadHandlerTest` does. The startup WARN matches the contract, with the path tried, "Plaintext (unencrypted)" and `plaintextPort()`; a reload through `SighupReloadHandler.reload` repeats it. No WARN at startup or reload when a file was loaded (with `listeners: [{port: 0}]`), nor on the reload after a file appears
- [X] T005 [P] [US1] `IT/container/ContainerDefaultStartTest` (tag `container`) with support in `JircdContainer` for no mount: `nothingMountedStartsWithDefaults` (logs the WARN, registers a client) and `aPathPassedAsTheCommandIsUsed` (`/dev/null`: starts, no WARN)
- [X] T006 [US1] `IT/container/ContainerFailureTest`: replace `noConfigurationMounted` with `aMountedFolderWithoutAConfigurationFile` (empty folder, exit 1, `Configuration file not found: /etc/jircd/jircd.yaml`) and add `aGivenPathThatDoesNotExist` with nothing mounted and the image path passed as the command (needs command support in `JircdContainer`)

`IT/ConfigurationFileErrorTest` was checked: its paths are given ones, so it stays unchanged and must still pass.

### Implementation

- [X] T007 [US1] Add `CORE/ConfigurationSource` and load from it in `CORE/ConfigurationLoader` (data-model.md `ConfigurationSource.path`, `ConfigurationSource.whenAbsent`)
- [X] T008 [US1] `CORE/ConfigurationReloader`: take a source, remember that a published configuration came from a file, keep `configPath()` and the existing constructor (path means `REFUSE`)
- [X] T009 [US1] Add `SERVER/LaunchSettings` (arguments and environment map to source); in `SERVER/JircdServerApplication` use it from `main`, keep the public constructors requiring the file, add the package-private seam `useDefaultListenerPortForTesting(int)` (beside `onStartPhaseForTesting`) whose value `startLocked` uses in place of the literal 6667, and log the WARN with `plaintextPort()` at the end of `start()` once the listeners are up, and from a reload listener
- [X] T010 [US1] `Dockerfile`: in both runtime stages add `ENV JIRCD_IMAGE_CONFIG=/etc/jircd/jircd.yaml` and remove `CMD`; check `docker image inspect` shows no `Cmd` for both targets

### Documents

- [X] T011 [P] [US1] `specs/016-container-deployment/spec.md`:
  - User Story 1 scenario 3 becomes: "**Given** a mounted configuration that is unreadable, a directory or invalid, a folder mounted at `/etc/jircd` without `jircd.yaml`, or a path passed as the command that is missing, unreadable, a directory or invalid, **When** the container starts, **Then** it exits with a non-zero status and a log line that names the problem and the path."
  - Add scenario 7: "**Given** nothing mounted at `/etc/jircd` and no path passed as the command, **When** the container starts, **Then** it serves with built-in defaults and logs a warning (spec 019)."
  - FR-002 becomes: "The image MUST read its configuration from one documented, fixed path inside the container when no other path is given; a path passed as the container's argument overrides it (spec 019)."
  - FR-010 becomes: "When a given configuration path is missing, unreadable, a directory or invalid, when the default file exists but is unreadable, a directory or invalid, or when the image's configuration folder is mounted without the file, the process MUST exit with a non-zero status after logging a message that names the problem and the path it tried (spec 019)."
- [X] T012 [P] [US1] `specs/016-container-deployment/contracts/container-contract.md`:
  - Runtime contract row "Default argument (configuration path)" becomes "Configuration path | `/etc/jircd/jircd.yaml` when no path is given (spec 019); the image has no default command; any other path can be passed as the command"
  - Exit status 1 cause becomes "Startup refused: a given configuration missing; configuration unreadable, a directory or invalid; `/etc/jircd` mounted without `jircd.yaml`; a listener could not bind; or a TLS certificate could not be loaded"
  - Under startup error messages, add: "With nothing mounted at `/etc/jircd` and no path given, startup is not refused: see spec 019's startup contract."
  - Add under Runtime contract: "Not detected: no mount, a mistyped mount target, or a manifest that lost its volume starts an open plaintext server with a warning. Passing the path as the command (`/etc/jircd/jircd.yaml`) makes the file required, so a forgotten mount then refuses."
- [X] T013 [P] [US1] `specs/016-container-deployment/quickstart.md` section 4: the first command becomes `docker run --rm -v "$empty:/etc/jircd:ro" jircd:jvm`, after `empty=$(mktemp -d) && chmod 755 "$empty"`, with the comment `# -> "... Configuration file not found: /etc/jircd/jircd.yaml", exit status 1`; add that with no `-v` and no path argument the server starts with a warning
- [X] T014 [P] [US1] `README.md`: container quick start without a file first; remove `touch jircd.yaml` and "it needs `jircd-server/jircd.yaml`" from the standalone quick start; state the open plaintext default and that a forgotten or mistyped mount is not detected
- [X] T015 [P] [US1] Site guides in `site/src/content/docs/admin/`: `install-container.md` (start without a file; the undetected mistakes from research.md; certificates-only mount refuses; "Configuration path" and the exit-status sentence), `install-standalone.md` (no `touch`; the `:jircd-server:run` sentence becomes "reads `jircd-server/jircd.yaml` if it exists; without it, it starts with built-in defaults, an open plaintext listener on port 6667, and a warning"; running from the wrong directory does the same), `configuration.md` (opening paragraph), `reload-stop.md` (reload without and after a file); and `site/src/content/docs/index.mdx` (remove `touch jircd.yaml`; state the open plaintext default)
- [X] T016 [P] [US1] Spec 016 design records:
  - `specs/016-container-deployment/data-model.md`, "Image variant" table: the row `| Default argument | … |` becomes `| Default configuration path (no argument) | `/etc/jircd/jircd.yaml` (spec 019) | `/etc/jircd/jircd.yaml` (spec 019) |`
  - `specs/016-container-deployment/research.md`: keep the `CMD ["/etc/jircd/jircd.yaml"]` bullet and add under it "  - Superseded 2026-12-25 by spec 019: the image has no `CMD`; `JIRCD_IMAGE_CONFIG` names the default path (019 research.md R1)."
  - `specs/016-container-deployment/validation/coverage-map.md`, FR-002 row, mapping only: `ContainerDefaultStartTest.nothingMountedStartsWithDefaults` and `.aPathPassedAsTheCommandIsUsed`, `ContainerFailureTest.aMountedFolderWithoutAConfigurationFile` (names `/etc/jircd/jircd.yaml`) *(container)*; Dockerfile `JIRCD_IMAGE_CONFIG`
- [X] T017 [P] [US1] `specs/001-ircv3-server/quickstart.md`, Setup block: remove the `touch jircd-server/jircd.yaml` command and its "MUST exist" comment; comment on `./gradlew :jircd-server:run`: "reads jircd-server/jircd.yaml if present, else built-in defaults (spec 019)"

**Checkpoint**: `./gradlew build` and `containerTest` pass for both images. Shippable alone.

## Phase 2: User Story 2 - Change basic settings from the environment (P2)

**Depends on**: Phase 1. **Independent test**: quickstart.md section 4.

### Tests

- [X] T018 [P] [US2] `CORE/ConfigurationOverridesTest` (test): `Overrides.serverName` and `Overrides.listenPort` (data-model.md) with no file and with a file; precedence over `serverName`; refusal with `listeners`; reply-budget refusal naming the variable; reload applies them and rejects added `listeners`
- [X] T019 [US2] Extend `SERVER/LaunchSettingsTest`: `JIRCD_CONFIG` is given and loses to an argument; empty values unset; each invalid value of `Overrides.serverName` and `Overrides.listenPort` (data-model.md), including `tcp://10.0.0.1:6667`, refuses with the contract's message and without the value
- [X] T020 [P] [US2] `IT/EnvironmentOverrideTest`: with a port override of 0 and a server name, a registered client sees the name; after reload of a file with another `serverName`, it still does
- [X] T021 [P] [US2] `IT/container/ContainerDefaultStartTest`: add environment support to `JircdContainer`; name and port set with nothing mounted; `JIRCD_CONFIG` with a missing path exits 1

### Implementation

- [X] T022 [US2] Add `CORE/Overrides`; apply it in `CORE/ConfigurationLoader.load` (data-model.md `Overrides.serverName`, `Overrides.listenPort`)
- [X] T023 [US2] `SERVER/LaunchSettings` reads `JIRCD_CONFIG`, `JIRCD_SERVER_NAME`, `JIRCD_LISTEN_PORT`; `SERVER/JircdServerApplication` passes the overrides to the loader

### Documents

- [X] T024 [P] [US2] `README.md` and `site/src/content/docs/admin/{configuration,install-container,install-standalone}.md`: the three variables, precedence, empty means unset, `JIRCD_LISTEN_PORT` versus `listeners` and `-p`
- [X] T025 [P] [US2] `specs/001-ircv3-server/contracts/server-configuration.md`: note that `serverName` and the default listener port can be overridden (link to the startup contract); `specs/016-container-deployment/contracts/container-contract.md`: add an "Environment" row naming the three variables

## Phase 3: Polish

- [X] T026 Run `./gradlew build`, `containerTest` for `jvm` and `native`, and every section of `specs/019-start-without-config/quickstart.md`; then check the diff against `.github/REVIEW_CHECKLIST.md`

## Dependencies and order

- Tests before implementation in each story: T001–T006 before T007–T010; T018–T021 before T022–T023.
- T007 → T008 → T009 → T010. T022 → T023.
- Documents can be written in parallel with each other once their story's behaviour is settled.

## Parallel examples

- Story 1: T001, T002, T003 together; T011–T017 together.
- Story 2: T018, T020, T021 together; T024, T025 together.

## Delivery

Stacked PRs: spec documents, then story 1 (the MVP; `Refs #213`), then story 2 and polish (`fixes #213`). Each passes `./gradlew build` on its own.
