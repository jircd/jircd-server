---
title: Run jircd in a container
description: Pull or build the jircd image, mount a configuration, and reload or stop the server.
sidebar:
  order: 1
---

Images are published to the GitHub Container Registry as `ghcr.io/jircd/jircd-server` in two variants. The JVM variant is the supported one (linux/amd64 and linux/arm64). The [native variant](#the-native-variant) is experimental (linux/amd64 only).

## Image tags

| Tag | Points at |
| --- | --- |
| `latest` | JVM image of the newest stable release |
| `jvm` | the latest `main` build of the JVM variant that passed CI |
| `jvm-sha-<7 hex>` | the JVM build of that `main` commit; never moves |
| `X.Y.Z-jvm`, `X.Y.Z` | JVM image of release `vX.Y.Z`; never moves |
| `native` | the latest `main` build of the native variant that passed CI |
| `native-sha-<7 hex>` | the native build of that `main` commit; never moves |
| `X.Y.Z-native` | native image of release `vX.Y.Z`; never moves |

`latest` is always the JVM variant. It changes at each stable release, so pulling it again can upgrade your server; to stay on one version, use its `X.Y.Z` tag. Pre-releases and fixes for older versions don't move it.

`jvm` and `native` can stay on an older build: a commit skips moving them when a newer commit is already on `main`, so if that newer commit then fails CI, the tags stay put until a later `main` build passes. A release's native image is published only if its own smoke test passes, independently of the JVM image.

## Start it

Ensure Docker Engine is running before pulling or starting the image.

To try the server, no configuration file is needed:

```bash
docker run --rm -p 6667:6667 ghcr.io/jircd/jircd-server:jvm
```

It uses built-in defaults: a plaintext listener on port 6667 that anyone who can reach it may use, no operator credentials and no optional capabilities or extensions. It logs a warning saying so. **A forgotten mount is not detected.** The same happens with no `-v` at all, a mistyped mount target (such as `/etc/jirc`) or a manifest that lost its volume. To make the file required, pass its path as the command (`docker run … ghcr.io/jircd/jircd-server:jvm /etc/jircd/jircd.yaml`): a forgotten mount then refuses to start. A folder mounted at `/etc/jircd` without `jircd.yaml` is refused, including one that holds only certificates.

To set the server name or the port without a file, use [environment variables](configuration.md#environment-variables):

```bash
docker run --rm -p 6668:6668 -e JIRCD_SERVER_NAME=irc.example.org -e JIRCD_LISTEN_PORT=6668 \
  ghcr.io/jircd/jircd-server:jvm
```

Without `JIRCD_SERVER_NAME` or a `serverName`, the name is the container's host name, with `.local` appended if it has no dot. An empty value counts as unset. Both variables override a mounted file, except that `JIRCD_LISTEN_PORT` is refused when the file defines `listeners`, as the sample below does. `-p` publishes a port and does not change what the server binds, so publish the port you set.

Create `/srv/jircd` and download the sample as a raw YAML file. Edit `serverName` to a hostname that identifies your server, then keep the configuration, certificates and keys outside the repository:

```bash
sudo mkdir -p /srv/jircd
sudo curl -fsSLo /srv/jircd/jircd.yaml https://raw.githubusercontent.com/jircd/jircd-server/main/deploy/container/jircd.yaml
sudoedit /srv/jircd/jircd.yaml
```

The sample sets `serverName: irc.example.org`; replace it with your server's hostname.

```bash
docker pull ghcr.io/jircd/jircd-server:jvm
docker run -d --read-only -p 6667:6667 -p 6697:6697 \
  -v /srv/jircd:/etc/jircd:ro --name jircd ghcr.io/jircd/jircd-server:jvm
docker logs --tail 50 jircd
```

The logs should include `jircd started as <serverName>` and a listener-started line. To check a plaintext listener, run `printf 'NICK alice\r\nUSER alice 0 * :Alice\r\n' | nc -w 2 localhost 6667`; a running server replies with a `001` welcome. Logs go to standard output and are available with `docker logs jircd`.

## Build the image yourself

From a clean checkout you need only a container runtime. A plain `docker build .` without `--target` builds the same JVM image:

```bash
docker build --target jvm -t jircd:jvm .
docker run -d --read-only -p 6667:6667 -p 6697:6697 \
  -v /srv/jircd:/etc/jircd:ro --name jircd jircd:jvm
```

`--target native` builds the native variant instead (`docker build --target native -t jircd:native .`). It compiles for your machine's architecture and needs several GB of memory and a few minutes.

## What to know

- **Configuration path.** With no path given, the server reads `/etc/jircd/jircd.yaml`, or uses built-in defaults when nothing is mounted at `/etc/jircd`. Pass another path as the container command, or set `JIRCD_CONFIG`, to use that file instead; it must exist. The command wins over `JIRCD_CONFIG`, which wins over the default. A refused configuration (a given file that is missing, unreadable, a directory or invalid, or a mounted `/etc/jircd` without `jircd.yaml`) makes the container exit with status 1 and a `Refusing to start:` line. See [Configuration](configuration.md) for every key.
- **User.** The server is PID 1 and runs as uid/gid 65532. Mounted files must be readable by that user (a private key: mode 640, group 65532), and the directory and all its ancestors must be traversable by it.
- **Ports.** 6667 (plaintext) and 6697 (TLS) are declared. The configured listeners decide what is bound, so publish what you configured. Port 6697 answers only once a TLS listener is configured.
- **Read-only root.** Nothing is written to the container's filesystem by default, so `--read-only` works. The working directory `/opt/jircd` is read-only: use absolute paths for every path in the configuration.
- **Logs.** They go to standard output (`docker logs jircd`). For a log file, mount a volume writable by uid 65532 and set `logging.file`, as in [Logging](logging.md): `mkdir -p /srv/jircd-logs && sudo chown 65532:65532 /srv/jircd-logs`, then `-v /srv/jircd-logs:/var/log/jircd` with `file: /var/log/jircd/jircd.log`. A new Docker named volume is root-owned, so the server refuses to start with it.
- **Reload and stop.** After editing the mounted file, run `docker logs --follow jircd` in one terminal, then reload with `docker kill -s HUP jircd` in another. Check the new log entry: a clean reload logs `Configuration reloaded via SIGHUP`, a rejected reload logs `SIGHUP reload failed, running configuration left untouched`, and a partial reload warns `Configuration reloaded via SIGHUP, but could not apply <extension>: <reason>`; the configuration applied, but that extension change did not, so fix it and reload again. Stop with `docker stop jircd` (see [Reload and stop](reload-stop.md)). A missing or unreadable configuration exits with status 1 and a `Refusing to start:` line. On Docker Desktop, wait a few seconds after saving the configuration before sending HUP: bind mounts can show the old file, or none, just after a change.
- **OPER.** Passwords must not cross the plaintext listener. The sample sets `operRequireTls: true`, so enable a TLS listener before using `OPER` ([OPER protection](oper-protection.md)).

## Compose

A minimal Compose file for the same setup (optional; the `docker run` above is enough):

```yaml
services:
  jircd:
    image: ghcr.io/jircd/jircd-server:jvm
    container_name: jircd   # so `docker kill -s HUP jircd` finds it
    read_only: true
    ports: ["6667:6667", "6697:6697"]
    volumes: ["/srv/jircd:/etc/jircd:ro"]
    stop_grace_period: 10s   # the default; the server drains within 8 s
```

## The native variant

`ghcr.io/jircd/jircd-server:native` runs the same server as a GraalVM native executable on distroless `base`, with the same configuration file, ports, user, signals and exit statuses as the JVM image: the container test suite runs unchanged against both. It is **experimental**:

- **Extensions are fixed at build time.** The nine built-in capabilities and extensions are compiled in and configured with `capabilities` and `server-extensions` as usual, but you cannot add or swap extension jars afterwards. Use the JVM image for that.
- **Serial garbage collector.** The executable uses GraalVM's default Serial GC and a heap that GraalVM sizes itself. Latency and throughput can differ from the JVM image under heavy load; CI records both side by side in the weekly load-test summary.
- **linux/amd64 only** for the published image. Build it yourself for another architecture.
- A native build or smoke-test failure fails CI, but a performance shortfall does not.

To run without a container, see [Run a standalone server](install-standalone.md).
