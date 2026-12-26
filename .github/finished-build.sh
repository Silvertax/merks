#!/usr/bin/env bash
# For a release: fetches the files that were built and tested when its commit came to main, so that they are
# attached right away instead of after another build of ten minutes.
#
# Usage: .github/finished-build.sh COMMIT
# Puts merks.apk, merks-play.aab and merks-screen-search.zip into the current folder. Ends with an error, and
# without any of them, when there is no such build, or none any more: then everything has to be built.
set -euo pipefail

commit="$1"
repo="${GITHUB_REPOSITORY:-Silvertax/merks}"

# Only what was pushed to main of this repository, never the files of a pull request.
run="$(gh api "repos/$repo/actions/workflows/build.yml/runs?head_sha=$commit&branch=main&event=push&status=success&per_page=1" \
  --jq '.workflow_runs[0].id // empty')"
if [ -z "$run" ]; then
  echo "No finished build of $commit on main."
  exit 1
fi

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
for name in merks-apk merks-play merks-screen-search; do
  gh run download "$run" -R "$repo" -n "$name" -D "$work"
done
for file in merks.apk merks-play.aab merks-screen-search.zip; do
  if [ ! -s "$work/$file" ]; then
    echo "Build $run has no $file."
    exit 1
  fi
done
mv "$work/merks.apk" "$work/merks-play.aab" "$work/merks-screen-search.zip" .
echo "The files of build $run, made from the same commit."
