#!/usr/bin/env bash
# Artifactory over its REST interface with curl alone, sourced by the Build's publish steps: no downloaded tool runs
# beside the token, which reaches curl on standard input, never a file or a command line. Needs bash, under set -e.

# shellcheck source=../actions/porelo-fetch/pinned.sh
. "${BASH_SOURCE[0]%/*}/../actions/porelo-fetch/pinned.sh" || return 1

# art_ask ANSWER ARGS...: asks by curl into the file ANSWER, tried again by the rule of pinned_retry while there is no
# answer, a 5xx or a 429. Any other answer, a 404 too, is the caller's to judge: its code is in ANSWER.status. With
# ART_TOKEN=1 the request carries the token.
art_ask() {
    local answer=$1
    shift
    rm -f "$answer" "$answer.status"
    # A statement of its own, never a condition: pinned_retry asks for that of a function.
    pinned_retry --attempt "${ART_ATTEMPT:-150}" "Artifactory" art_attempt "$answer" "$@"
}

# One attempt; the header is printed anew each time, since a standard input is spent after the first.
art_attempt() {
    local answer=$1 code
    shift
    code="$(art_header | curl -sS --proto =https --proto-redir =https --connect-timeout 30 --speed-limit 1024 \
        --speed-time 60 -K - -o "$answer" -w '%{http_code}' "$@")"
    printf '%s' "$code" >"$answer.status"
    case $code in
        5?? | 429 | 000)
            echo "::warning::Artifactory answered $code: $(head -c 300 "$answer" 2>/dev/null)" >&2
            return 1
            ;;
    esac
}

art_header() {
    [ "${ART_TOKEN:-}" != 1 ] || printf 'header = "Authorization: Bearer %s"\n' "$JF_ACCESS_TOKEN"
}
