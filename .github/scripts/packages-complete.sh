#!/usr/bin/env bash
# Fails unless FOLDER holds, in a folder for each architecture, one .deb and one .rpm of every adapter, all of one
# version, and nothing else: asked before the first upload, so a version comes whole or not at all.
# usage: packages-complete.sh <folder> <architecture as Debian names it>... (from the repository's root)
set -euo pipefail
export LC_ALL=C

folder=$1
shift
[ $# -gt 0 ] || { echo "::error::packages-complete.sh names no architecture" >&2; exit 1; }
version=
expected=
for control in adapters/*/src/deb/control/control; do
    [ -f "$control" ] || { echo "::error::no adapter packages anything here" >&2; exit 1; }
    tool=${control#adapters/}
    name=porelo-ecosystem-${tool%%/*}
    for arch in "$@"; do
        case $arch in
            amd64) rpm=x86_64 ;;
            arm64) rpm=aarch64 ;;
            *) echo "::error::no .rpm architecture is known for '$arch'" >&2; exit 1 ;;
        esac
        # The version of the first package found; every other one is held to it.
        if [ -z "$version" ]; then
            for deb in "$folder/$arch/${name}"_*_"$arch.deb"; do
                version=${deb##*/"${name}"_}
                version=${version%_"$arch.deb"}
            done
        fi
        expected+="$folder/$arch/${name}_${version}_$arch.deb"$'\n'"$folder/$arch/$name-$version-1.$rpm.rpm"$'\n'
    done
done
built=$(find "$folder" ! -type d | sort)
expected=$(printf '%s' "$expected" | sort)
if ! diff <(echo "$expected") <(echo "$built"); then
    echo "::error::what the builds left (>) is not every adapter's packages of one version (<)" >&2
    exit 1
fi
echo "$built"
