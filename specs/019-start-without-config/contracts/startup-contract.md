# Contract: configuration path, environment and messages

Applies to host installs and both image variants.

## Path

| Source | Counts as | File absent |
|---|---|---|
| first argument | given | refuse |
| `JIRCD_CONFIG` | given | refuse |
| image default (`JIRCD_IMAGE_CONFIG`, set by the image, not for operators) | default | refuse if the folder exists, else defaults |
| `jircd.yaml` in the working directory | default | defaults |

## Environment

`JIRCD_CONFIG`, `JIRCD_SERVER_NAME`, `JIRCD_LISTEN_PORT`. Empty means unset.

## Messages (stable wording)

WARN, after the listeners are up and after each applied reload that found no file:

`No configuration file at <path>; using built-in defaults. Plaintext (unencrypted) listener open on port <port>.`

`<port>` is the port actually bound.

Refusals, after `Refusing to start: ` at startup; the same text follows the reload failure prefix on SIGHUP and `REHASH`. The existing file messages are unchanged. New:

- `JIRCD_SERVER_NAME must contain a '.'`
- `JIRCD_SERVER_NAME must not contain whitespace or control characters or start with ':'`
- `JIRCD_SERVER_NAME is too long for the reply limits: <existing budget message>`
- `JIRCD_LISTEN_PORT must be a whole number from 0 to 65535`
- `JIRCD_LISTEN_PORT cannot be used when the configuration file defines listeners`
- `JIRCD_CONFIG is not a valid file path`

No message contains a variable's value, with one exception: the path in `JIRCD_CONFIG` is named by the existing file messages when the file cannot be used. Exit status is 1, as for any refused startup.
