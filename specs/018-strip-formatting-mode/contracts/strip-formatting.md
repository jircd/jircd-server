# Contract: Strip Formatting Mode (+c)

## Configuration

```yaml
server-extensions:
  strip-formatting: enabled   # default: not enabled
```

Reloadable, like the other extensions: a reload disables it when it says `disabled`, and leaves it as it was when the line is deleted.

## Wire behaviour

| Case | Result |
| --- | --- |
| `MODE #chan +c` / `-c` by an operator, extension enabled | echoed to the channel like other flags |
| same, not an operator | `482`, nothing changes |
| same, extension not enabled | `472 <nick> c :is unknown mode char to me` |
| `MODE #chan`, flag set and enabled | `324` includes `c` |
| `004`, `005 CHANMODES=<lists>,<k>,<l>,<flags>` | include `c` exactly while enabled |
| `PRIVMSG` or `NOTICE #chan` with formatting, `+c` | delivered with the text stripped, to everyone including an echo; no other reply |
| `PRIVMSG #chan`, only whitespace left after stripping | `412 <nick> :No text to send`; delivered to nobody |
| `NOTICE #chan`, only whitespace left after stripping | no reply, delivered to nobody |
| sender refused by `+n`, `+m` or a ban | the existing reply, nothing delivered |
| the transformation itself fails | original text delivered |
| `TOPIC`, `PART`, `QUIT`, `KICK`, `AWAY`, `TAGMSG`, direct messages | unchanged |

What is removed is listed in [data-model.md](../data-model.md): eleven bytes, with the colour values that follow `0x03` and `0x04`. Of an ANSI sequence only the `0x1B` byte goes.

## Extension API (`jircd-core`)

- `ServerExtension.transformChannelMessage(ChannelMode mode, String text)`: default returns `text`. Called only for a flag the extension contributes, that gates `SEND` and is set on the target channel, while the extension is enabled. Must be thread-safe, fast, non-blocking and safe after `stop()`, and must not keep the text.
  - The result may only remove code points from `text`; return `text` itself when nothing is removed.
  - A `RuntimeException`, a `LinkageError`, `null` or a result that is more than deletions is ignored: the text stays as it was. Any other `Error` is not treated as an extension failure and propagates, as for the server's other extension calls.
  - Core delivers nothing if the changed text is blank.
  - Several flags apply in flag-letter order.
- `ExtensionRegistry.register`: a channel mode letter names one mode. An extension that contributes a letter core or an already registered extension has is rejected with `IllegalArgumentException`, naming the letter and both owners. At startup discovery logs a warning and skips it.
- `MessageDelivery.authorize(sender, target, body, reportErrors)`: transforms `body`; deliver `AuthorizedTarget.body()`. The three-argument form is for messages without text; `deliver` throws `IllegalArgumentException` for a channel message whose body is not the authorized one.

The second point is a behaviour change for existing callers of the three-argument form that deliver text to a channel. The project is unreleased; the PR body gives the migration.
