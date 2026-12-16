#!/usr/bin/env bash
set -euo pipefail

repo=rayidkp/FiloraX-Player
tag=v1.23-beta
title="FiloraX Player Beta"
test "$GITHUB_REPOSITORY" = "$repo"
test "$GITHUB_REF_NAME" = filorax-beta-colors-v1.23
test "$(git rev-parse HEAD)" = "$GITHUB_SHA"
(cd abi-dist && sha256sum -c SHA256SUMS.txt)

if ! gh release view "$tag" --repo "$repo" --json name >/dev/null 2>&1; then
  gh release create "$tag" --repo "$repo" --target "$GITHUB_SHA" --title "$title" --prerelease --draft \
    --notes-file .github/release-notes/v1.23-beta.md \
    'abi-dist/FiloraX-Player-1.23-universal.apk#Universal (AIO) APK' \
    'abi-dist/FiloraX-Player-1.23-arm64-v8a.apk#ARM64 (arm64-v8a)' \
    'abi-dist/FiloraX-Player-1.23-armeabi-v7a.apk#32-bit ARM (armeabi-v7a)' \
    'abi-dist/FiloraX-Player-1.23-x86.apk#32-bit x86' \
    'abi-dist/FiloraX-Player-1.23-x86_64.apk#64-bit x86 (x86_64)' \
    'abi-dist/FiloraX-Player-1.23-source.tar.gz#Corresponding source' \
    'abi-dist/SHA256SUMS.txt#SHA-256 checksums'
fi
draft="$(gh release view "$tag" --repo "$repo" --json isDraft,name,isPrerelease,targetCommitish,assets)"
jq -e --arg title "$title" --arg commit "$GITHUB_SHA" '
    .name == $title and .targetCommitish == $commit and .isPrerelease and (.assets|length)==7
' <<< "$draft" >/dev/null
for file in abi-dist/*; do
  gh_name="$(basename "$file")"
  local_size="$(stat -c '%s' "$file")"
  remote_size="$(jq -r --arg n "$gh_name" '.assets[]|select(.name==$n)|.size' <<< "$draft")"
  test "$local_size" = "$remote_size"
done
if jq -e .isDraft <<< "$draft" >/dev/null; then
  gh release edit "$tag" --repo "$repo" --draft=false --prerelease
fi
test "$(gh api "repos/$repo/git/ref/tags/$tag" --jq .object.sha)" = "$GITHUB_SHA"
published="$(gh api "repos/$repo/releases/tags/$tag")"
jq -e --arg title "$title" '.name==$title and .prerelease and (.draft|not) and ([.assets[]|select(.name|endswith(".apk"))]|length)==5' <<< "$published" >/dev/null
for file in abi-dist/*; do
  gh_name="$(basename "$file")"
  local_digest="sha256:$(sha256sum "$file" | awk '{print $1}')"
  remote_digest="$(jq -r --arg n "$gh_name" '.assets[]|select(.name==$n)|.digest' <<< "$published")"
  test "$local_digest" = "$remote_digest"
done
jq -r .html_url <<< "$published"
