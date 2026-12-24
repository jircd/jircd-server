# Research: Strip Formatting Mode (+c)

Code references were read on branch `018-strip-formatting-mode` at `8fa6882`. Paths are relative to the repository root; `core/` stands for `jircd-core/src/main/java/net/jircd/core/`.

## 1. What the mode extension point does today

- `ServerExtension.contributedChannelModes()` supplies extra flags (`core/extension/ServerExtension.java:44`). `ExtensionRegistry.register` rejects only `LIST` ones (`core/extension/ExtensionRegistry.java:256-266`).
- `recognizedChannelModes` adds the flags of enabled extensions (`ExtensionRegistry.java:1173-1181`). `MODE` set and query use it (`core/session/command/ModeCommandHandler.java:165`, `:386`), and so does `004` (`core/session/command/RegistrationCompletion.java:115-121`).
- **`005 CHANMODES` does not pick contributed flags up.** `ExtensionRegistry.supportedFeatures` starts as `SupportedFeatures.defaults()`, built from the core modes only (`ExtensionRegistry.java:98`, `core/extension/SupportedFeatures.java:40-42`). Later updates change lengths and keep `chanModes` (`SupportedFeatures.java:59-71`); `SupportedFeatures.of` has no other caller. 001 FR-055 requires `005` to list extension flags, so this is a gap to close here.
- **A `SEND` gate on a contributed flag has no effect.** `MessageDelivery.passesSendGate` tests only the core modes (`core/session/MessageDelivery.java:255-273`), and `authorize` never receives the text (`:127-129`).

## 2. Senders

- `PRIVMSG` and `NOTICE`: `MessageCommandHandler.handle` calls `authorize`, then `deliver` with the body (`core/session/command/MessageCommandHandler.java:83-105`). An empty body is rejected before that (`:68-81`).
- `TAGMSG`: `TagmsgCommandHandler` calls `authorize`, then `deliver` with a `null` body (`jircd-capabilities/message-tags/src/main/java/net/jircd/capabilities/messagetags/TagmsgCommandHandler.java:68-80`).
- No other main code calls `authorize` or `MessageDelivery.deliver`.
- `deliver` adds the `echo-message` sender copy only for an authorized, non-empty target (`MessageDelivery.java:186-232`), so whatever `authorize` decides also applies to the echo. No main code logs message text.

## 3. Extension point

**Decision**: a default method on `ServerExtension`, asked by the registry about each active, non-core flag that gates `SEND`:

```java
default String transformChannelMessage(ChannelMode mode, String text) {
    return text;
}
```

`MessageDelivery.authorize` gains an overload that takes the text. After the send gates it transforms the text once, and the returned `AuthorizedTarget` carries the result (`body()`). `deliver` rejects a channel body that differs from it, so the outbound message, the echo copy and anything else built from the text use the transformed text, and a future sender cannot skip the step by accident.

**Rationale**: one method, on the interface that already contributes the flag, which gives the existing `gates: SEND` declaration its meaning. Core sees a flag and two strings, and knows nothing about formatting (001 FR-043).

**Alternatives rejected**:

1. **A function field on the `ChannelMode` record.** It changes a public record's constructor, and puts a function into a value compared by `equals` and held in `Channel.activeModes`.
2. **A new hook kind in the capability runtime (spec 014).** Hooks belong to capability providers and their snapshot; a server extension has no registrar. It would turn a channel mode into a capability that clients never negotiate.
3. **Returning the ranges to delete instead of a string.** Core could not get an unsafe result, but the API is clumsier for no gain over checking the string.

## 4. What core accepts from an extension

**Decision**: deletions only. The result must be the input with zero or more code points removed, in order. Core checks this in one pass, skipped when the same instance comes back.

This guarantees for every such extension: the text is never longer (in characters or UTF-8 bytes), so line limits hold; no `CR`, `LF`, `NUL` or other content can appear that the sender did not send; and no surrogate pair is split.

**Alternative**: allow replacement and check length, `CR`, `LF` and `NUL` only. No current feature needs replacement (such as censoring with `*`), and allowing it would let an extension put words in a sender's mouth. It can be relaxed later.

**Blank result**: if the final text differs from the input and is blank (`String.isBlank`), core delivers nothing and answers `412` when errors are reported. Unchanged text is never subjected to this.

**Order**: with more than one such flag active, apply them by ascending flag letter (registration rejects a letter already taken), each to the previous result, each checked against its own input. `Channel.activeModes` has no order of its own. One such flag exists today.

## 5. A transformation that fails

**Decision**: fail open. A `RuntimeException`, `LinkageError`, `null` or a result that is not deletion-only leaves that step's input in place, and the remaining flags still apply. The first failure of an extension since it was last enabled is logged at `WARN`, without the text; later ones at `DEBUG`, so a flood cannot flood the log. Any other `Error` is not an extension failure and propagates, as for the server's other extension calls. It ends that connection; #209 covers the cleanup that follows.

**Rationale**: the flag is a cosmetic filter, not an access control. A bug that lets some colour through is visible and harmless; one that swallows every message silences the channel.

**Alternative**: fail closed (drop the message). Nothing formatted gets through, but conversation stops, and `NOTICE`s vanish without any sign.

## 6. Lifecycle, races and threads

- The step reads each extension's `volatile` state (`ExtensionRegistry.java:82`). It takes no lock; enable and disable hold only the lifecycle lock (`:106-112`).
- A message racing enable, disable, reload or `MODE ±c` gets one state or the other. The text is transformed once for the whole recipient set.
- A disable may call `stop()` while the method runs. It must therefore be safe to call concurrently and after `stop()`; the strip-formatting extension holds no state.
- `Channel.activeModes` is a concurrent set (`core/session/Channel.java:77`).
- Reload with the extension still enabled is a no-op: `enableLocked` returns early (`ExtensionRegistry.java:381-383`).

## 7. A flag left on a channel when its extension is disabled

Today nothing removes it: only `MODE` clears a flag (`Channel.java:281-287`), and `MODE` answers `472` for a flag that is not recognized (`ModeCommandHandler.java:172-182`). `324` lists only recognized flags (`:385-406`). Enabling the extension again makes the stored flag visible again. A channel is dropped when it empties (`core/session/ChannelRegistry.java:186`).

**Decision**: keep this, and have the transformation follow recognition: a disabled extension is not asked. This answers the open edge case in 001 `spec.md:408-412` for `+c`.

**Alternative**: clear the flag on disable. A short disable would then drop every channel's setting, and core would need a new sweep over all channels.

## 8. Advertising

**Decision**: `ExtensionRegistry.supportedFeatures()` derives `CHANMODES` from `recognizedChannelModes` on each call. It is read only for registration and `VERSION`, so `004` and `005` share one source and no lifecycle step has to remember to refresh it. `PREFIX` stays as it is: no contributed member mode is in scope. Clients already connected are not sent a new `005`.

## 9. Availability

Extensions are off unless listed (`site/src/content/docs/admin/configuration.md:80`); `deploy/container/jircd.yaml` lists none. `strip-formatting` follows the same rule, so `+c` is **not** available out of the box. Enabling it by default would be a new rule for one extension, and would change the advertised modes of every existing installation on upgrade.

## 10. Stripping rules and other servers

One left-to-right pass; removed characters are not rescanned, so in `0x03 0x02 12` the digits stay. Digits and hexadecimal digits are ASCII only. Eleven bytes are removed: the issue's nine formatting codes, `0x07` (bell) and `0x1B` (ANSI escape, the byte only, so `ESC[31m` leaves `[31m`). Solanum also strips `0x06` and `0x17`; they stay. Solanum's behaviour was checked against its source on 2026-12-23: `extensions/chm_nocolour.c` and `strip_colour` in `include/inline/stringops.h` (codes, colour digits, trailing-space trim), and `modules/core/m_message.c` (`412` for an empty `PRIVMSG`, silence for `NOTICE`).

## 11. Cost

A channel without a contributed `SEND` flag costs one pass over its active flags and no registry access. With `+c`: one pass over the enabled extensions and one over the text (at most one IRC line), plus one to check a changed result. Text without codes is returned as the same instance, so nothing is copied or checked. Budget (constitution IV): under 5 µs median to strip a maximum-length message, and at most 10% regression in channel delivery latency without `+c`.
