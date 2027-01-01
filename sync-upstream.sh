#!/usr/bin/env bash
# Creates a sync branch from origin/upstream and merges upstream DH plus the DH core commit it pins.
# Push the branch afterwards and open a PR into `upstream`.
#
# Usage: ./sync-upstream.sh [dh branch or commit]    (default: main)
set -euo pipefail

die() {
    echo "error: $*" >&2
    exit 1
}

# A function, so bash has read everything before switching branches replaces or removes this file.
main() {
    local ref=${1:-main} dh core branch path
    export GIT_MERGE_AUTOEDIT=no

    cd "$(git rev-parse --show-toplevel)"
    [ -z "$(git status --porcelain --untracked-files=no)" ] || die "commit or stash your changes first"

    git remote get-url dh >/dev/null 2>&1 ||
        git remote add dh https://gitlab.com/distant-horizons-team/distant-horizons.git
    git remote get-url dh-core >/dev/null 2>&1 ||
        git remote add dh-core https://gitlab.com/distant-horizons-team/distant-horizons-core.git

    # No tags: pushing one of theirs to our repo would trigger a release.
    git fetch origin
    git fetch --no-tags dh
    git fetch --no-tags dh-core

    dh=$(git rev-parse --verify --quiet "refs/remotes/dh/$ref^{commit}") ||
        dh=$(git rev-parse --verify --quiet "$ref^{commit}") ||
        die "unknown DH branch or commit '$ref'"
    core=$(git rev-parse --verify --quiet "$dh:coreSubProjects") ||
        die "'$ref' pins no core commit, is it a DH commit?"
    git cat-file -e "$core^{commit}" 2>/dev/null || git fetch --no-tags dh-core "$core"

    branch=sync/dh-${dh:0:9}
    git switch --no-track -c "$branch" origin/upstream

    if ! git subtree merge --squash --prefix=dh "$dh"; then
        git rev-parse --verify --quiet MERGE_HEAD >/dev/null || die "merging DH failed"

        # If DH bumped core, their gitlink conflicts with our core files. Drop the gitlink.
        git ls-files -u -- 'dh/coreSubProjects~*' | cut -f2 | sort -u | while read -r path; do
            git update-index --force-remove "$path"
            [ ! -d "$path" ] || rmdir "$path"
        done

        [ -z "$(git ls-files -u)" ] || die "unexpected conflicts in DH. Resolve them and commit, then run:
  git subtree merge --squash --prefix=dh/coreSubProjects $core"
        git commit --no-edit
    fi

    git subtree merge --squash --prefix=dh/coreSubProjects "$core" ||
        die "merging core failed. If there are conflicts, resolve them and commit."

    echo
    echo "Done. Now push it and open a PR into 'upstream':"
    echo "  git push -u origin $branch"
    echo "Merge that PR with \"Create a merge commit\", never squash or rebase it!"
}

main "$@"
exit
