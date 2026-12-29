#!/usr/bin/env bash
# Reads text on stdin; fails if it carries a link to a Claude session.
# Used by .githooks/commit-msg and .github/workflows/pr-rules.yml.
# Exit status: 0 clean, 1 session link found, 2 the check itself failed.
set -uo pipefail

# The trailer only counts at the start of a line and with a value, and the URL only with a
# session id, so that prose about the rule passes.
pattern='^Claude-Session:[[:space:]]*[^[:space:]]|claude\.ai/code/session[_/-][[:alnum:]]'

status=0
# No grep -q: stopping early would break the pipe and, with pipefail, hide the match.
found=$(tr -d '\r' | LC_ALL=C grep -aiE "$pattern") || status=$?

case $status in
  0)
    echo "Session links are not allowed in commits or PR descriptions." >&2
    echo "Remove the Claude-Session: trailer or claude.ai session URL:" >&2
    # The prefix also stops GitHub Actions from reading the text as a workflow command.
    printf '%s\n' "$found" | sed 's/^/  > /' >&2
    exit 1
    ;;
  1) exit 0 ;;
  *)
    echo "check-session-links: could not check the text (grep exit $status)" >&2
    exit 2
    ;;
esac
