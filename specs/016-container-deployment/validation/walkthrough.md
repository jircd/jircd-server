# Quickstart walkthrough (spec 016, T049)

Summaries only. Run on 2026-12-23 by the maintainer by hand with WeeChat 4.10.6, on Docker Desktop on Apple silicon (linux/arm64 images; the published native image is amd64). One user connected on the plaintext listener and one on TLS (throwaway self-signed certificate). Containers ran with `--read-only`. Helper scripts wrapped the [quickstart](../quickstart.md) commands, with other host ports and a configuration with both listeners.

Two builds were walked: `aff2aff`, then `46019c5` (after #202). A second by-hand session on 2026-12-23, with the same setup, covered `46019c5` on both images. By-hand results come from the client's logs and Docker's history. The script is a raw-socket client, run on both images of both builds.

| Quickstart item | JVM | Native |
|---|---|---|
| Registration over plaintext and TLS, join | by hand (`aff2aff`, `46019c5`) | by hand (`aff2aff`, `46019c5`) |
| Messages both ways | by hand (`aff2aff`, `46019c5`) | by hand (`aff2aff`, `46019c5`) |
| Topic | by hand (`aff2aff`); change announced from the user, shown with its setter on rejoin (`46019c5`) | by hand: change announced from the user (`46019c5`) |
| Outsider refused with 442 | by hand (`46019c5`) | script only |
| Valid SIGHUP reload: clients stay connected | by hand (`aff2aff`) | by hand (`aff2aff`) |
| Shutdown notice on `docker stop` | by hand (`46019c5`) | by hand (`aff2aff`, `46019c5`) |
| Exit status 0 on `docker stop` | by hand (`46019c5`) | by hand (`46019c5`) |
| Invalid reload: old configuration kept, WARN | reported done by hand (see below) | reported done by hand (see below) |
| Step 4: missing and unreadable configuration, exit 1 | reported done by hand (see below) | reported done by hand (see below) |

- The valid reload enabled `away-notify`, and both clients were offered it. Messages still flowed afterwards.
- `docker stop` with WeeChat open sent both clients the "Server shutting down" notice: on the native image of `aff2aff`, and on both images of `46019c5`.
- For the invalid reload and step 4, the maintainer reports the walkthrough as done on both images. There is no separate record of these, and the build is not recorded.
- The script covered every item of steps 2–4 on both images of both builds. On `46019c5` it also covered the topic source, a long topic cut to 512 bytes, and 442 for outsiders with `-t` and `+t`.

## Found

- #201: topic changes were announced from the server name. Its review also found that outsiders could set the topic of a `-t` channel. Both are fixed in #202.
- Quickstart step 4's `chmod 600` does not reproduce the unreadable-configuration failure on Docker Desktop for macOS, whose bind mounts ignore host permissions: the server starts. A Docker volume holding a root-owned mode-600 file reproduces it. The quickstart now says so.

## Not covered by hand

- The outsider refusal on the native image (script only).
- The valid reload on `46019c5` (script only).

## Measured separately

These were scripted, and are not part of the by-hand walkthrough.

- FR-011 (JVM image of `46019c5`): container limits of 256 MiB, 512 MiB and 1 GiB give a maximum heap of 192, 384 and 768 MiB (75%).
- SC-001: following the README with the published ghcr.io `jvm` image (revision `46019c5`) and the sample configuration from `main`: downloading the image without any local layers took 5 s, pulling it into Docker 3 s (some layers may have been cached), and from the configuration download to the first registered client under 1 s. The connection and machine affect these numbers; the budget is 5 minutes.
