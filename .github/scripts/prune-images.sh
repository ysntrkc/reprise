#!/usr/bin/env bash
# Deletes old versions of one container image, and never the one production runs.
#
# Every push to main publishes images, but a merge of documents or of the Android app alone skips
# the deploy. So the running version is not always among the newest, and a count cannot protect it.
# Kept are: the newest KEEP versions, `latest`, the last version deployed successfully, and any
# version a later deploy may have started before it failed.
#
# When the deployed version cannot be named or is not in the registry, it deletes nothing and fails.
#
# Environment: REPO (owner/name), IMAGE (api, web or mcp), KEEP, DRY_RUN (true only lists), and
# GH_TOKEN for `gh`, whose repository needs the Admin role on the package (Manage Actions access).
set -euo pipefail

: "${REPO:?}" "${IMAGE:?}" "${KEEP:?}"
dry_run=${DRY_RUN:-false}
package="users/${REPO%%/*}/packages/container/${REPO##*/}%2F${IMAGE}"

# Newest first by start time, not by creation: a rerun of an old deploy is a new release.
# The title carries the deployed commit (run-name in deploy.yml). The run's own head_sha is main's
# tip when the run started, which is a different commit if another merge landed meanwhile; it is
# only the fallback for runs older than that title.
runs=$(gh api "repos/${REPO}/actions/workflows/deploy.yml/runs?branch=main&per_page=100" | jq -r '
  .workflow_runs | sort_by(.run_started_at) | reverse | .[]
  | "\(.id) \((.display_title | capture("(?<sha>[0-9a-f]{40})").sha) // .head_sha)"')

deployed=
protected=()
while read -r run sha; do
  [ -n "${run}" ] || continue
  result=$(gh api "repos/${REPO}/actions/runs/${run}/jobs?per_page=100" \
    | jq -r '[.jobs[] | select(.name == "deploy") | .conclusion // "running"][0] // "skipped"')
  [ "${result}" != skipped ] || continue
  protected+=("${sha}")
  echo "protecting ${sha} (deploy ${result})"
  if [ "${result}" = success ]; then
    deployed=${sha}
    break
  fi
done <<<"${runs}"

if [ -z "${deployed}" ]; then
  echo "::error::No successful deploy found, so the running version is unknown. Nothing was deleted."
  exit 1
fi

versions=$(gh api --paginate "${package}/versions?per_page=100" | jq -s 'add // []')
if ! jq -e --arg sha "${deployed}" 'any(.[].metadata.container.tags[]; . == $sha)' \
  <<<"${versions}" >/dev/null; then
  echo "::error::${IMAGE} has no version tagged ${deployed}, which is deployed. Nothing was deleted."
  exit 1
fi

doomed=$(jq -r --argjson keep "${KEEP}" '
  ($ARGS.positional + ["latest"]) as $protected
  | sort_by(.created_at) | reverse | .[$keep:] | reverse | .[]
  | select(any(.metadata.container.tags[]; IN($protected[])) | not)
  | "\(.id) \(.created_at) \(.metadata.container.tags | join(","))"' \
  --args "${protected[@]}" <<<"${versions}")

count=0
while read -r id created tags; do
  [ -n "${id}" ] || continue
  if [ "${dry_run}" = true ]; then
    echo "would delete ${id} (${created}) ${tags}"
  else
    echo "deleting ${id} (${created}) ${tags}"
    gh api -X DELETE "${package}/versions/${id}"
  fi
  count=$((count + 1))
done <<<"${doomed}"

if [ "${dry_run}" = true ]; then verb="would delete"; else verb=deleted; fi
echo "${IMAGE}: ${verb} ${count} of $(jq length <<<"${versions}") versions"
