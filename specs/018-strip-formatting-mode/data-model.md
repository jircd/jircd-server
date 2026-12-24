# Data Model: Strip Formatting Mode (+c)

No stored data is added. The flag lives in `Channel.activeModes`, like other `BOOLEAN` flags.

## ChannelMode (contributed)

| Field | Value |
| --- | --- |
| `id` | `strip-formatting` |
| `flag` | `c` |
| `kind` | `BOOLEAN` |
| `gates` | `SEND` |
| `definedBy` | `strip-formatting` (the extension id) |

## Extension

`strip-formatting`, a `ServerExtension` with no extension point, user modes, commands or configuration keys.

## What is removed

| Byte | Meaning | Also removed after it |
| --- | --- | --- |
| `0x02` | bold | nothing |
| `0x03` | colour | 1–2 digits, then optionally `,` and 1–2 digits (only if a digit follows the comma) |
| `0x04` | hex colour | 6 hex digits, then optionally `,` and 6 hex digits |
| `0x07` | bell | nothing |
| `0x0F` | reset | nothing |
| `0x11` | monospace | nothing |
| `0x16` | reverse | nothing |
| `0x1B` | ANSI escape | nothing (`ESC[31m` leaves `[31m`) |
| `0x1D` | italic | nothing |
| `0x1E` | strikethrough | nothing |
| `0x1F` | underline | nothing |

`0x01` (CTCP framing), `0x06` and `0x17` are not in the set.

## Examples

`⟨03⟩` stands for the byte `0x03`.

| Input | Result |
| --- | --- |
| `⟨02⟩hi⟨0F⟩ there ` | `hi there ` |
| `⟨03⟩04,12red` | `red` |
| `⟨03⟩123` | `3` |
| `⟨03⟩04,hello` | `,hello` |
| `⟨03⟩,5` | `,5` |
| `⟨04⟩FF0000,00ff00x` | `x` |
| `⟨04⟩FF00 x` | `FF00 x` |
| `⟨04⟩FF0000,00x` | `,00x` |
| `⟨03⟩⟨02⟩12` | `12` |
| `ding⟨07⟩` | `ding` |
| `⟨1B⟩[31mred` | `[31mred` |

## Flag states on a channel

| Flag stored | Extension | `MODE #chan` shows `c` | Formatted message | `MODE ±c` by an operator |
| --- | --- | --- | --- | --- |
| no | disabled | no | unchanged | `472` |
| no | enabled | no | unchanged | sets or unsets |
| yes | enabled | yes | stripped | sets or unsets |
| yes | disabled | no | unchanged | `472` |

Disable and enable move a channel between the last two rows. The flag is lost only by `MODE -c`, when the channel empties or when the server stops.
