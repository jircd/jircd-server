# Contract: jircd container image

**Feature**: 016-container-deployment. This contract applies to both variants (`jvm`, `native`). Changing any item is a user-facing change under constitution Principle III.

## Image reference

`ghcr.io/jircd/jircd-server:<tag>`

| Tag | Points at | Mutable |
|---|---|---|
| `jvm-sha-<7 hex>` / `native-sha-<7 hex>` | the build of that `main` commit | no |
| `jvm` / `native` | the latest `main` build that passed CI. Immutable sha tags are pushed for every `main` commit by the publish job, outside any concurrency group. Moving the tag is done by a separate retag job, serialized per variant (retagged from the sha tag, so a skipped intermediate commit is harmless), and only if the commit is still the tip of `main` (a best-effort check, not atomic with the retag: a tag can briefly stay one commit behind until the next publish) | yes |
| `latest` | the JVM image (`X.Y.Z`) of the highest stable release version. Moved by the release workflow without a rebuild, which also marks that release as GitHub's latest if another one is marked; pre-releases and fixes for older versions don't move it. GitHub publishes a release draft only after the JVM image is pushed; native publication is independent | yes |
| `X.Y.Z-jvm` / `X.Y.Z-native` / `X.Y.Z` (= jvm) | release `vX.Y.Z`; the GitHub release becomes public after the JVM image is pushed | no |

The `jvm` tags, `latest` and `X.Y.Z` are published for linux/amd64 and linux/arm64. The `native` tags are published for linux/amd64 only, and the variant is experimental.

## Runtime contract

| Item | Value |
|---|---|
| Process | The server is PID 1. There is no init or shell wrapper |
| User | uid 65532, gid 65532 (`nonroot`) |
| Configuration path | `/etc/jircd/jircd.yaml` when no path is given (spec 019); the image has no default command; any other path can be passed as the command |
| Environment | `JIRCD_CONFIG`, `JIRCD_SERVER_NAME` and `JIRCD_LISTEN_PORT`, all optional ([spec 019's startup contract](../../019-start-without-config/contracts/startup-contract.md)) |
| Ports declared | `6667/tcp` (plaintext), `6697/tcp` (TLS). These are only declarations: the configured listeners decide what is bound |
| Writable paths needed by default | none. The image runs with `--read-only` |
| Logs | `logging.console` and `logging.file` are independent ([logging-config.md](logging-config.md)): by default standard output only; with `logging.file` set and console not turned off, both; only `console: false` removes standard output |
| Recommended mounts | `/etc/jircd/` read-only (configuration, TLS certificate and key, MOTD). Mounted files must be readable by uid 65532 (key: mode 0640, group 65532) and their parent directories traversable by it. A writable volume only if `logging.file` is used, for example `/var/log/jircd`, writable by uid 65532 |
| Working directory | `/opt/jircd`; relative paths in the configuration resolve here (read-only) |

Not detected: no mount, a mistyped mount target, or a manifest that lost its volume starts an open plaintext server with a warning. Passing the path as the command (`/etc/jircd/jircd.yaml`) makes the file required, so a forgotten mount then refuses.

## Signals

| Signal | Effect |
|---|---|
| `HUP` (`docker kill -s HUP`) | Reload the configuration, the same as on a host install. An invalid configuration is rejected and the running one is kept |
| `TERM` (`docker stop`) / `INT` | Stop accepting connections, then send every client `ERROR :Closing Link: <host> (Server shutting down)` and close the connections. The application drains within 8 s, inside Docker's default 10 s stop window; clients that cannot drain in time, and connections with no session yet at the deadline, are force-closed without the `ERROR` and counted in a WARN; a session already disconnecting for another reason (QUIT, EOF, KILL, timeout) keeps that outcome and gets no `ERROR`. A listener that fails to close is logged as incomplete cleanup and not retried (the process exits right after). Exit status 0 |

Only connections the server has accepted are told why. A connection that has completed the TCP handshake but still waits in the kernel's accept queue when the listener closes is reset by the operating system: its client sees a reset and no `ERROR`. Clients should treat a reset on a connection that never got a welcome as a refused connection.

## Exit status

| Status | Cause |
|---|---|
| 0 | Normal shutdown on TERM or INT |
| 1 | Startup refused: a given configuration missing; configuration unreadable, a directory or invalid; `/etc/jircd` mounted without `jircd.yaml`; a listener could not bind, or a TLS certificate could not be loaded. The single log line before exit starts with `Refusing to start:` and names the path or setting |

## Startup error messages (stable wording)

- `Refusing to start: Configuration file not found: <path>`
- `Refusing to start: Configuration file not readable by this user: <path>`
- `Refusing to start: <setting>: <reason>`: the existing validation messages, unchanged

With nothing mounted at `/etc/jircd` and no path given, startup is not refused: see spec 019's [startup contract](../../019-start-without-config/contracts/startup-contract.md).

## Image metadata (OCI labels)

`org.opencontainers.image.source`, `org.opencontainers.image.revision`, `org.opencontainers.image.version`, `org.opencontainers.image.licenses=Apache-2.0`, `org.opencontainers.image.title=jircd`, and `org.opencontainers.image.description`, which names the variant.

## Native variant differences (documented, not contract breaks)

- Capabilities and server extensions are fixed when the executable is built.
- It uses the GraalVM Community Edition Serial garbage collector.
- Its support status is experimental (spec FR-016).
