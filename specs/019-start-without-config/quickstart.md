# Quickstart & Validation: Start Without a Configuration File

Expected messages and rules: [contracts/startup-contract.md](contracts/startup-contract.md).

## 1. Automated

```bash
./gradlew build
docker build --target jvm -t jircd:jvm .
./gradlew :jircd-integration-tests:containerTest -Djircd.image=jircd:jvm
# repeat both with --target native and jircd:native
```

## 2. Standalone, no file (story 1)

```bash
./gradlew :jircd-server:installDist
dist=$PWD/jircd-server/build/install/jircd-server
empty=$(mktemp -d) && cd "$empty" && "$dist/bin/jircd-server"
```

Expected: the warning with port 6667; a client registers. A given missing path (`"$dist/bin/jircd-server" nope.yaml`) exits 1.

## 3. Container (story 1)

```bash
docker run --rm -p 6667:6667 jircd:jvm                  # warning, serves
empty=$(mktemp -d) && chmod 755 "$empty"                   # uid 65532 must be able to search it
docker run --rm -v "$empty:/etc/jircd:ro" jircd:jvm     # Configuration file not found, exit 1
docker image inspect jircd:jvm --format '{{json .Config.Cmd}}'   # null
```

## 4. Environment (story 2)

```bash
docker run --rm -p 7000:7000 -e JIRCD_SERVER_NAME=irc.example.org -e JIRCD_LISTEN_PORT=7000 jircd:jvm
docker run --rm -e JIRCD_LISTEN_PORT=abc jircd:jvm      # refuses, names the variable only
```
