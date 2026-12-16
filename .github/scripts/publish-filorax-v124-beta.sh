#!/usr/bin/env bash
set -euo pipefail
repo=rayidkp/FiloraX-Player
tag=v1.24-beta
target=a96065b1ff2341355a20e0ea5291dd3f614cc72c
standard_run=49870986862
preview_run=49852588136
qa_run=49859647436
title='FiloraX Player Beta'
test "$GITHUB_REPOSITORY" = "$repo"
test "$GITHUB_REF_NAME" = release/filorax-v124-beta
test "$(git rev-parse HEAD)" = "$GITHUB_SHA"
test "$(gh api "repos/$repo/actions/runs/$standard_run" --jq .head_sha)" = "$target"
test "$(gh api "repos/$repo/actions/runs/$qa_run" --jq .head_sha)" = 8f503cc9ad0e51215332ce8b47e57ca5e158b6c9
test "$(gh api "repos/$repo/actions/runs/$qa_run" --jq .conclusion)" = success
test "$(git diff --name-only 8f503cc9ad0e51215332ce8b47e57ca5e158b6c9 "$target" | grep -Ev '^\.github/(workflows/beta-124-abi-packaging\.yml|release-notes/v1\.24-beta\.md)$' || true)" = ""
timeout 28m gh run watch "$standard_run" --repo "$repo" --exit-status --interval 20
test "$(gh api "repos/$repo/actions/runs/$standard_run" --jq .conclusion)" = success
test "$(gh api "repos/$repo/actions/runs/$preview_run" --jq .head_sha)" = bbc30330639774360fbbbb54e665fe598b87874e
test "$(gh api "repos/$repo/actions/runs/$preview_run" --jq .conclusion)" = success
mkdir -p release-dist preview-dist
get_asset() {
  gh api "repos/$repo/actions/runs/$1/artifacts" | jq -er --arg n "$2" '.artifacts | map(select(.name==$n and (.expired|not))) | if length==1 then .[0] else error("expected exactly one live artifact") end | [.id,.digest]|@tsv'
}
read -r id sha < <(get_asset "$standard_run" FiloraX-1.24-standard-verified-ABI-files)
[[ "$sha" =~ ^sha256:[0-9a-f]{64}$ ]]
gh api "repos/$repo/actions/artifacts/$id/zip" > "$RUNNER_TEMP/standard.zip"
printf '%s  %s\n' "${sha#sha256:}" "$RUNNER_TEMP/standard.zip" | sha256sum -c -
unzip -q "$RUNNER_TEMP/standard.zip" -d release-dist
(cd release-dist && sha256sum -c SHA256SUMS.txt && test "$(find . -maxdepth 1 -type f | wc -l)" = 7)
read -r id sha < <(get_asset "$preview_run" FiloraX-ARM64-RTMP-side-by-side-preview)
test "$id" = 17025202476
test "$sha" = sha256:a58fb64b8afb6ada81e74964fe69e063cd0fbc87c48e7acb10480f2868d85127
gh api "repos/$repo/actions/artifacts/$id/zip" > "$RUNNER_TEMP/preview.zip"
printf '%s  %s\n' "${sha#sha256:}" "$RUNNER_TEMP/preview.zip" | sha256sum -c -
unzip -q "$RUNNER_TEMP/preview.zip" -d preview-dist
(cd preview-dist && sha256sum -c SHA256SUMS.txt && test "$(find . -maxdepth 1 -type f | wc -l)" = 3)
cp preview-dist/FiloraX-1.24-RTMP-QA-arm64-v8a.apk release-dist/FiloraX-Player-1.24-Experimental-RTMP-arm64-v8a.apk
cp preview-dist/FiloraX-1.24-RTMP-QA-source.tar.gz release-dist/FiloraX-Player-1.24-Experimental-RTMP-source.tar.gz
(cd release-dist && sha256sum *.apk *.tar.gz > SHA256SUMS.txt && sha256sum -c SHA256SUMS.txt)
test "$(find release-dist -maxdepth 1 -type f | wc -l)" = 9
if ! gh release view "$tag" --repo "$repo" --json name >/dev/null 2>&1; then
  gh release create "$tag" --repo "$repo" --target "$target" --title "$title" --prerelease --draft \
    --notes-file .github/release-notes/v1.24-beta-public.md release-dist/*
fi
verify_assets() {
  local json="$1" file name bytes digest
  jq -e --arg title "$title" --arg target "$target" '.name==$title and .target_commitish==$target and .prerelease and (.assets|length)==9 and ([.assets[]|select(.name|endswith(".apk"))]|length)==6' <<< "$json" >/dev/null
  for file in release-dist/*; do
    name="$(basename "$file")"
    bytes="$(stat -c '%s' "$file")"
    digest="sha256:$(sha256sum "$file" | awk '{print $1}')"
    jq -e --arg n "$name" --arg d "$digest" --argjson size "$bytes" '[.assets[]|select(.name==$n and .digest==$d and .size==$size and .state=="uploaded")]|length==1' <<< "$json" >/dev/null
  done
}
releaseid="$(gh release view "$tag" --repo "$repo" --json databaseId --jq .databaseId)"
draft="$(gh api "repos/$repo/releases/$releaseid")"
verify_assets "$draft"
if jq -e .draft <<< "$draft" >/dev/null; then
  gh release edit "$tag" --repo "$repo" --draft=false --prerelease
fi
test "$(gh api "repos/$repo/git/ref/tags/$tag" --jq .object.sha)" = "$target"
published="$(gh api "repos/$repo/releases/tags/$tag")"
verify_assets "$published"
jq -e '.draft|not' <<< "$published" >/dev/null
jq -r .html_url <<< "$published"
