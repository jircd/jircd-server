# Implementation Plan: Strip Formatting Mode (+c)

**Branch**: `018-strip-formatting-mode` | **Date**: 2026-12-23 | **Spec**: [spec.md](spec.md)

**Input**: [Issue #122](https://github.com/jircd/jircd-server/issues/122)

## Summary

A new server extension, `strip-formatting`, contributes channel flag `c` and removes formatting from channel message text. Core gets one default method on `ServerExtension`, applies it after the send gates, and starts listing contributed flags in `CHANMODES`.

## Technical Context

**Language/Version**: Java 25 (Gradle toolchain, multi-module)

**Primary Dependencies**: `jircd-core`, `jircd-protocol`; none new

**Storage**: N/A (flags are in memory)

**Testing**: JUnit 5, AssertJ; socket tests in `jircd-integration-tests`

**Target Platform**: JVM and native image, Linux containers

**Project Type**: server

**Performance Goals**: see [research.md](research.md) §11

**Constraints**: core knows nothing about formatting codes; an extension can only remove text; no lock and no registry access on the message path for channels without contributed flags

**Scale/Scope**: one module of two main files, three core classes changed

## Constitution Check

| Principle | Assessment |
| --- | --- |
| I. Code Quality | Pass: the rule lives in one module; core gains one method, one question to the registry and one check of the answer. |
| II. Testing Standards | Pass: tests are written first; unit and socket levels. |
| III. UX Consistency | Pass: existing `412`/`472` replies and `NOTICE` silence. |
| IV. Performance | Pass: budget set before implementation, with a benchmark. |
| Quality gates | `./gradlew build`, cross-vendor review and maintainer review. |

Re-checked after design: no violations.

## Project Structure

```text
specs/018-strip-formatting-mode/
├── spec.md, plan.md, research.md, data-model.md, quickstart.md, tasks.md
├── contracts/strip-formatting.md
└── checklists/requirements.md

jircd-server-extensions/strip-formatting/          # new, laid out like cloak
├── build.gradle.kts
└── src/
    ├── main/java/net/jircd/serverextensions/stripformatting/StripFormattingExtension.java
    ├── main/resources/META-INF/services/net.jircd.core.extension.ServerExtension
    └── test/java/net/jircd/serverextensions/stripformatting/

jircd-core/src/main/java/net/jircd/core/
├── extension/ServerExtension.java        # transformChannelMessage
├── extension/ExtensionRegistry.java      # ask enabled owners, check results; CHANMODES
├── extension/SupportedFeatures.java      # replace chanModes
└── session/MessageDelivery.java          # transform the body in authorize
    session/command/MessageCommandHandler.java   # pass the body, deliver the result
```

Also: `settings.gradle.kts`, `jircd-server/build.gradle.kts` (`runtimeOnly`), the native-image `reachability-metadata.json`, the container baseline, documentation.

## Design

1. **Send path.** `MessageCommandHandler` passes the body to `authorize` and delivers `AuthorizedTarget.body()`. After `passesSendGate` succeeds, `MessageDelivery` asks the registry for the text; a changed, blank result gives an empty target and, for `PRIVMSG`, `412`. `TAGMSG` keeps the body-less call.
2. **Registry.** For each active flag with `definedBy` other than `CORE` and a `SEND` gate, ask the enabled extension that contributes it. Apply them in order and check each result ([research.md](research.md) §4); faults follow §5.
3. **Advertising.** [research.md](research.md) §8.
4. **Extension.** A single left-to-right pass over the text, returning the same instance when there is nothing to remove; no state; empty `start` and `stop` with a comment saying why.

## Delivery

Two stacked pull requests, not one. The first carries the `specs/018-strip-formatting-mode` documents (about 40k diff characters). The second carries the code, tests and user documentation based on them (about 115k, ticking off the tasks included) and closes issue #122. As one pull request they would be about 141k, close to Sourcery's 150k limit; the earlier estimate of 65k was too low.

## Complexity Tracking

None.
