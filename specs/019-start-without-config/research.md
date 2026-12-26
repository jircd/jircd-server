# Research: Start Without a Configuration File

Line numbers are as of commit d847242. `server/` is `jircd-server/src/main/java/net/jircd/server/`, `config/` is `jircd-core/src/main/java/net/jircd/core/config/`.

## Current behaviour

| Claim | Where |
|---|---|
| The path is `args[0]`, else `jircd.yaml`; no environment variable is read by the server | `server/JircdServerApplication.java` `main`; no `getenv` for settings in `*/src/main` |
| Missing, unreadable and unreadable-while-reading files refuse with three messages; `messageNaming` appends the path to other errors | `config/ConfigurationLoader.java` `load(Path)`, `config/ConfigurationException.java` |
| A directory fails in the read step (`IOException: Is a directory`, run on this machine with JDK 25 NIO), so it reports `Could not read configuration file:` | same `load(Path)` |
| An empty document loads every default | `ConfigurationLoader.load` (`rootObj == null ? Map.of()`) |
| With no `listeners`, `start()` opens one plaintext listener on 6667 on all addresses; the loader leaves the list empty | `JircdServerApplication.startLocked`, `ConfigurationLoader.parseListeners` |
| Default server name: the machine's host name, `.local` appended if undotted | `ConfigurationLoader.resolveServerName`, `dottedServerName` |
| `serverName` is only checked for a `.` and the reply budgets | `ConfigurationLoader.load`, `checkReplyBudgets` |
| SIGHUP and `REHASH` call `ConfigurationReloader.reloadWithOutcome()`, which re-reads one path through the same loader; reply budgets use the server name fixed at startup; listeners are not rebound | `server/SighupReloadHandler.java`, `config/ConfigurationReloader.java` `reloadSerialized`, admin `RehashCommandHandler.java` |
| `REHASH` and the SIGHUP log use `reloader.configPath()` | the same two files |
| Both image stages use `CMD ["/etc/jircd/jircd.yaml"]` after an exec-form `ENTRYPOINT` | `Dockerfile` |
| `--hostname` appears only in the issue, as Docker's flag; the server parses no options | `JircdServerApplication.main` |
| `ConfigurationFileErrorTest` uses the one-argument constructor, an explicit path, so it stays valid | `jircd-integration-tests/.../ConfigurationFileErrorTest.java` |
| `ContainerFailureTest.noConfigurationMounted` runs the image with nothing mounted and expects exit 1; it must change. Its other tests mount a file and stay valid | `.../container/ContainerFailureTest.java` |

## Docker, Compose, Kubernetes

Run on 2026-12-25 with Docker Desktop 29.10.2 (arm64) and Compose v5.8.1:

| Case | Result in the container | jircd outcome |
|---|---|---|
| Neither distroless base image has `/etc/jircd` (`docker export`, 0 entries) | folder absent unless mounted | — |
| `-v <missing dir>:/etc/jircd` | source created; empty folder | refuses |
| `-v <missing file>:/etc/jircd/jircd.yaml` | source created as a directory; a directory at the file's path | refuses |
| `--mount type=bind` with a missing source | container not created | never starts |
| Empty named volume at `/etc/jircd` | empty folder | refuses |
| Compose, short and long bind syntax, missing source | source created; empty folder | refuses |

Kubernetes, from its documentation (not run): a missing ConfigMap or key that is not `optional` keeps the pod from starting; an optional one gives an empty volume, so jircd refuses ([ConfigMap task](https://kubernetes.io/docs/tasks/configure-pod-container/configure-pod-configmap/)).

**Not detected** when no path is given (nothing is at `/etc/jircd`): no mount, a mistyped target (`/etc/jirc`), a manifest without its volume. **Refused although intended**: certificates mounted under `/etc/jircd` with no `jircd.yaml`.

## R1. How the server learns the image's default path

- **Decision**: the image sets `ENV JIRCD_IMAGE_CONFIG=/etc/jircd/jircd.yaml` and drops both `CMD` lines. When no path is given and the variable is set, it is the default path and the folder rule applies.
- **Rationale**: identical for the JVM and native variants (no `-D` handling to depend on), and it survives `--entrypoint` or a Kubernetes `command` override, which would drop an `ENTRYPOINT` flag and silently turn a mounted `/etc/jircd` into "start with defaults".
- **Alternatives**: a program option or system property in `ENTRYPOINT` (lost on override); `ENV JIRCD_CONFIG` (would count as given, so no default start); a marker file or a container-detection heuristic (guesswork).
- **Existing deployments**: a command that passes a path still reaches `args[0]`, which is a given path: unchanged, including `/dev/null`. Deployments with no command and a mounted file read the same file through the default.

## R2. Telling "absent" from "unusable"

- **Decision**: absent means `Files.notExists(path, NOFOLLOW_LINKS)`. The image folder is absent when `Files.notExists(path.getParent(), NOFOLLOW_LINKS)`. Both return `false` when the answer is unknown, which leads to the normal read and its refusal.
- **Rationale**: a dangling link (a broken Kubernetes projection) is something the operator put there, at the file or at the image folder. Catching `NoSuchFileException` alone would treat it as absent.

## R3. Where the overrides apply

- **Decision**: `ConfigurationLoader` takes the overrides and applies them inside `load`, for file and no-file loads alike. An overriding port becomes the one plaintext entry in `listeners`.
- **Rationale**: startup, SIGHUP and `REHASH` share that method, and budget checks see the effective name.
- **Alternative**: patch the `ServerConfiguration` afterwards (every reload path would need it, after validation).

## R4. Variable names

- Kubernetes adds `{SVCNAME}_SERVICE_HOST`, `{SVCNAME}_SERVICE_PORT` and Docker-links-style `{SVCNAME}_PORT=tcp://…` variables for Services in the pod's namespace ([Service docs](https://kubernetes.io/docs/concepts/services-networking/service/#environment-variables)). A Service `jircd` yields `JIRCD_PORT`; of the chosen names, only `JIRCD_LISTEN_PORT` can be produced this way, and only by a Service named `jircd-listen`.
