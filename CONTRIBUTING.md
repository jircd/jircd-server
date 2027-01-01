# Contributing to JIRCD

Thanks for your interest in contributing. This project follows a
spec-driven workflow, so the process looks a little different from a
typical "fork, code, PR" project — please read this before opening an
issue or PR.

## Ground rules

- Be respectful and constructive. See our [Code of Conduct](CODE_OF_CONDUCT.md).
- Found a security issue? Do **not** open a public issue — see
  [SECURITY.md](SECURITY.md) instead.

## How this project works

Every feature is fully specified and planned before any code is written.
The artifacts for the current feature live under `specs/<feature>/`:

- `spec.md` — the *what* and *why*, written for anyone to review, with no
  implementation details
- `plan.md`, `research.md`, `data-model.md`, `contracts/` — the *how*,
  including the technical decisions and their rationale
- `tasks.md` (once generated) — the ordered, reviewable breakdown of
  implementation work

This means:

- **Spec changes come first.** If you're proposing new behavior or
  disagree with existing behavior, open an issue (or discuss on an
  existing one) referencing the relevant section of `spec.md` before
  writing code. Changes to requirements should land in the spec, not
  just in a PR description.
- **Implementation should trace back to the spec.** A PR that adds
  behavior not described in `spec.md`/`plan.md` will likely be asked to
  either update those documents first or narrow scope to what's already
  specified.
- The project's non-negotiable engineering principles (code quality,
  testing, UX consistency, performance) are recorded in the
  [constitution](.specify/memory/constitution.md). Reviews are expected to
  check compliance with it, not just correctness.

## Making a change

1. **Check the spec first.** Read `specs/001-ircv3-server/spec.md` (and
   `plan.md` if your change touches architecture) to understand current
   scope and decisions already made.
2. **Open an issue** describing what you want to change or add, if one
   doesn't already exist. For anything beyond a small fix, wait for
   discussion before investing in an implementation — it saves rework on
   both sides.
3. **Fork and branch** from `main`.
4. **Write tests first** for the behavior you're adding or fixing —
   see the constitution's Testing Standards principle. Tests must be
   deterministic; no flaky timing-based assertions.
5. **Keep changes focused.** One logical change per PR. Unrelated
   formatting or refactoring should be a separate PR.
6. **Open a PR against `main`**, describing what changed and why (not
   just what). Link the issue and, if relevant, the spec/plan section the
   change implements. If the PR fully resolves the issue, use a closing
   keyword (e.g. `Closes #4`) so it closes automatically on merge, and
   remove any now-stale planning labels (`deferred`, `roadmap`, etc.)
   from the issue as part of the same PR — don't leave sync-up as a
   separate manual pass after the fact.

## Code style

Formatting and static analysis (Spotless, SpotBugs, PMD — see
[`research.md`](specs/001-ircv3-server/research.md)) run as part of the
build and are expected to pass cleanly before review.

Java is formatted with google-java-format in AOSP style: 4-space
indentation, 8 for continuation lines, 100 columns. Don't format by hand;
run `./gradlew spotlessApply`.

After cloning, run these once. The first enables the repo's hooks:
pre-commit runs `spotlessCheck` before each commit, and commit-msg rejects
Claude session links in commit messages (CI checks PR descriptions too). The
second makes `git blame` skip the commits listed in `.git-blame-ignore-revs`, which
only reformat code. GitHub's blame view already skips them.

```sh
git config core.hooksPath .githooks
git config blame.ignoreRevsFile .git-blame-ignore-revs
```

## Releasing

Maintainers cut a release by pushing a tag matching `vX.Y.Z` (e.g. `v0.2.0`)
on a commit on `main`. [`.github/workflows/release.yml`](.github/workflows/release.yml)
then builds a standalone distribution stamped with that version (overriding
the `-SNAPSHOT` version in `gradle.properties` for the build) and publishes
it as a draft GitHub Release with the `distZip`/`distTar` archives attached,
plus copies under the fixed names `jircd-server.zip` and `jircd-server.tar`.
The release becomes public only after the JVM image has passed its smoke test
and been pushed to GHCR as `X.Y.Z` and `X.Y.Z-jvm` (the same image). The native
image is also smoke-tested and pushed as `X.Y.Z-native`, but its failure does
not hold up the public release.

A stable release (no hyphen) also points the `latest` image tag at the JVM image
of the newest stable release. A fix for an older version, such as `v0.1.1`
released after `v0.2.0`, is not marked as the latest release and leaves `latest`
where it is.

A pre-release uses a hyphenated version, such as `v0.2.0-beta.1`. Its GitHub
Release is marked as a pre-release, so it is not shown as the latest release.
To cut one, on an up-to-date `main`:

```sh
git tag v0.2.0-beta.1
git push origin v0.2.0-beta.1
```

Push only the tag. Do not create the release on GitHub by hand: the workflow
creates a draft, and stops with an error if any release already exists for the
tag. Do not move or delete the tag while its draft exists. Re-run failed jobs
only for causes outside the tagged commit; a rerun uses the same commit and
workflow. If a code or workflow fix is needed, delete any draft and cut a new
version from the fixed commit. Images already pushed for the failed version
stay published.

- **`release`**: for an outside cause, if it failed or was cancelled and left
  a draft, delete the draft on GitHub, keeping the tag, before rerunning.
- **`smoke-jvm`, `publish-jvm` or `publish-release`**: the draft stays
  unpublished. A failed `publish-release` means the JVM image is already
  pushed.
- **`tag-latest`**: the release is public; use **Re-run failed jobs**.
- **Native smoke or publish job**: its failure does not block publication after
  `publish-jvm` succeeds.

Do not choose **Re-run all jobs**: the release job would encounter the draft
from the first run and stop at the duplicate-tag check.

When changing the release workflow, run `bash .github/tests/release-workflow/check.sh`.

## Questions

Open a [discussion or issue](../../issues) if anything above is unclear.

## Dependency security

Dependabot opens grouped weekly PRs for Gradle and GitHub Actions updates (at
most a few open at a time). Version bumps must also refresh the dependency
verification files. Key servers are disabled, so a missing signing key fails
`./gradlew build` instead of being fetched. Add the key to
`gradle/verification-keyring.keys` (or, for an unsigned artifact, a checksum to
`gradle/verification-metadata.xml`) as described under "Dependency
verification" in [`AGENTS.md`](AGENTS.md), and check that the diff only adds the
new entries and removes the old ones.

A Dependabot Gradle wrapper bump must also update `distributionSha256Sum` in
`gradle/wrapper/gradle-wrapper.properties`. Use the SHA-256 checksum for the
matching `-bin.zip` from [Gradle's release checksums](https://gradle.org/release-checksums/)
and regenerate the wrapper with
`./gradlew wrapper --gradle-version <version> --gradle-distribution-sha256-sum <sha256>`.
The official checksum is also published at
`https://services.gradle.org/distributions/gradle-<version>-bin.zip.sha256`.

The `Dependency security` workflow submits the Gradle dependency graph on every
push to `main` (feeding Dependabot alerts) and runs `dependency-review-action`
on pull requests, failing on newly introduced `high` or `critical`
vulnerabilities. To accept an advisory that does not apply to jircd, add its ID
to `allow-ghsas` in `.github/workflows/dependency-security.yml` with a comment
stating why it is not exploitable here and when to revisit it; a maintainer
reviews that in the PR.
