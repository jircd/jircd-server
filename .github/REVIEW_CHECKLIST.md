# Pre-PR review checklist

SonarCloud, Sourcery and CodeRabbit review PRs within their limits: SonarCloud only when the PR's workflow has `SONAR_TOKEN`, so not on PRs from forks; Sourcery not on PRs over 150,000 diff characters or once the author's weekly budget is used up (see AGENTS.md); CodeRabbit up to its hourly review allowance, and only on request while the repository has fewer than 10 stars. This list collects what the bots flagged on this repo's merged PRs: SonarCloud and Sourcery on #28–#94, and CodeRabbit from #130 on. Check a change against it before the PR opens. Numbers in brackets are example PRs. When a PR or stack merges, add its recurring findings here (see AGENTS.md, "Review rounds on a PR").

## SonarCloud rules this repo keeps hitting

Most frequent first. The gate fails on new issues, and non-gating ones get fixed before merge too.

Main code:

- **S7467**: an unused catch parameter is `_` (`catch (IOException _)`). With S7466, an unnamed local is `var _`.
- **S1186**: an empty method body gets a comment saying why it is empty.
- **S3077**: no `volatile` field of a non-thread-safe type (a lambda, a collection, a mutable object). Use `AtomicReference` or a final thread-safe type.
- **S6878 / S6916 / S6880**: use record deconstruction patterns rather than accessor calls, a `when` guard rather than a lone `if` in a pattern case, and `switch` rather than an `if`/`else` chain on one variable.
- **S1612**: a lambda that only calls a method becomes a method reference.
- **S3776**: keep cognitive complexity at 15 or less per method; extract helpers.
- **S1130**: no `throws` clause for an exception the body cannot throw.
- **S2445**: synchronize only on `private final` fields.
- **S3358**: no nested ternaries.
- **S2093**: close resources with try-with-resources.
- **S1192**: a string literal used three or more times becomes a constant.
- **S1181**: do not catch `Throwable` or `Error`. Catch `RuntimeException` or the specific exception at an extension boundary.
- **S2629**: no string building or method calls in log arguments; use `{}` placeholders and guard costly ones with `isXxxEnabled()`.
- **S6353**: regex classes are concise (`\d`, not `[0-9]`).
- **S8688**: pass a `ZoneId` or `Clock` to `.now()`.
- **S127**: do not change a `for` loop's counter or bound inside the body.
- Also seen: S1858 (`toString()` on a String), S1481 (unused local), S1117 (a local shadowing a field), S1125 (redundant boolean literal), S3824 (`computeIfAbsent` instead of `get` plus a null check), S6126 (text blocks for multi-line strings), S107 (more than seven parameters).

Tests:

- **S5778 / S5783**: an `assertThrows` / `assertThatThrownBy` lambda contains exactly one call that can throw; build the arguments before it.
- **S2925**: no `Thread.sleep` in tests; wait on a condition (a latch, polling with a deadline, or Awaitility if it's already a dependency).
- **S5853**: chain consecutive AssertJ assertions on the same subject.
- **S5841**: assert `isNotEmpty()` before `allMatch` / `allSatisfy` / `doesNotContain`.
- **S3415**: the computed value goes in `assertThat(...)`, the expected literal in the matcher.
- **S1130**: a test declares only the checked exceptions its body can throw; drop a leftover `throws Exception` (#152).
- **S2699**: every test asserts something.
- **S5838**: use AssertJ's dedicated assertion (`hasSize`, `isEmpty`, `contains`) rather than `isEqualTo` on a derived value.

## What Sourcery keeps finding

Check the diff for each of these before opening the PR.

- **Failure and cleanup paths.** When a constructor, bind, accept, close or extension call fails midway, everything already opened gets closed and every registration gets undone: listeners, sockets, sessions, nickname claims, channel members. A retry or second close must not stop a running server or truncate queued output. Cleanup runs for an `Error` too, and its own failure is suppressed on the original one rather than replacing it. No extension call sits between claiming a resource and recording who owns it. [#36, #39, #59, #63, #80, #81, #84, #210]
- **Concurrency and reload.** A reader sees either the old or the new configuration, never a mix of the two. Already-accepted connections keep the limits they were accepted under unless the contract says otherwise. Fan-out reads capability and membership state that is consistent for each recipient. Check races around the last member leaving, a reload while a command runs, and echoes built from a stale snapshot. A value captured before waiting on a lock or queue, or read after the event it describes, can be stale: re-check or capture it at the right moment (an OPER check that waited still used replaced credentials; a join notice read a later away state). Read a value used on several lines of one reply, such as a changeable nickname, once. [#52, #62, #63, #79, #88, #186, #199, #240]
- **Protocol size limits.** Every reply fits the 512-byte command section, or is fitted or skipped with a specific WARN; never a silent drop by the writer. Bound reads of operator-supplied files (MOTD), output bursts against SendQ, and log volume per repeated request. Size a message to other users with the sender's full `nick!user@host`, not the server name; a limit counted in characters can exceed the byte budget, and text cut to nothing must not read as a clear. [#52, #62, #87, #92, #94, #199, #202]
- **Hostile or oversized input.** Bound CPU and memory: no backtracking blow-up, no allocation that grows with the input before the cap applies, no per-member work repeated on each JOIN. Treat equivalent masks as the same entry. Expensive checks an unauthenticated client can trigger (password hashing) have bounded concurrency, memory and queueing, so they can't exhaust the heap or block other clients. [#52, #88, #91, #92, #186]
- **Extension boundaries.** Decide what happens when extension code throws or returns bad data, and keep core state consistent when it does (no empty channel left behind, no lost JOIN outcome, no crash on an unexpected mode kind). A failure must not grant access (refuse when the check can't be made) or reveal what the extension hides. Two extensions can't claim the same channel mode letter. A hostname from an extension that becomes a middle parameter must not start with `:`, be empty or contain whitespace. [#52, #61, #88, #92, #206, #207, #210, #240]
- **Validation edge cases.** Treat empty, null, negative, zero, duplicate and out-of-range values explicitly: an empty parameter, an explicit `null` YAML section, a missing bind address (which binds every interface only where the contract says so, as for `ServerConfiguration.Listener`), a negative limit, a duplicate CAP offer, an empty CAP REQ. Validate every configuration source, including reload and constructors. A key-against-certificate check picks its signature algorithm from the key type (RSA, EC, EdDSA) and skips unknown types, with a test for each. A keystore scan matches `PrivateKeyEntry`, not `isKeyEntry`, which is also true for secret keys. Reject at load a credential or key that parses but can never verify or be used (non-canonical encodings, unsupported parameters). [#37, #39, #61, #67, #79, #80, #87, #178, #186, #196]
- **Rejected requests change nothing.** A rejected MODE, CAP REQ, PASS or OPER leaves state exactly as it was, and the client gets the documented error. [#61, #79, #82, #87]
- **Who may act.** For every command that changes state, check membership, operator status and visibility against the spec, and test an outsider as well as a non-operator (outsiders could set the topic of a -t channel). [#202]
- **Counters and accounting.** Counts stay right across nickname changes, unregistered connections, failed setup and peaks (LUSERS), and byte counts stay right across dequeues and overflow (SendQ). [#63, #84]
- **Security.** Secrets never reach logs, error messages or reports, including nested YAML values and extension settings. Lockout trackers stay safe when full, when verification is slow and when operators share a name. A hidden address must resist recovery by trying every address: a plain hash of IPv4 addresses is enumerable, so use a keyed hash with a secret. Messages to other users, including rarely used commands such as WALLOPS, use the host from `PresentedIdentity`. [#37, #70, #82, #237, #238]
- **Documented commands don't leak secrets.** A command in the docs that takes a password or key neither echoes it nor stores it in shell or REPL history (for example, JShell reads the password with `readPassword` into a variable under `/set feedback concise` or `silent`, and no bare expression yields the secret). [#169]
- **Dependency verification.** Key servers are disabled, so a new or updated dependency that isn't trusted yet fails `./gradlew build` locally. A signed dependency needs its key in `gradle/verification-keyring.keys`; an unsigned artifact, or one signed by a key under `<ignored-keys>`, needs a checksum entry instead. Both are added as AGENTS.md describes, not with a full `--write-verification-metadata` run. [#139, #140, #143]
- **Determinism.** Output does not depend on the JVM's locale or time zone (number formatting, date formatting). [#87]
- **Persistence of changes.** A reloaded value survives restart where the contract says it should, and cached file content notices edits. [#67, #87]
- **Public API compatibility.** Changing a public constructor or record breaks callers. Keep the old signature, or follow the constitution's breaking-change rule: give the migration path in the PR body. Since `v0.1.0`, a break also needs a version bump: the minor version while the major version is 0. [#39, #52, #63, #82, #83, #84, #87]
- **Tests that can pass while the code is wrong.** Assert content (exact params, fitted text, log lines, final state), not just reply codes or the absence of an exception. Before asserting that a line is absent, require the reply that proves the request was answered. Take expected values from an independent source, not just their pattern. Give paired records distinct values so a mix-up shows, and each scenario a fixture that really is in the state it names. Make concurrency tests prove that the overlap happened. Don't reuse a consumed stream. Drive the real handler, not a shortcut. Check that a test fails without the fix. Assert a message's source (prefix), not just its command and text, and vary one bound at a time, so another check can't cause the rejection. [#52, #59, #65, #81, #82, #87, #92, #94, #186, #202, #233, #237, #240]
- **Test reliability.** Tests have bounded waits and always clean up (no hang on a failed latch, no leaked connection). They don't depend on platform-specific exception messages, and ordinary tests don't run with load tests. To collect a notice on client B caused by client A, wait for A's command to finish first (PING/PONG on A), then run B's barrier. Don't rely on the order of two events that can get the same timestamp. [#39, #41, #59, #90, #141, #199, #240]
- **Docs and contracts.** Update `specs/` contracts, README and Javadoc in the same PR, and keep them consistent with each other and with the code. Claims match the implementation: an O(n·m) algorithm is not "linear time". Run examples use the tag the preceding pull or build creates, not another one. [#62, #67, #79, #80, #82, #83, #84, #91, #139]
  - **Operator docs state the limits, not just the happy path.** Name accepted formats and key types, what a rejected or partial reload keeps, retention and size caps, and every step an operator must type. [#161, #169, #170]

## What CodeRabbit keeps finding

Collected from #130–#134, the spec-016 stack. Most findings on spec PRs are about claims.

- **Completed tasks and claims match what was built.** When a task is marked `[X]`, re-read its text against the code and tests: class and method names, file permissions, entry points, and whether a case is covered in-process or in a container. Coverage maps, checklists and research notes claim only what was tested or measured. Don't write "no side effect" without a measured result. [#131, #134]
- **The spec documents agree with each other.** Spec, plan, tasks, data model and contracts state the same rule, range or label list in the same way, and an edge case matches the requirement it qualifies. A later fix to a merged feature updates its plan, tasks and data model too, and an earlier spec that a later one refines points to it, or is corrected (its data model included). When a spec departs from its issue's proposal, record the decision on the issue: bots compare with it. [#131, #132, #199, #202, #206, #207]
- **A stacked PR needs only what exists at its own level.** Every task's prerequisites exist in its own PR or one below it: no links to pages a later PR adds, and no check that can only run after the merge (for example `workflow_dispatch` before the workflow is on the default branch) (#160).
- **The published configuration matches the applied one.** When applying a reload can fail partway (for example, a file appender that won't start), define a retry or a rollback, so that what `current()` publishes and what is live can't diverge. A later reload with identical settings must retry. [#131, #132]
- **State changes arrive in order.** Listener callbacks for successive reloads run in publication order, or are serialised, so a slow listener can't apply an older configuration after a newer one. [#131]
- **Lifecycle windows.** Name and handle the in-between states:
  - a session registered before its writer is attached;
  - a connection accepted but not yet served;
  - a signal after the handler is installed but before the bind;
  - a `stop()` after a finished shutdown, which must not log a spurious WARN;
  - a counter updated on the success path that the `IOException` path must not lose.

  [#131, #133, #134]
- **Errors name their context.** Configuration and I/O errors keep the file path, including REHASH failures and notices fitted to the size limit. Recognise a file reference structurally, not by matching text in a message. [#132]
- **Deployment and CI.**
  - Mounted config and TLS files, and their directory, have documented minimal permissions that the container's user can traverse and read (CWE-732).
  - The build context keeps credentials out.
  - Image labels match the contract.
  - Publish jobs don't lose immutable tags when jobs queue, and moving tags move only after the smoke tests pass.
  - Platform claims cover only what is actually published.
  - Base images are pinned as `tag@digest`, so Dependabot can still read the tag.
  - Every key trusted in `gradle/verification-metadata.xml` is also in `gradle/verification-keyring.keys`. Prove it with a fresh Gradle home: the image build starts with an empty one.
  - A workflow lookup that fails or returns nothing fails the step. It never skips silently.
  - A checkout in a job that never pushes sets `persist-credentials: false`. Each write permission has a comment saying why.
  - The release version reaches every build stage, and the OCI label version matches the app version. The default build target (a plain `docker build .`) is the published default image.
  - A reported metric measures what the spec defines. SC-005 start-up was first measured from a different start point.
  - A path excluded from bot review (lockfiles, generated files) has a CI guard for what the bots no longer read. For the npm lockfile: every package resolves only from `https://registry.npmjs.org/`, has an integrity hash, and installs with `npm ci` (#160).
  - A lockfile guard binds each `resolved` URL to its path-derived package name and version, and rejects backslash or dot segments and `link:` entries. [#161]
  - Deploy jobs in a queued concurrency group retain pending runs (`queue: max` or equivalent), and freshness checks skip stale runs before and after queueing. [#161]
  - Link checkers classify URLs as browsers do: protocol-relative and same-origin absolute links, numeric character references and backslashes are normalized before path checks. [#161]
  - License flags on build-only dependencies that are never shipped are assessed in context; record the reasoning and respond to each finding when declining them. [#161]
  - Build-time Markdown rewrites follow the framework loader's slug and excluded-file rules, including underscore-prefixed files, and fail on a target the loader drops. [#161]
  - Release runs for the same tag don't overlap (one concurrency group per tag). Publish only after the JVM image passes its smoke test and is pushed, and verify that the tag still points to the commit that was built. The native image has its own smoke test and publish job. [#233]

  [#131, #134, #139, #141]
- **Tests prove what they claim.** A test that removes a resource first shows that something was written before the removal. Build test inputs before an `assertThatThrownBy` lambda (S5778). [#132]
