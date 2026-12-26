---
title: Download
description: Download the newest stable JIRCD release and start a server, or pull the container image.
---

- [jircd-server.zip](https://github.com/jircd/jircd-server/releases/latest/download/jircd-server.zip)
- [jircd-server.tar](https://github.com/jircd/jircd-server/releases/latest/download/jircd-server.tar)

Both links always give the newest stable release. See its [release notes](https://github.com/jircd/jircd-server/releases/latest), or [all releases](https://github.com/jircd/jircd-server/releases).

## Requirements

You need Java 25 to run the server, and nothing else. Check your version with `java -version`. If `JAVA_HOME` is set, the server uses that Java instead, so check `"$JAVA_HOME/bin/java" -version`.

## Start a server

```bash
curl -fLO https://github.com/jircd/jircd-server/releases/latest/download/jircd-server.tar
mkdir jircd
tar -xf jircd-server.tar -C jircd --strip-components 1
cd jircd
bin/jircd-server
```

If you use the zip, unzip it. The folder inside is named after the release's version. Go into that folder and run `bin/jircd-server`, or `bin\jircd-server.bat` on Windows.

Without a configuration file, the server starts with built-in defaults: an open, unencrypted listener on port 6667, reachable from the network. [Connect](user/connecting.md) with any IRC client. Press Ctrl-C to stop the server.

To configure the server, run it in the background, reload it or stop it, see [Run a standalone server](admin/install-standalone.md).

## Container image

```bash
docker pull ghcr.io/jircd/jircd-server:latest
```

The `latest` tag is the JVM image of the newest stable release. An `X.Y.Z` tag, where `X.Y.Z` is a release's version number, stays on that version. The `jvm` tag follows the `main` branch. See [Image tags](admin/install-container.md#image-tags), and [Run jircd in a container](admin/install-container.md) to start it.
