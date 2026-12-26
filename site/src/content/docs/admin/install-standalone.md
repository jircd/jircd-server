---
title: Run a standalone server
description: Download a release archive, or build one from source, and run jircd without a container.
sidebar:
  order: 2
---

To run a release archive you need Java 25 and nothing else; check with `java -version`. The launcher uses `JAVA_HOME` if it is set, and otherwise `java` from the `PATH`. You need JDK 25 only to [build from source](#build-from-source).

## Download and unpack

```bash
curl -fLO https://github.com/jircd/jircd-server/releases/latest/download/jircd-server.tar
mkdir jircd
tar -xf jircd-server.tar -C jircd --strip-components 1
cd jircd
```

This gets the newest stable release; the [Download](../download.md) page has the zip and the release notes. The folder inside either archive is named after the version. `--strip-components 1` drops it, so these commands work for every release. If you use the zip, unzip it and go into that folder; on Windows, run `bin\jircd-server.bat`.

The `jircd` directory holds a `bin/jircd-server` launcher (and a `.bat` file) and every runtime dependency in `lib/`. The bundled capability and extension jars are in `lib/` too; the server finds them with `ServiceLoader` at startup.

## Run

The server takes the configuration path as its first argument, else from `JIRCD_CONFIG`, and defaults to `jircd.yaml` in the working directory. Without that file the server starts with built-in defaults, an open plaintext listener on port 6667, and logs a warning naming the path it tried; running from the wrong directory does the same. An empty file is valid and also loads every default, including a server name based on the machine's hostname. To use a public hostname, set `serverName` in the configuration. For a first run:

```bash
bin/jircd-server >jircd.log 2>&1 &
echo $! > jircd.pid
tail -f jircd.log
```

With no `listeners` entry the server listens on port 6667, plaintext. The PID is saved in `jircd.pid`; logs are written to `jircd.log`, and the startup log should say `jircd started as <serverName>` and report the listener. `tail -f` keeps showing new log lines; use a second terminal in this directory for the connection, reload and stop commands below. To use another file: `bin/jircd-server /path/to/jircd.yaml`, or `JIRCD_CONFIG=/path/to/jircd.yaml bin/jircd-server`; an argument wins. `JIRCD_SERVER_NAME` and `JIRCD_LISTEN_PORT` override the server name and, when the file defines no `listeners`, the port (see [environment variables](configuration.md#environment-variables); an empty value counts as unset). A file given as an argument or in `JIRCD_CONFIG` that is missing or unreadable makes the server exit with status 1 and a `Refusing to start:` line, as does a `jircd.yaml` that exists but cannot be read.

Then connect with any IRC client, or a raw TCP tool:

```bash
nc localhost 6667
```

Type these IRC lines into the `nc` session (or paste them there):

```text
NICK alice
USER alice 0 * :Alice
JOIN #lobby
```

For a one-command check that prints the welcome reply, run `printf 'NICK alice\r\nUSER alice 0 * :Alice\r\n' | nc -w 2 localhost 6667`.

The empty configuration enables no optional capabilities or extensions, only core protocol behaviour. To turn on capabilities, hostname cloaking or in-band administration (`OPER`, `REHASH`), see [Configuration](configuration.md).

Reload the configuration with `kill -HUP "$(cat jircd.pid)"`. Check the new `jircd.log` entry: a clean reload logs `Configuration reloaded via SIGHUP`, a rejected reload logs `SIGHUP reload failed, running configuration left untouched`, and a partial reload warns `Configuration reloaded via SIGHUP, but could not apply <extension>: <reason>`; the configuration applied, but that extension change did not, so fix it and reload again. Stop with `kill -TERM "$(cat jircd.pid)"` (or Ctrl-C if running in the foreground); see [Reload and stop](reload-stop.md).

## Build from source

Building needs JDK 25. From a checkout of the [repository](https://github.com/jircd/jircd-server):

```bash
./gradlew :jircd-server:installDist
cd jircd-server/build/install/jircd-server
```

That directory has the same `bin/` and `lib/` as an unpacked archive, so [Run](#run) applies to it too. `distZip` and `distTar` produce the archives in `jircd-server/build/distributions/`. The published ones are on the [Releases page](https://github.com/jircd/jircd-server/releases): pushing a `vX.Y.Z` tag builds and publishes them with the [release workflow](https://github.com/jircd/jircd-server/blob/main/.github/workflows/release.yml).

`./gradlew :jircd-server:run` is for development only: it stays attached to Gradle and reads `jircd-server/jircd.yaml` if it exists; without it, it starts with built-in defaults, an open plaintext listener on port 6667, and a warning.

To run in a container instead, see [Run jircd in a container](install-container.md).
