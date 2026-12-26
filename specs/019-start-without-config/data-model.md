# Data Model: Start Without a Configuration File

## ConfigurationSource (`jircd-core`)

| Field | Meaning |
|---|---|
| `path` | the file read at startup and on every reload |
| `whenAbsent` | `REFUSE` (given path), `DEFAULTS` (host default), `DEFAULTS_UNLESS_FOLDER` (image default) |

State: the reloader remembers whether a published configuration came from a file. It goes from no to yes and never back; once yes, an absent file is refused (spec FR-014). A rejected reload does not change it.

## Overrides (`jircd-core`)

| Field | Variable | Rule |
|---|---|---|
| `serverName` (optional) | `JIRCD_SERVER_NAME` | spec FR-008 |
| `listenPort` (optional) | `JIRCD_LISTEN_PORT` | spec FR-009 |

Fixed for the life of the process.
