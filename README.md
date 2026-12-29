# JIRCD

[![License: Apache 2.0](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)
[![Latest release](https://img.shields.io/github/v/release/jircd/jircd-server?include_prereleases&sort=semver)](https://github.com/jircd/jircd-server/releases)
[![Quality gate status](https://sonarcloud.io/api/project_badges/measure?project=jircd_jircd-server&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=jircd_jircd-server)
[![Bugs](https://sonarcloud.io/api/project_badges/measure?project=jircd_jircd-server&metric=bugs)](https://sonarcloud.io/summary/new_code?id=jircd_jircd-server)
[![Code Smells](https://sonarcloud.io/api/project_badges/measure?project=jircd_jircd-server&metric=code_smells)](https://sonarcloud.io/summary/new_code?id=jircd_jircd-server)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=jircd_jircd-server&metric=coverage)](https://sonarcloud.io/summary/new_code?id=jircd_jircd-server)
[![Duplicated Lines (%)](https://sonarcloud.io/api/project_badges/measure?project=jircd_jircd-server&metric=duplicated_lines_density)](https://sonarcloud.io/summary/new_code?id=jircd_jircd-server)

JIRCD is a modular IRCv3 chat server written in Java. It serves standard IRC clients over plaintext
and TLS connections, and can be extended without changing its core.

Core protocol behavior, including `cap-notify`, is always present. Optional capability providers,
hostname cloaking, formatting stripping and in-band administration are off by default. An
administrator enables them in the configuration file; they can also be switched on or off without a
restart. See [jircd.org](https://jircd.org/) for an overview and guides.

## IRC support

- RFC 1459 and RFC 2812 client protocol, with IRCv3 capability negotiation (`CAP` 302); UTF-8 only.
- Channels, private and channel messages, away status, user lookup and server information commands.
- Channel modes `b e I k l i m n p s t`, member modes `o v` and user modes `i o w`. The optional
  `strip-formatting` extension adds `c`, which removes formatting codes from channel messages.
- IRCv3 capabilities: `message-tags`, `server-time`, `echo-message`, `away-notify`, `batch`,
  `multi-prefix`, `userhost-in-names` and `cap-notify`.
- A single server: it does not link to other servers, and it has no accounts, SASL or services such
  as NickServ.

See [the full table of commands and features](https://jircd.org/#irc-support).

## Quick start: container

Images are published to GitHub Container Registry as `ghcr.io/jircd/jircd-server`. The `jvm` image
supports `linux/amd64` and `linux/arm64`. It follows the `main` branch, while `latest` is the JVM
image of the newest stable release; to stay on one version, use its number without the `v` as the
tag (`X.Y.Z`), from the [releases page](https://github.com/jircd/jircd-server/releases).

To try it, no configuration file is needed:

```bash
docker run --rm -p 6667:6667 ghcr.io/jircd/jircd-server:jvm
```

That server is open to anyone who can reach port 6667, and it does not encrypt: built-in defaults
mean a plaintext listener and a warning in the log. The same happens when you meant to mount a
configuration and did not, or mistyped the mount target: the server cannot detect it. A folder
mounted at `/etc/jircd` without `jircd.yaml` is refused.

The server name and port can be set without a file:

```bash
docker run --rm -p 6668:6668 -e JIRCD_SERVER_NAME=irc.example.org -e JIRCD_LISTEN_PORT=6668 \
  ghcr.io/jircd/jircd-server:jvm
```

`JIRCD_CONFIG` names another configuration file; a path given as an argument wins over it.
`JIRCD_SERVER_NAME` and `JIRCD_LISTEN_PORT` override the file. For all three, an empty value counts as
unset. `JIRCD_LISTEN_PORT` is refused when the file defines `listeners`, and `-p` only publishes the
port, so publish the one you set. See
[environment variables](https://jircd.org/admin/configuration/#environment-variables).

To configure it with a file, start with the
[sample configuration](https://github.com/jircd/jircd-server/blob/main/deploy/container/jircd.yaml)
and put it, certificates and keys in `/srv/jircd`:

```bash
docker pull ghcr.io/jircd/jircd-server:jvm
docker run -d --read-only -p 6667:6667 -p 6697:6697 \
  -v /srv/jircd:/etc/jircd:ro --name jircd ghcr.io/jircd/jircd-server:jvm
```

The default configuration listens on port 6667 without TLS. Port 6697 is available only when you
configure a TLS listener. The container runs as uid/gid 65532; mounted configuration and key files
must be readable by that user. See [container installation](https://jircd.org/admin/install-container/)
for image tags, permissions, native images, Compose and logging.

## Quick start: standalone

You need Java 25 to run the newest stable release (check with `java -version`):

```bash
curl -fLO https://github.com/jircd/jircd-server/releases/latest/download/jircd-server.tar
mkdir jircd
tar -xf jircd-server.tar -C jircd --strip-components 1
cd jircd
bin/jircd-server
```

Without a `jircd.yaml` in the working directory, the server uses built-in defaults: an open,
unencrypted listener on port 6667, and a warning in the log. Running it from the wrong directory does
the same. See [standalone installation](https://jircd.org/admin/install-standalone/) for the zip,
configuration, reload and stop.

To build from source (JDK 25), run `./gradlew :jircd-server:installDist`, then `bin/jircd-server` in
`jircd-server/build/install/jircd-server`. To develop, use `./gradlew :jircd-server:run` (it reads
`jircd-server/jircd.yaml` if it exists).

## Connect

In an IRC client, connect to the server address on port 6667 and choose a nickname. For a local
server, use `localhost`. A simple plaintext check with `nc` is:

```bash
nc localhost 6667
```

Once connected, type these IRC lines:

```text
NICK alice
USER alice 0 * :Alice
JOIN #lobby
PRIVMSG #lobby :hello
```

The server replies with a `001` welcome after registration.

For TLS, ask the server administrator for the TLS address and port, then enable TLS in the client.
See [Connect to jircd](https://jircd.org/user/connecting/) and [TLS connections](https://jircd.org/user/tls/).

## Guides

- [User Guide](https://jircd.org/user/connecting/): [commands](https://jircd.org/user/commands/),
  [capabilities](https://jircd.org/user/capabilities/), and [channel modes](https://jircd.org/user/channel-modes/)
- [Administrator Guide](https://jircd.org/admin/configuration/): [container](https://jircd.org/admin/install-container/),
  [standalone](https://jircd.org/admin/install-standalone/), [logging](https://jircd.org/admin/logging/),
  [reload and stop](https://jircd.org/admin/reload-stop/), [OPER protection](https://jircd.org/admin/oper-protection/),
  [connection limits](https://jircd.org/admin/connection-limits/), [MOTD and admin contact](https://jircd.org/admin/motd-admin-contact/),
  [listener backlog](https://jircd.org/admin/listener-backlog/), [administrator credentials](https://jircd.org/admin/admin-credentials/),
  and [SendQ](https://jircd.org/admin/sendq/)
- [Developer Guide](https://jircd.org/developer/build-test/): [modules](https://jircd.org/developer/modules/),
  [capability providers](https://jircd.org/developer/capability-provider/), and [contributing](https://jircd.org/developer/contributing/)
- [Extension API reference](https://jircd.org/api/)

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for how to contribute, and the [Code of Conduct](CODE_OF_CONDUCT.md).
Report security issues privately using the instructions in [SECURITY.md](SECURITY.md).

## License

Apache License 2.0; see [LICENSE](LICENSE).
