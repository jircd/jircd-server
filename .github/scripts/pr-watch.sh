#!/usr/bin/env bash
# Watches pull requests of the current repository with gh. Run with no arguments for usage.
set -euo pipefail

usage() {
  cat >&2 <<'USAGE'
Usage: pr-watch.sh merged <PR>
         Wait until the PR is merged (exit 0) or closed (exit 3).
       pr-watch.sh open-threads [days]
         List unresolved review threads on PRs merged in the last <days> days (default 14).
USAGE
  exit 2
}

die() {
  echo "pr-watch: $*" >&2
  exit 1
}

wait_for_merge() {
  local pr=$1 state failures=0
  while true; do
    state=$(gh pr view "$pr" --json state --jq .state) || state=
    case $state in
      MERGED)
        echo "PR #$pr merged"
        return 0
        ;;
      CLOSED)
        echo "PR #$pr closed without merging"
        return 3
        ;;
      OPEN) failures=0 ;;
      *)
        failures=$((failures + 1))
        echo "pr-watch: could not read the state of PR #$pr (failure $failures of 5)" >&2
        ((failures < 5)) || die "giving up on PR #$pr"
        ;;
    esac
    sleep 60
  done
}

open_threads() {
  local days=$1 since repo prs pr threads found=

  # BSD date (macOS) first, then GNU date.
  since=$(date -u -v-"${days}"d +%Y-%m-%d 2>/dev/null) \
    || since=$(date -u -d "$days days ago" +%Y-%m-%d) \
    || die "cannot compute the date $days days ago"
  repo=$(gh repo view --json nameWithOwner --jq .nameWithOwner) || die "cannot find the repository"

  # GitHub search returns at most 1000 results: fail rather than list only some of them.
  # shellcheck disable=SC2016 # $search and $endCursor are GraphQL variables
  prs=$(gh api graphql --paginate -f search="repo:$repo is:pr is:merged merged:>=$since" -f query='
    query($search: String!, $endCursor: String) {
      search(query: $search, type: ISSUE, first: 100, after: $endCursor) {
        issueCount
        pageInfo { hasNextPage endCursor }
        nodes { ... on PullRequest { number } }
      }
    }' --jq 'if .data.search.issueCount > 1000
             then error("more than 1000 merged PRs: use fewer days")
             else .data.search.nodes[].number end') || die "cannot list merged PRs"

  for pr in $prs; do
    # Comment text is written by others: control characters are removed before printing.
    # shellcheck disable=SC2016 # GraphQL variables
    threads=$(gh api graphql --paginate -f owner="${repo%/*}" -f name="${repo#*/}" -F number="$pr" -f query='
      query($owner: String!, $name: String!, $number: Int!, $endCursor: String) {
        repository(owner: $owner, name: $name) {
          pullRequest(number: $number) {
            number
            mergedAt
            reviewThreads(first: 100, after: $endCursor) {
              pageInfo { hasNextPage endCursor }
              nodes {
                isResolved
                path
                comments(first: 1) { nodes { author { login } createdAt body } }
              }
            }
          }
        }
      }' --jq '.data.repository.pullRequest as $pr
        | $pr.reviewThreads.nodes[]
        | select(.isResolved | not)
        | .path as $path
        | .comments.nodes[0]
        | [ "#\($pr.number)",
            $path,
            (.author.login // "unknown"),
            (if .createdAt > $pr.mergedAt then "after merge" else "before merge" end),
            ([.body | split("\n")[] | select(test("\\S"))][0] // "")
          ]
        | map(gsub("[\\x00-\\x1f\\x7f-\\x9f]"; " "))
        | join(" | ")') || die "cannot read the review threads of PR #$pr"
    if [[ -n $threads ]]; then
      printf '%s\n' "$threads"
      found=yes
    fi
  done

  [[ -n $found ]] || echo "none"
}

case ${1-} in
  merged)
    [[ $# -eq 2 && $2 =~ ^[1-9][0-9]*$ ]] || usage
    wait_for_merge "$2"
    ;;
  open-threads)
    [[ $# -le 2 && ${2-14} =~ ^[1-9][0-9]{0,3}$ ]] || usage
    open_threads "${2-14}"
    ;;
  *) usage ;;
esac
