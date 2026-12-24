---
title: Channel modes
description: Channel mode letters supported by jircd and the parameter types they use.
sidebar:
  order: 5
---

Use `MODE #channel` to inspect channel modes. Only a channel operator can change them. Mode letters are grouped by how they use parameters:

| Mode | Meaning | Parameter |
| --- | --- | --- |
| `c` | Strip formatting codes from channel messages. Only available when the server offers it; see below. | None. |
| `b` | Add, remove or list ban masks. Matching users cannot join or send to the channel. | Mask when adding or removing; no parameter to list. |
| `e` | Add, remove or list ban exceptions. | Mask when adding or removing. |
| `I` | Add, remove or list invite exceptions. | Mask when adding or removing. |
| `i` | Invite-only channel. | None. |
| `k` | Channel key required to join. | Key when setting or unsetting. |
| `l` | Maximum number of channel members. | Limit when setting; none when unsetting. |
| `m` | Moderated channel: restricts who may speak. | None. |
| `n` | Restrict channel messages to members. | None. |
| `o` | Grant or remove channel operator status for a member. | Nickname. |
| `p` | Private channel visibility. | None. |
| `s` | Secret channel visibility. | None. |
| `t` | Restrict topic changes to channel operators. | None. |
| `v` | Grant or remove voice status for a member. | Nickname. |

`p` and `s` are mutually exclusive. List modes `b`, `e`, and `I` can be queried without a mode change. The server advertises the supported mode catalog in its registration features. Unsupported mode letters are rejected.

Mode changes use `MODE #channel +letters` or `MODE #channel -letters`, followed by parameters for the selected letters. The server checks each change against channel membership, operator permissions, and parameter requirements. A rejected change does not grant the requested privilege. See [Commands](commands.md) for other commands.

## Strip formatting (`+c`)

`+c` exists only while the administrator has enabled the [`strip-formatting` extension](../admin/configuration.md#capabilities-and-extensions). It is not enabled by default, and without it `MODE #channel +c` is rejected as an unknown mode (`472`).

While a channel has `+c`, the text of every `PRIVMSG` and `NOTICE` sent to it is delivered without these bytes:

| Byte | Meaning |
| --- | --- |
| `0x02` | Bold |
| `0x03` | Colour, with its one or two digit values (`4` or `04,12`) |
| `0x04` | Hex colour, with its six digit values (`FF0000` or `FF0000,00FF00`) |
| `0x07` | Bell |
| `0x0F` | Reset |
| `0x11` | Monospace |
| `0x16` | Reverse |
| `0x1B` | ANSI escape |
| `0x1D` | Italic |
| `0x1E` | Strikethrough |
| `0x1F` | Underline |

Only the `0x1B` byte of an ANSI sequence is removed, so `ESC[31m` arrives as the text `[31m`. All other text is unchanged, including trailing spaces and the CTCP byte `0x01`, so `/me` keeps working.

Everyone receives the same stripped text, your own echoed copy included, and no notice says that anything was removed. Operators and voiced members are not exempt. Bans, `+n` and `+m` apply first, with their usual replies. If only whitespace would be left, nobody receives the message: a `PRIVMSG` gets `412` and a `NOTICE` gets no reply. Should stripping ever fail, the original text is delivered.

`+c` does not cover `PART`, `QUIT`, `TOPIC`, `KICK` or `AWAY` texts, `TAGMSG` or direct messages, so those can still carry formatting.

Disabling the extension leaves `+c` stored on the channels that have it, but it has no effect, is not shown by `MODE`, and cannot be removed (`472`). Enabling the extension again brings it back for every channel that still exists. A channel loses its modes when it empties or the server stops.
