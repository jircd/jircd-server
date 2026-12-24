# Tasks: Strip Formatting Mode (+c)

**Input**: [plan.md](plan.md), [spec.md](spec.md), [research.md](research.md), [data-model.md](data-model.md), [contract](contracts/strip-formatting.md), [quickstart.md](quickstart.md)

**Tests**: required, written first. Run them and see them fail on behaviour before implementing; for the new module, a compilation failure only shows the setup.

**Delivery**: two stacked pull requests. The first holds the spec documents (about 40,000 diff characters); the second holds the code, tests and user documentation (about 101,000) and closes #122.

`core/` stands for `jircd-core/src/main/java/net/jircd/core/`, `ext/` for `jircd-server-extensions/strip-formatting/`, `it/` for `jircd-integration-tests/src/test/java/net/jircd/integration/`.

## Phase 1: Setup

- [ ] T001 Create `ext/build.gradle.kts` (same dependencies as `jircd-server-extensions/cloak`), add the module to `settings.gradle.kts` and as `runtimeOnly` in `jircd-server/build.gradle.kts`
- [ ] T002 Before changing code, run `CapabilityFanoutLoadTest` and `Story1DeliveryLatencyLoadTest` (quickstart.md, Performance) and keep the figures for T021

## Phase 2: Foundational (blocks both stories)

- [ ] T003 [P] Add failing tests to `jircd-core/src/test/java/net/jircd/core/extension/ExtensionRegistryTest.java`: a flag's owner is asked only when enabled, the flag active, not `CORE` and gating `SEND`; deletions accepted; `RuntimeException`, `LinkageError`, `null`, a longer, reordered or replaced result, added `CR`/`LF`/`NUL` and a split surrogate pair all keep the input; two owners apply by flag letter then id, and one failing does not stop the other; one `WARN` without the message text per enable, then `DEBUG`
- [ ] T004 [P] Add failing tests to `jircd-core/src/test/java/net/jircd/core/session/MessageDeliveryTest.java`: recipients, the echo copy and the returned `OutboundMessage` carry the transformed text; a changed blank result delivers nothing and sends `412` only when errors are reported; unchanged blank text is delivered; `+n`, `+m` and ban replies come first and the extension is not asked; `deliver` rejects a channel body that is not `body()`; direct messages and body-less calls are untouched
- [ ] T005 Add `transformChannelMessage(ChannelMode, String)` with Javadoc per the contract to `core/extension/ServerExtension.java`, and the ordered application, deletion-only check and fault handling (research.md §4–5) to `core/extension/ExtensionRegistry.java`
- [ ] T006 Add the four-argument `authorize` and `AuthorizedTarget.body()` to `core/session/MessageDelivery.java`, use them in `core/session/command/MessageCommandHandler.java`, and move existing tests that deliver channel text (`MessageDeliveryTest.java`, `EchoMessageExtensionTest.java`) to them; leave `TagmsgCommandHandler` on the three-argument form

**Checkpoint**: core tests pass with a test-only extension.

## Phase 3: User Story 1 - Keep a channel plain (P1, MVP)

**Independent test**: two socket clients, `+c` set, compare the received bytes.

- [ ] T007 [P] [US1] Write `ext/src/test/java/net/jircd/serverextensions/stripformatting/StripFormattingExtensionTest.java`: the mode fields of data-model.md; each of `0x02 0x03 0x04 0x07 0x0F 0x11 0x16 0x1B 0x1D 0x1E 0x1F` removed at start, middle, end and alone; every example row of data-model.md; non-ASCII digits are not colour values; `0x01`, `0x06`, `0x17` and other control bytes, non-ASCII text and trailing spaces kept; same instance when nothing is removed; another mode ignored
- [ ] T008 [P] [US1] Write `it/StripFormattingModeTest.java`: `+c`/`-c` by operator and `482` for others; `324`; exact received text for `PRIVMSG`, `NOTICE` and an ACTION; no other reply to the sender; echo shows the stripped text; codes-only `PRIVMSG` gets `412` and `NOTICE` nothing (confirm with a PING barrier); operator and voiced stripped; `+m` sender gets the old reply; `TOPIC`, `PART`, `QUIT`, `KICK`, `AWAY`, `TAGMSG` and direct messages unchanged; a channel without `+c` receives the bytes unchanged
- [ ] T009 [US1] Implement `ext/src/main/java/net/jircd/serverextensions/stripformatting/StripFormattingExtension.java` (FR-002–004) and `ext/src/main/resources/META-INF/services/net.jircd.core.extension.ServerExtension`
- [ ] T010 [US1] Add `net.jircd.serverextensions.stripformatting.StripFormattingExtension` to `jircd-server/src/main/resources/META-INF/native-image/net.jircd/jircd-server/reachability-metadata.json`

**Checkpoint**: T007 and T008 pass with the extension enabled at startup.

## Phase 4: User Story 2 - Administrator choice (P2)

**Independent test**: reload through disabled, enabled, disabled, enabled and check advertisement, `MODE` and delivery each time.

- [ ] T011 [P] [US2] Add failing tests to `ExtensionRegistryTest.java`: `supportedFeatures()` lists a contributed `BOOLEAN` flag in `CHANMODES` only while its extension is enabled, survives a length update, and leaves `PREFIX` unchanged
- [ ] T012 [P] [US2] Extend `it/StripFormattingModeTest.java`: off by default (`472`); `004` and `005` with and without the extension, `005` also via `VERSION`; disable with a `+c` channel (unchanged delivery, `324` omits `c`, `-c` gets `472`); re-enable (stripped again); reload that keeps it enabled
- [ ] T013 [US2] Add the `chanModes` replacement to `core/extension/SupportedFeatures.java` and use it in `ExtensionRegistry.supportedFeatures()` (research.md §8)
- [ ] T014 [US2] In `it/container/ContainerContractTest.java` enable `strip-formatting` inside the single `server-extensions` block (see `TestServer.adminAndCloakEnabledYaml`), update the module count in its comment, and change `CHANMODES` in `jircd-integration-tests/src/test/resources/container/jvm-baseline.txt` to `Ibe,k,l,cimnpst`
- [ ] T015 [P] [US2] Add the commented `strip-formatting: enabled` line to `deploy/container/jircd.yaml`

## Phase 5: Documentation and checks

- [ ] T016 [P] Add `c` to `site/src/content/docs/user/channel-modes.md`: needs the extension, what is removed (only the `0x1B` byte of an ANSI sequence), `412` when nothing is left, `PART`/`QUIT`/`TOPIC`/`KICK`/`AWAY` text not covered, no exemptions, behaviour on disable and re-enable
- [ ] T017 [P] Add the id to `site/src/content/docs/admin/configuration.md` (example, table, and the same disable behaviour); add the mode and extension to `site/src/content/docs/index.mdx` and `README.md` (mode lists and extension descriptions)
- [ ] T018 [P] Add the module to `AGENTS.md` (Modules) and `site/src/content/docs/developer/modules.md`; describe `transformChannelMessage`, its guarantees and ordering, and the four-argument `authorize` migration in `site/src/content/docs/developer/capability-provider.md`
- [ ] T019 [P] Update `specs/001-ircv3-server/contracts/irc-protocol-commands.md` (a `c` row in the channel mode catalog marked as extension-provided, its contract notes, and the `PRIVMSG`/`NOTICE` text rule) and `contracts/irc-numeric-replies.md` (`412` row); in `specs/001-ircv3-server/spec.md` point the disabled-extension edge case and FR-043 to this feature
- [ ] T020 [P] Add `ext/src/test/java/net/jircd/serverextensions/stripformatting/StripFormattingLoadTest.java` (tag `load`): median time to strip a maximum-length message full of codes, and to pass a clean one, under 5 µs after warm-up
- [ ] T021 Run T020 and repeat T002; a delivery regression over 10% blocks the PR unless justified in it
- [ ] T022 Run `./gradlew build` and the quickstart walkthrough; check the diff size, `.github/REVIEW_CHECKLIST.md`, and every `[X]` task against the code; set spec.md status

## Dependencies

Phase 1 → Phase 2 → US1 → US2 → Phase 5. US2 needs the extension from US1 for its socket tests; T011 and T013 need only Phase 2.

## Parallel Work

T003/T004; T007/T008; T011/T012; T016–T020. One writer per worktree.

## Strategy

US1 is the MVP. US2 adds the advertisement fix and lifecycle proof; both ship in the same code pull request, because `c` must not be released unadvertised in `005`.
