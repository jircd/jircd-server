# Feature Specification: Start Without a Configuration File

**Feature Branch**: `019-start-without-config`

**Created**: 2026-12-25

**Status**: Draft

**Input**: Issue #213: "Start without a configuration file and read basic settings from environment variables"

## Clarifications

### Session 2026-12-25 (decided by the maintainer)

1. A path given explicitly (argument or `JIRCD_CONFIG`) that is missing, unreadable, a directory or invalid refuses startup, as before (FR-002). Falling back to defaults would hide the operator's mistake.
2. With no path given and no default file, the server starts with built-in defaults and warns, naming the path tried, the open listener and that it is plaintext. A default file that exists but is unreadable, a directory or invalid refuses startup (FR-003, FR-004, FR-006).
3. The container image stops passing the path as an argument and keeps `/etc/jircd/jircd.yaml` as its default. Folder present without the file: refuse (wrong mount). Folder absent: start with defaults and the warning (FR-005). What this cannot detect is listed under Assumptions.
4. Values of the variables (FR-011, FR-012). Reason: a silently ignored override is worse than a failed start, and a value pasted into the wrong variable may be a secret. One exception: the path in `JIRCD_CONFIG` is named by the existing file messages when the file cannot be used (FR-002). Rejected: treating an empty value as an error.
5. Precedence (FR-010); the only command-line setting today is the path. Docker's `--hostname` is not an override: it changes the machine name the built-in default comes from, so it ranks as a default. Rejected: file over environment.
6. Overrides on reload (FR-013). Reason: a reload must not undo what startup applied.
7. A loaded file stays required (FR-014). Reason: falling back would drop operator credentials and limits. Rejected: reloading to defaults.
8. A server started without a file picks one up on reload (FR-014). Reason: no restart for reloadable settings. Rejected: requiring a restart.
9. The port variable is `JIRCD_LISTEN_PORT`. Reason: Kubernetes sets `<SERVICE>_PORT=tcp://…` for services in the namespace, so a service named `jircd` would set `JIRCD_PORT` and stop the server. Rejected: `JIRCD_PORT` ignoring `tcp://` values.
10. The port variable against `listeners` (FR-009). Reason: silently ignoring or rewriting a listener surprises, and TLS listeners stay in the file. Rejected: ignoring it with a warning, or replacing the port of the only plaintext listener.
11. The default server name in a container stays `<container id>.local`; `JIRCD_SERVER_NAME` or `--hostname` sets another. Reason: one rule everywhere. Rejected: a fixed name set by the image, which as an environment variable would override files.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Start without writing a configuration file (Priority: P1)

An operator trying jircd runs the server, or the container image, without creating a configuration file and gets a working server, told plainly that it is open and unencrypted.

**Why this priority**: It removes the first failure a new user meets. It ships on its own.

**Independent Test**: Run the standalone distribution in an empty directory, and the image with nothing mounted; register a client on port 6667.

**Acceptance Scenarios**:

1. **Given** no path was given and the default file does not exist, **When** the server starts on a host, **Then** it listens on port 6667 and logs a warning naming the path it tried, the open listener and that it is plaintext.
2. **Given** the container image with nothing mounted at `/etc/jircd` and no path passed as the command, **When** it starts, **Then** the same happens.
3. **Given** the image with a folder mounted at `/etc/jircd` that holds no `jircd.yaml`, **When** it starts, **Then** it exits with status 1 naming `/etc/jircd/jircd.yaml`.
4. **Given** a path given as an argument that is missing, unreadable, a directory or invalid, **When** the server starts, **Then** it refuses, as today.
5. **Given** a default file that exists but is unreadable, a directory or invalid, **When** the server starts, **Then** it refuses.
6. **Given** a server running without a file, **When** a file is created at the default path and the server is reloaded, **Then** the file is applied as on any reload.
7. **Given** a server that has loaded a file, **When** the file is removed and the server is reloaded, **Then** the reload is rejected and the running configuration stays.

---

### User Story 2 - Change basic settings from the environment (Priority: P2)

An operator sets the server name, the listening port or the configuration path with environment variables, without editing or mounting a file.

**Why this priority**: Useful mainly in containers; depends on nothing in story 1 except where no file exists.

**Independent Test**: Start with only the variables set and check the server name in replies and the bound port; repeat with a file and check the variables win.

**Acceptance Scenarios**:

1. **Given** `JIRCD_SERVER_NAME` and a file with a different `serverName`, **When** the server starts or reloads, **Then** replies use the variable's value.
2. **Given** `JIRCD_LISTEN_PORT` and no `listeners` in the file, or no file, **When** the server starts, **Then** the default plaintext listener uses that port.
3. **Given** `JIRCD_LISTEN_PORT` and a file that defines `listeners`, **When** the server starts, **Then** it refuses, naming the variable and `listeners`.
4. **Given** `JIRCD_CONFIG` naming a file and no argument, **When** the server starts, **Then** that file is used; a missing one refuses startup.
5. **Given** an argument and `JIRCD_CONFIG`, **When** the server starts, **Then** the argument wins.
6. **Given** an invalid value in a variable, **When** the server starts, **Then** it refuses and the message names the variable and does not contain the value. A `JIRCD_CONFIG` path whose file cannot be used is named instead, as in scenario 4 (FR-011).

### Edge Cases

- A variable set to the empty string counts as not set (Compose substitutes empty strings for undefined variables).
- The default path, or the image's configuration folder, is a symbolic link to nothing: it exists, so the server refuses.
- The server cannot tell whether the default path exists (a parent is not searchable): it refuses.
- `JIRCD_LISTEN_PORT` names a port that is in use or that the server may not bind: the existing bind failure.
- A file is invalid in a setting that a variable overrides: the file is still refused.
- A reload adds `listeners` to the file while `JIRCD_LISTEN_PORT` is set: the reload is rejected.

## Requirements *(mandatory)*

### Functional Requirements

**Configuration path**

- **FR-001**: The path is the command-line argument, else `JIRCD_CONFIG`, else the default: `jircd.yaml` in the working directory, or `/etc/jircd/jircd.yaml` in the container image. An argument or `JIRCD_CONFIG` is "given"; `JIRCD_CONFIG` belongs to story 2.
- **FR-002**: A given path that is missing, unreadable, a directory or invalid MUST refuse startup, with the existing messages.
- **FR-003**: When no path is given and nothing exists at the default path, the server MUST start with built-in defaults, except as FR-005 says.
- **FR-004**: When something exists at the default path, or the server cannot tell, it MUST be read as a given path would be.
- **FR-005**: In the container image, when no path is given, the default file is absent and its folder exists, startup MUST be refused.
- **FR-006**: A server running without a file MUST log, at startup and after each applied reload that found none, a warning naming the path tried, the plaintext listener's port and that it is unencrypted.
- **FR-007**: A container command that names a path, including `/etc/jircd/jircd.yaml`, MUST behave as before.

**Environment variables**

- **FR-008**: `JIRCD_SERVER_NAME` overrides `serverName`. It MUST contain a `.`, hold no whitespace or control characters, not start with `:`, and fit the reply-size limits that apply to `serverName`.
- **FR-009**: `JIRCD_LISTEN_PORT` sets the port of the default plaintext listener: decimal digits, 0 to 65535 as for a listener `port`. With `listeners` defined in the file it MUST be rejected; an empty or null `listeners` defines none, so the variable applies.
- **FR-010**: Precedence, lowest to highest: built-in defaults, file, environment, command line.
- **FR-011**: An invalid value MUST refuse startup (or reject the reload) with a message naming the variable and the rule, without the value. A `JIRCD_CONFIG` that is a path but whose file is missing, unreadable, a directory or invalid is refused by FR-002 instead, whose messages name the path.
- **FR-012**: An empty value means not set, for all three variables.
- **FR-013**: Overrides MUST apply on SIGHUP and `REHASH` exactly as at startup.

**Reload**

- **FR-014**: A reload reads the same path as startup, under the same rules (FR-003 to FR-005) until a file has been loaded. From then on the file is required.
- **FR-015**: Listener and `serverName` changes keep needing a restart, including those from a file that appeared after startup.

**Documentation**

- **FR-016**: The README, the administrator guide and the container contract MUST describe the default start, the variables, and the mistakes that are not detected (see Assumptions).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: With only a container runtime, one `docker run` command with a published port and no files gives a server that accepts registration.
- **SC-002**: Every case in FR-002 and FR-005 still exits with status 1 and names the path.
- **SC-003**: A deployment that works today needs no change, unless it relies on running the image with nothing mounted failing.
- **SC-004**: Server name and default port can be set on a container with no mounted file.

## Assumptions

- Undetected by design when no path is given, because nothing exists at `/etc/jircd`: no mount at all, a mistyped mount target, and a manifest that lost its volume. Each starts an open plaintext server with the warning.
- Built-in defaults have no operator credentials and no optional capabilities or extensions.
- Out of scope: lists, TLS listeners, `administratorCredentials`, and a variable for every setting. Settings keys and their file validation do not change.
- The project is unreleased, so the change in the image's behaviour needs no version bump.
- Amends spec 016 FR-002, FR-010, User Story 1 scenario 3, its container contract and quickstart. The edits are tasks of this feature.
