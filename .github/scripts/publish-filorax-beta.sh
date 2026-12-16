#!/usr/bin/env bash
set -euo pipefail

repo=rayidkp/StreamPlayer
tag=v1.22-beta
test "$GITHUB_REPOSITORY" = "$repo"
test "$GITHUB_REF_NAME" = filorax-beta-v1.22
test "$(git rev-parse HEAD)" = "$GITHUB_SHA"
(cd beta-release && sha256sum -c SHA256SUMS.txt)

# Create privately first; existing public links stay up until the Beta is ready.
if ! gh release view "$tag" --repo "$repo" --json name >/dev/null 2>&1; then
  gh release create "$tag" --repo "$repo" --target "$GITHUB_SHA" --title Beta --prerelease --draft \
    --notes-file .github/release-notes/v1.22-beta.md \
    'beta-release/FiloraX-Player-1.22.apk#FiloraX Player APK' \
    'beta-release/FiloraX-Player-1.22-source.tar.gz#Corresponding source' \
    'beta-release/SHA256SUMS.txt#SHA-256 checksums'
fi
release="$(gh release view "$tag" --repo "$repo" --json name,isDraft,isPrerelease,tagName,targetCommitish,assets)"
jq -e --arg tag "$tag" --arg sha "$GITHUB_SHA" '
  .name == "Beta" and .tagName == $tag and .targetCommitish == $sha and .isPrerelease and
  ([.assets[].name] | sort) == ["FiloraX-Player-1.22-source.tar.gz", "FiloraX-Player-1.22.apk", "SHA256SUMS.txt"]
' <<< "$release" >/dev/null
for file in FiloraX-Player-1.22.apk FiloraX-Player-1.22-source.tar.gz SHA256SUMS.txt; do
  actual="$(stat -c '%s' "beta-release/$file")"
  expected="$(jq -r --arg file "$file" '.assets[] | select(.name == $file) | .size' <<< "$release")"
  test "$actual" = "$expected"
done
if jq -e .isDraft <<< "$release" >/dev/null; then
  gh release edit "$tag" --repo "$repo" --draft=false --prerelease
fi
gh release view "$tag" --repo "$repo" --json isDraft,isPrerelease,url \
  --jq 'select(.isPrerelease and (.isDraft|not)).url' | grep -F "/releases/tag/$tag"
test "$(gh api "repos/$repo/git/ref/tags/$tag" --jq .object.sha)" = "$GITHUB_SHA"
release_json="$(gh api "repos/$repo/releases/tags/$tag")"
for file in FiloraX-Player-1.22.apk FiloraX-Player-1.22-source.tar.gz SHA256SUMS.txt; do
  local_digest="sha256:$(sha256sum "beta-release/$file" | awk '{print $1}')"
  remote_digest="$(jq -r --arg file "$file" '.assets[] | select(.name == $file) | .digest // empty' <<< "$release_json")"
  test "$local_digest" = "$remote_digest"
done

# Scope: the seven previously published release listings in this repo.
# Keep their Git tags, source, and repository history unchanged.
while read -r id old_tag; do
  if ! record="$(gh api "repos/$repo/releases/$id" 2>/dev/null)"; then
    response="$(gh api -i "repos/$repo/releases/$id" 2>/dev/null || true)"
    if grep -Eq '^HTTP/[^ ]+ 404' <<< "$response"; then
      continue
    fi
    echo "Could not verify release $old_tag" >&2
    exit 1
  fi
  jq -e --arg old_tag "$old_tag" '.tag_name == $old_tag and (.draft | not)' <<< "$record" >/dev/null
  gh api --method DELETE "repos/$repo/releases/$id"
done <<'OLDER'
483627129 v1.5
483592452 v1.4
483527317 v1.3
483508527 v1.2.1
483459338 v1.2
483434532 v1.1
483405531 v1.0
OLDER

gh api --paginate "repos/$repo/releases?per_page=100" --jq '.[] | select(.draft | not) | .tag_name' \
  | diff -u <(printf '%s\n' "$tag") -
