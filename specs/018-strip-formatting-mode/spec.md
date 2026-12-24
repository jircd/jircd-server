# Feature Specification: Strip Formatting Mode (+c)

**Feature Branch**: `018-strip-formatting-mode`

**Created**: 2026-12-23

**Status**: Implemented

**Input**: [Issue #122](https://github.com/jircd/jircd-server/issues/122): a channel mode `+c` for IRC formatting codes. The issue proposes refusing such messages; the maintainer decided to strip the codes instead.

## Clarifications

### Session 2026-12-23

- Q: Should `+c` block the message or strip the codes? → A: Strip the codes and deliver the plain text, like Solanum. This reverses the issue's proposal.
- Q: Which bytes are stripped? → A: The issue's nine formatting codes, plus `0x07` (bell) and `0x1B` (ANSI escape), eleven in total. `0x06` and `0x17`, which Solanum also strips, stay out.
- Q: Is the mode on by default? → A: No. The extension is off unless the configuration enables it.
- Q: What happens to the flag on a channel when the extension is disabled? → A: It stays stored, hidden and inactive.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Keep a channel plain (Priority: P1)

A channel operator sets `+c`. From then on, a `PRIVMSG` or `NOTICE` to the channel arrives without formatting codes. Removing the mode lets formatted messages through again.

**Why this priority**: This is the whole feature.

**Independent Test**: Two real socket clients in one channel; set `+c`, send plain, formatted, coloured and CTCP messages, and compare the received bytes; remove `+c` and send again.

**Acceptance Scenarios**:

1. **Given** a `+c` channel, **When** a member sends a `PRIVMSG` or `NOTICE` containing formatting codes, **Then** the others receive the text without the codes and their colour values, and the sender gets no notice about it.
2. **Given** a `+c` channel, **When** a member sends plain text, including non-ASCII text and trailing spaces, **Then** `+c` changes nothing in it (the existing outbound line limit, which can shorten a long message once the sender prefix is added, still applies as on any channel).
3. **Given** a `+c` channel, **When** a member sends a `/me` action containing formatting, **Then** it arrives as an action with plain text.
4. **Given** a `+c` channel, **When** nothing but whitespace would be left after stripping, **Then** nobody receives anything; a `PRIVMSG` gets `412` and a `NOTICE` gets no reply.
5. **Given** a `+c` channel, **When** an operator or voiced member sends formatted text, **Then** it is stripped like anyone else's.
6. **Given** a sender who has `echo-message`, **When** their message is stripped, **Then** their copy shows the same stripped text as everyone else's.
7. **Given** a channel without `+c`, **When** formatted text is sent, **Then** it is delivered unchanged.

### User Story 2 - Offer the mode as an administrator choice (Priority: P2)

An administrator enables or disables the feature without restarting the server, and clients learn whether `c` is available from the server's mode advertisement.

**Why this priority**: The mode is optional behaviour; the server must advertise and withdraw it truthfully.

**Independent Test**: Start with the feature off, enable it by configuration reload, set `+c`, disable it, enable it again; at each step check the mode advertisement, `MODE` replies and delivery.

**Acceptance Scenarios**:

1. **Given** the feature is not enabled, **When** an operator sends `MODE #chan +c`, **Then** they get `472` and nothing changes.
2. **Given** the feature is enabled, **When** a client registers or sends `VERSION`, **Then** `c` appears in the flag group of `CHANMODES` in `005`; registration also lists it in `004`.
3. **Given** a `+c` channel, **When** the feature is disabled, **Then** formatted messages arrive unchanged, `MODE #chan` no longer shows `c`, and `MODE #chan -c` gets `472`.
4. **Given** that same channel still exists, **When** the feature is enabled again, **Then** `c` shows again and stripping resumes without anyone setting it.
5. **Given** a `+c` channel, **When** the configuration is reloaded with the feature still enabled, **Then** the channel keeps `+c` and stripping continues.

### Edge Cases

- `0x03` followed by a comma that no digit follows keeps the comma: `0x03`, `04,hello` becomes `,hello`.
- `0x04` followed by fewer than six hexadecimal digits loses only the `0x04` byte.
- Only the `0x07` or `0x1B` byte itself is removed: an ANSI sequence such as `ESC[31m` leaves `[31m` as text.
- A CTCP message keeps its framing byte; codes inside it are stripped. A message with a code before the framing byte becomes a CTCP message once stripped.
- An existing restriction (`+n`, `+m`, a ban) is checked first: the sender gets that restriction's reply and nothing is delivered.
- An empty message still gets `412`, and a message that had only spaces and no codes behaves as today.
- A message sent while the mode or the feature is being switched is stripped or not according to the old or the new state, the same for every recipient.
- A channel that empties is removed together with its modes.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The server MUST offer a channel flag `c`, set and unset by channel operators with `MODE`, shown by `MODE #chan`, and off on a new channel.
- **FR-002**: While `c` is set, the text of a `PRIVMSG` or `NOTICE` to the channel MUST be delivered with every byte `0x02`, `0x03`, `0x04`, `0x07`, `0x0F`, `0x11`, `0x16`, `0x1B`, `0x1D`, `0x1E` and `0x1F` removed.
- **FR-003**: Colour values MUST be removed with their code, reading the text once from left to right. After `0x03`: one or two digits, then optionally a comma and one or two digits, only if a digit follows the comma. After `0x04`: exactly six hexadecimal digits, then optionally a comma and six hexadecimal digits. Otherwise only the code is removed.
- **FR-004**: All other text MUST be unchanged, including trailing spaces and the CTCP framing byte `0x01`. This is about what `+c` changes: the existing outbound line limit, which can shorten a long message once the sender prefix is added, still applies as on any channel.
- **FR-005**: If stripping removed something and only whitespace is left, the message MUST reach nobody: `412 ERR_NOTEXTTOSEND` for `PRIVMSG`, no reply for `NOTICE`.
- **FR-006**: Every copy of a delivered message, the sender's echo included, MUST carry the stripped text. The sender gets no notice that codes were removed.
- **FR-007**: No member privilege exempts a sender.
- **FR-008**: The existing send restrictions MUST be applied first and keep their current replies.
- **FR-009**: `TOPIC`, `PART`, `QUIT`, `KICK` and `AWAY` texts, `TAGMSG` and direct messages MUST NOT be changed.
- **FR-010**: The feature MUST be an optional server extension that administrators enable and disable like the others, off unless the configuration enables it. The server core MUST NOT know which codes are stripped (001 FR-043).
- **FR-011**: `004` and the `CHANMODES` token of `005` MUST list `c` exactly while the feature is enabled, as 001 FR-055 already requires for extension flags.
- **FR-012**: Disabling the feature MUST leave the flag stored but without effect and not shown; enabling it again MUST bring it back into effect for channels that still exist. A reload that leaves it enabled MUST change nothing.
- **FR-013**: If stripping throws a `RuntimeException` or `LinkageError`, returns `null` or returns a result that is more than deletions, the original text MUST be delivered, the failure logged without the message text, and the server and connection MUST keep working. Any other `Error` is not an extension failure and propagates, as for the server's other extension calls.
- **FR-014**: Documentation MUST describe the mode, how to enable it, what it does not cover, and what disabling it does to channels that have it set.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: For each of the eleven codes, 100% of channel messages containing it that still have text after stripping arrive without it on a `+c` channel and unchanged on a channel without `+c`. Messages left with only whitespace follow FR-005.
- **SC-002**: 100% of messages without formatting codes are left byte for byte as they were by `+c`; the existing outbound line limit, which can shorten a long message once the sender prefix is added, still applies as on any channel.
- **SC-003**: Stripping a maximum-length message costs under 5 microseconds at the median, and channels without `+c` show no regression beyond the project's 10% limit on message delivery.
- **SC-004**: An administrator can switch the feature on and off on a running server with no disconnections.

## Assumptions

Approved with the spec by the maintainer on 2026-12-23.

1. **The issue's nine codes, plus bell and ANSI escape.** Solanum also strips `0x06` and `0x17`; this feature does not. `0x07` and `0x1B` are removed as single bytes: the rest of an ANSI sequence stays as text.
2. **Colour values go with their code.** Solanum removes only the `0x04` byte and leaves the hexadecimal digits as text; this feature does not copy that.
3. **Other text is untouched.** Solanum trims trailing spaces; this feature does not.
4. **CTCP framing is not formatting**, so `/me` keeps working.
5. **Nothing left means nothing sent**, with `412` for `PRIVMSG`, as Solanum does for an empty result.
6. **No notice to the sender.**
7. **Only channel `PRIVMSG` and `NOTICE`.** **`PART`, `QUIT`, `TOPIC`, `KICK` and `AWAY` text therefore remains a way to show formatting** (for `AWAY`, through `away-notify`: numeric replies such as `301` already blank control bytes).
8. **Nobody is exempt**, operators and voiced members included.
9. **Existing restrictions first**, so their replies do not change.
10. **Off by default.** Every extension is off unless the configuration lists it, and `c` is advertised only while its extension is enabled, so the mode is not available out of the box.
11. **Failing open.** Formatting is cosmetic: losing messages would do more harm than letting some formatting through.
