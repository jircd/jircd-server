---
title: Generating an administrator credential
description: Create a bcrypt or Argon2id password hash for administratorCredentials and enable OPER.
sidebar:
  order: 11
---

`administratorCredentials` entries store a bcrypt or Argon2id password hash, never a plaintext password. They are used by `OPER`, which needs the `admin` extension enabled:

```yaml
server-extensions:
  admin: enabled
administratorCredentials:
  - username: admin
    hashedPassword: "$argon2id$v=19$m=15360,t=2,p=1$..."
```

Each entry needs a string `username` and `hashedPassword`. A reload applies changes to credentials. Startup and reload validate the complete supported hash format and its work bounds; an invalid credential rejects startup or the entire reload, leaving the active configuration unchanged. Errors identify the username and invalid parameter without printing the hash.

Accepted bcrypt hashes use `$2a$`, `$2b$` or `$2y$`, with cost 4–16 and exactly 53 bcrypt-base64 payload characters. The payload must be canonical: unused bits in the final salt and digest characters must be zero. Accepted Argon2id hashes use PHC version 19 (`v=19`), canonical decimal values for exactly `m`, `t`, `p` in that order, and canonical unpadded base64 salt and digest. The salt decodes to 8–64 bytes and the digest to 4–64 bytes. Memory `m` must be at least `8*p` and at most 1,048,576 KiB (1 GiB); iterations `t` must be 1–10; parallelism `p` must be 1–16. Password4j 1.8.4 defaults to a 64-byte salt and 32-byte digest; the [reference `argon2` CLI](https://github.com/P-H-C/phc-winner-argon2#command-line-utility) requires at least an 8-byte salt and defaults to a 32-byte digest.

OPER work increases with bcrypt cost and Argon2id memory and iterations, so a larger setting makes each OPER attempt slower. Password4j caches each Argon2 function by its parameter set and retains one full `m` buffer and a fixed executor for the life of the process. For `p > 1`, repeated checks grow the pool to `availableProcessors` daemon workers, which stay idle until the JVM shutdown hook stops the executor; one check runs at most `p` lanes at once. `p=1` uses the single-thread path and starts no executor workers. Peak heap is the sum of every cached `m` buffer plus one working copy of the largest `m`; the sum includes every distinct set loaded since process start, including sets removed by reload, and excludes Java array overhead. Startup and reload reject a configuration when this estimate exceeds half of `Runtime.maxMemory()`. Argon2id checks serialize process-wide. A queued OPER waits on its own connection thread; a started check runs to completion if its client disconnects. Parallel attempts can delay a legitimate OPER. Source-address lockout stops repeat failures from tracked sources at the configured threshold; the tracker holds at most 10,000 sources, then new sources use per-session failure counters (see [OPER protection](oper-protection.md)). The heap (`-Xmx`) or container memory limit must leave room for cached buffers, worker threads, and the server. The Docker image sets `-XX:MaxRAMPercentage=75` and has no fixed `-Xmx`; no deployment memory limit is configured in `deploy/`. Avoid configuring many distinct Argon2id parameter sets, especially at high memory values.

## Generate a hash

Use `jshell` against the jars bundled with a standalone server ([Run a standalone server](install-standalone.md)). `jshell` comes with a JDK, not with a Java runtime alone. From the server's directory, the one that holds `bin/` and `lib/` (an unpacked archive or a source build):

```bash
jshell --class-path "lib/*"
```

```java
jshell> /set feedback concise
jshell> char[] password = System.console().readPassword("Password to hash: ");
jshell> String argon2Hash = com.password4j.Password.hash(new String(password)).withArgon2().getResult();
jshell> String bcryptHash = com.password4j.Password.hash(new String(password)).withBcrypt().getResult();
jshell> java.util.Arrays.fill(password, '\0');
jshell> System.out.println(argon2Hash);
$argon2id$v=19$m=15360,t=2,p=1$...
jshell> System.out.println(bcryptHash);
$2b$10$...
jshell> /exit
```

`readPassword` prompts without echoing the password or adding it to JShell's command history. Concise feedback prevents JShell from displaying variable values; the two explicit print calls show only the hashes. Run this in an interactive terminal where `System.console()` is available. Paste either printed value into that credential's `hashedPassword` field. OPER verification uses the parameters encoded in the hash, so hashes generated with other bcrypt costs or Argon2id parameters also work. Only the `$argon2id$` Argon2 variant is accepted: `$argon2i$` and `$argon2d$` hashes are rejected at startup, not silently ignored.

Password4j may print WARN lines about missing `psw4j.properties`; they are harmless for these default hash calls.

Also read [OPER protection](oper-protection.md): it explains the lockout and the `operRequireTls` setting.
