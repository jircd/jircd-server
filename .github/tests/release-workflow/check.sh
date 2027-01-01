#!/usr/bin/env bash
set -euo pipefail

test_dir=$(mktemp -d "${TMPDIR:-/tmp}/release-workflow-check.XXXXXX")
trap 'rm -rf "$test_dir"' EXIT
script_dir=$(cd "$(dirname "$0")" && pwd)
workflow="${1:-$script_dir/../../workflows/release.yml}"

for required_tool in ruby jq mktemp dirname basename mkdir rm grep cat; do
  if ! command -v "$required_tool" >/dev/null 2>&1; then
    printf 'Required test tool is missing: %s\n' "$required_tool" >&2
    exit 127
  fi
done

workflow=$(cd "$(dirname "$workflow")" && pwd)/$(basename "$workflow")
mkdir -p "$test_dir/work/jircd-server/build/distributions"
export PATH="$script_dir:$PATH"
export GITHUB_REPOSITORY=jircd/jircd-server GITHUB_SHA=sha-intended
export GH_CALLS="$test_dir/calls" GH_API_CALLS="$test_dir/api-calls"
export GH_FIXTURES="$script_dir/fixtures"

# Extract the actual workflow scripts and verify the job and concurrency contracts.
# shellcheck disable=SC2016
ruby -ryaml -e '
  workflow = YAML.load_file(ARGV[0])
  jobs = workflow["jobs"] || {}
  abort "release.yml has no release job: release assets cannot be created." unless jobs["release"]
  abort "release.yml has no publish-release job: the release would be public before its JVM image is pushed." unless jobs["publish-release"]
  abort "release.yml has no tag-latest job: the latest image tag would not be corrected." unless jobs["tag-latest"]
  release_steps = jobs["release"]["steps"] || []
  create_step = release_steps.find { |step| step["name"] == "Create GitHub release" }
  abort "release.yml has no Create GitHub release step: release assets cannot be attached." unless create_step && create_step["run"]
  publish_steps = jobs["publish-release"]["steps"] || []
  publish_step = publish_steps.find { |step| step["name"] == "Publish GitHub release" }
  abort "release.yml has no Publish GitHub release step: the draft cannot be published after the JVM image is pushed." unless publish_step && publish_step["run"]
  needs = ->(job) { value = workflow["jobs"][job]["needs"]; value.is_a?(Array) ? value : [value] }
  abort "publish-release needs mismatch" unless needs.call("publish-release") == ["publish-jvm"]
  abort "tag-latest needs mismatch" unless needs.call("tag-latest") == ["publish-release"]
  concurrency = workflow["concurrency"] || {}
  abort "workflow concurrency group mismatch" unless concurrency["group"] == "release-${{ github.ref }}"
  abort "workflow cancel-in-progress must be false" unless concurrency["cancel-in-progress"] == false
  File.write(ARGV[1], create_step["run"])
  File.write(ARGV[2], publish_step["run"])
' "$workflow" "$test_dir/create-release.sh" "$test_dir/publish-release.sh"

run_create() {
  local ref="$2"
  (
    cd "$test_dir/work"
    rm -f jircd-server/build/distributions/jircd-server*
    : > "jircd-server/build/distributions/jircd-server-${ref#v}.zip"
    : > "jircd-server/build/distributions/jircd-server-${ref#v}.tar"
    GH_SCENARIO="$1" GITHUB_REF_NAME="$ref" VERSION="${ref#v}" bash "$test_dir/create-release.sh"
  )
}

run_publish() {
  GH_SCENARIO="$1" GH_TAG_MODE="${3:-ok}" GITHUB_REF_NAME="$2" bash "$test_dir/publish-release.sh"
}

expect_failure_with_message() {
  local expected="$1" status
  shift
  if "$@" > "$test_dir/output" 2>&1; then
    printf 'Expected failure: %s\n' "$*" >&2
    exit 1
  else
    status=$?
  fi
  if ((status == 0)) || ! grep -Fq "$expected" "$test_dir/output"; then
    cat "$test_dir/output" >&2
    printf 'Expected nonzero exit and message: %s\n' "$expected" >&2
    exit 1
  fi
}

expect_call() {
  if ! grep -Fqx -- "$1" "$test_dir/calls"; then
    cat "$test_dir/calls" >&2
    printf 'Missing exact gh arguments: %s\n' "$1" >&2
    exit 1
  fi
}

expect_one_call() {
  local call_count=0 ignored_line
  while IFS= read -r ignored_line; do
    : "$ignored_line"
    call_count=$((call_count + 1))
  done < "$test_dir/calls"
  if ((call_count != 1)); then
    cat "$test_dir/calls" >&2
    printf 'Expected exactly one gh release call for %s, got %s\n' "$1" "$call_count" >&2
    exit 1
  fi
}

expect_api_call() {
  if ! grep -Fq -- "$1" "$test_dir/api-calls"; then
    cat "$test_dir/api-calls" >&2
    printf 'Missing gh api argument: %s\n' "$1" >&2
    exit 1
  fi
}

expect_no_release_calls() {
  if [[ -s "$test_dir/calls" ]]; then
    cat "$test_dir/calls" >&2
    printf 'Expected no gh release calls for %s\n' "$1" >&2
    exit 1
  fi
}

expect_no_cleanup_tag() {
  if grep -q -- '--cleanup-tag' "$test_dir/calls"; then
    cat "$test_dir/calls" >&2
    printf 'Expected draft cleanup without --cleanup-tag for %s\n' "$1" >&2
    exit 1
  fi
}

: > "$test_dir/calls"; : > "$test_dir/api-calls"
expect_failure_with_message 'A GitHub release already exists for v1.2.3' run_create create-draft v1.2.3
expect_no_release_calls 'duplicate draft'
: > "$test_dir/calls"
expect_failure_with_message 'A GitHub release already exists for v1.2.2' run_create create-published v1.2.2
expect_no_release_calls 'duplicate published release'
: > "$test_dir/calls"; : > "$test_dir/api-calls"
expect_failure_with_message 'A GitHub release already exists for v1.2.4' run_create create-paginated v1.2.4
expect_api_call '--paginate'
expect_no_release_calls 'paginated duplicate release'
: > "$test_dir/calls"; : > "$test_dir/api-calls"
expect_failure_with_message 'Could not list releases; refusing to create a draft.' run_create failed-list v1.2.6
expect_no_release_calls 'failed release listing'

: > "$test_dir/calls"
run_create create-success v1.2.6
expect_call 'release create v1.2.6 jircd-server/build/distributions/jircd-server-1.2.6.zip jircd-server/build/distributions/jircd-server.zip jircd-server/build/distributions/jircd-server-1.2.6.tar jircd-server/build/distributions/jircd-server.tar --title v1.2.6 --verify-tag --generate-notes --draft'
: > "$test_dir/calls"
run_create prerelease-success v1.2.6-beta.1
expect_call 'release create v1.2.6-beta.1 jircd-server/build/distributions/jircd-server-1.2.6-beta.1.zip jircd-server/build/distributions/jircd-server.zip jircd-server/build/distributions/jircd-server-1.2.6-beta.1.tar jircd-server/build/distributions/jircd-server.tar --title v1.2.6-beta.1 --verify-tag --generate-notes --draft --prerelease'
: > "$test_dir/calls"
expect_failure_with_message 'the partial draft was removed' run_create upload-failure v1.2.6
expect_call 'release delete v1.2.6 --yes --repo jircd/jircd-server'
expect_no_cleanup_tag 'successful partial-draft cleanup'
: > "$test_dir/calls"
expect_failure_with_message 'Check for a leftover draft for v1.2.6 and delete it before re-running.' run_create delete-failure v1.2.6
expect_call 'release delete v1.2.6 --yes --repo jircd/jircd-server'
expect_no_cleanup_tag 'failed partial-draft cleanup'

: > "$test_dir/calls"; : > "$test_dir/api-calls"
run_publish stable-newest v1.2.6
expect_call 'release edit v1.2.6 --draft=false --repo jircd/jircd-server --latest=true'
expect_api_call 'commits/tags/v1.2.6'
: > "$test_dir/calls"; : > "$test_dir/api-calls"
run_publish stable-older v1.2.3
expect_call 'release edit v1.2.3 --draft=false --repo jircd/jircd-server --latest=false'
expect_api_call '--paginate'
: > "$test_dir/calls"; : > "$test_dir/api-calls"
run_publish prerelease v1.2.6-beta.1
expect_call 'release edit v1.2.6-beta.1 --draft=false --repo jircd/jircd-server'
expect_api_call 'commits/tags/v1.2.6-beta.1'
: > "$test_dir/calls"; : > "$test_dir/api-calls"
expect_failure_with_message 'Could not list releases; the draft remains unpublished.' run_publish failed-list v1.2.6
expect_no_release_calls 'failed publish listing'
: > "$test_dir/calls"; : > "$test_dir/api-calls"
expect_failure_with_message 'Could not resolve v1.2.6; the draft remains unpublished.' run_publish stable-newest v1.2.6 missing
expect_no_release_calls 'missing tag'
: > "$test_dir/calls"; : > "$test_dir/api-calls"
expect_failure_with_message 'resolves to sha-other, not this run' run_publish stable-newest v1.2.6 moved
expect_no_release_calls 'moved tag'
: > "$test_dir/calls"
run_publish publish-rerun v1.2.6
expect_call 'release edit v1.2.6 --draft=false --repo jircd/jircd-server --latest=true'
expect_one_call 'published release rerun'

echo 'PASS: release workflow contract and shell cases'
