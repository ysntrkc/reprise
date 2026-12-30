#!/usr/bin/env bash
# Tests prune-images.sh against a stub `gh`: no network, no token, about a second.
# Run it by hand with `bash .github/scripts/prune-images.test.sh`; ci.yml's lint job runs it too.
set -uo pipefail

script="$(cd "$(dirname "$0")" && pwd)/prune-images.sh"
work=$(mktemp -d)
trap 'rm -rf "${work}"' EXIT
failures=0

mkdir "${work}/bin"
cat > "${work}/bin/gh" <<'STUB'
#!/usr/bin/env bash
# Answers from fixture files and records every DELETE. A missing fixture is an API failure.
args="$*"
case "${args}" in
  *DELETE*) echo "${args##*/}" >> "${FIXTURES}/deleted"; [ ! -e "${FIXTURES}/delete-fails" ] ;;
  */jobs*) run=${args#*/actions/runs/}; cat "${FIXTURES}/jobs-${run%%/*}.json" ;;
  */deploy.yml/runs*) cat "${FIXTURES}/runs.json" ;;
  */versions*) cat "${FIXTURES}/versions.json" ;;
  *) echo "unexpected gh call: ${args}" >&2; exit 1 ;;
esac
STUB
chmod +x "${work}/bin/gh"

sha() { printf '%040d' "$1"; }

# Ten versions, ids 1 (oldest) to 10 (newest), each tagged with sha <id>; 10 is also `latest`.
# Listed oldest first, so a pass that trusts the API's order instead of the dates is caught.
given_ten_versions() {
  export FIXTURES="${work}/$1"
  mkdir "${FIXTURES}"
  : > "${FIXTURES}/deleted"
  jq -n '[range(1; 11) | {id: ., created_at: "2026-12-\(. + 10)T00:00:00Z",
    metadata: {container: {tags: ([("0" * 40 + tostring)[-40:]] + if . == 10 then ["latest"] else [] end)}}}]' \
    > "${FIXTURES}/versions.json"
  echo '{"workflow_runs": []}' > "${FIXTURES}/runs.json"
}

# deploy_run <run id> <sha number> <deploy job conclusion> [display title]; later calls are newer.
deploy_run() {
  jq --argjson id "$1" --arg sha "$(sha "$2")" --arg title "${4:-Deploy}" '.workflow_runs += [{id: $id,
    head_sha: $sha, display_title: $title, run_started_at: "2026-12-\($id)T00:00:00Z"}]' \
    "${FIXTURES}/runs.json" > "${FIXTURES}/runs.tmp" && mv "${FIXTURES}/runs.tmp" "${FIXTURES}/runs.json"
  jq -n --arg c "$3" '{jobs: [{name: "changes", conclusion: "success"}, {name: "deploy", conclusion: $c}]}' \
    > "${FIXTURES}/jobs-$1.json"
}

prune() {
  PATH="${work}/bin:${PATH}" REPO=ysntrkc/reprise IMAGE=api KEEP=5 DRY_RUN="${DRY_RUN:-false}" \
    bash "${script}" > "${FIXTURES}/out" 2>&1
}

# expect <name> <exit: ok|fail> <deleted ids, sorted>
expect() {
  local status=ok deleted
  prune || status=fail
  deleted=$(sort -n "${FIXTURES}/deleted" | paste -sd' ' -)
  if [ "${status}" = "$2" ] && [ "${deleted}" = "$3" ]; then
    echo "ok   $1"
  else
    echo "FAIL $1: exit ${status} (want $2), deleted [${deleted}] (want [$3])"
    sed 's/^/     /' "${FIXTURES}/out"
    failures=$((failures + 1))
  fi
}

given_ten_versions newest
deploy_run 10 10 success
expect should_keepTheNewestFive_when_theNewestIsDeployed ok "1 2 3 4 5"

given_ten_versions skipped
deploy_run 10 2 success
deploy_run 11 9 skipped
deploy_run 12 10 skipped
expect should_keepTheDeployedVersion_when_laterMergesSkippedTheDeploy ok "1 3 4 5"

given_ten_versions failed
deploy_run 10 2 success
deploy_run 11 4 failure
expect should_keepBothVersions_when_theLastDeployFailedPartWay ok "1 3 5"

given_ten_versions title
deploy_run 10 9 success "Deploy $(sha 3)"
expect should_trustTheRunTitle_when_itNamesTheDeployedCommit ok "1 2 4 5"

given_ten_versions latest
deploy_run 10 10 success
jq '(.[] | select(.id == 10).metadata.container.tags) |= .[:1]
  | (.[] | select(.id == 1).metadata.container.tags) += ["latest"]' \
  "${FIXTURES}/versions.json" > "${FIXTURES}/v" && mv "${FIXTURES}/v" "${FIXTURES}/versions.json"
expect should_keepLatest_when_itIsAnOldVersion ok "2 3 4 5"

given_ten_versions missing
deploy_run 10 99 success
expect should_deleteNothing_when_theDeployedVersionIsNotInTheRegistry fail ""

given_ten_versions nodeploy
deploy_run 10 9 skipped
expect should_deleteNothing_when_noDeployCanBeFound fail ""

given_ten_versions apierror
rm "${FIXTURES}/runs.json"
expect should_deleteNothing_when_theDeployHistoryCannotBeRead fail ""

given_ten_versions deletefails
deploy_run 10 10 success
touch "${FIXTURES}/delete-fails"
expect should_fail_when_aDeleteIsRefused fail "1"

given_ten_versions dryrun
deploy_run 10 10 success
DRY_RUN=true expect should_deleteNothing_when_dryRun ok ""

exit "$((failures > 0))"
