#!/usr/bin/env bash
# Source this file from a project script. Parses KEY=value without eval/source,
# so command substitutions in .env are treated as plain text, never executed.
_AVALON_ENV_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
_AVALON_ENV_PATH="${AVALON_ENV_FILE:-$_AVALON_ENV_ROOT/.env}"

if [[ -f "$_AVALON_ENV_PATH" ]]; then
    _AVALON_ENV_LINE_NO=0
    while IFS= read -r _AVALON_ENV_LINE || [[ -n "$_AVALON_ENV_LINE" ]]; do
        ((_AVALON_ENV_LINE_NO+=1))
        _AVALON_ENV_LINE="${_AVALON_ENV_LINE%$'\r'}"
        [[ "$_AVALON_ENV_LINE" =~ ^[[:space:]]*$ ]] && continue
        [[ "$_AVALON_ENV_LINE" =~ ^[[:space:]]*# ]] && continue

        if [[ ! "$_AVALON_ENV_LINE" =~ ^[[:space:]]*(export[[:space:]]+)?([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
            printf '[Avalon env] Invalid .env syntax at line %s (%s).\n' "$_AVALON_ENV_LINE_NO" "$_AVALON_ENV_PATH" >&2
            return 1
        fi
        _AVALON_ENV_KEY="${BASH_REMATCH[2]}"
        _AVALON_ENV_VALUE="${BASH_REMATCH[3]}"
        case "$_AVALON_ENV_KEY" in
            OPENCODE_GO_API_KEY|OPENCODE_GO_*) ;;
            JUFLOW_API_KEY|JUFLOW_*) ;;
            GLM_API_KEY|GLM_MODEL|GLM_ENDPOINT|AVALON_*) ;;
            *)
                printf '[Avalon env] Unsupported variable at line %s: %s\n' "$_AVALON_ENV_LINE_NO" "$_AVALON_ENV_KEY" >&2
                return 1
                ;;
        esac

        # Trim outer whitespace. Quotes are delimiters only; values are never evaluated.
        _AVALON_ENV_VALUE="${_AVALON_ENV_VALUE#"${_AVALON_ENV_VALUE%%[![:space:]]*}"}"
        _AVALON_ENV_VALUE="${_AVALON_ENV_VALUE%"${_AVALON_ENV_VALUE##*[![:space:]]}"}"
        if [[ "$_AVALON_ENV_VALUE" == \"* ]]; then
            if [[ ${#_AVALON_ENV_VALUE} -lt 2 || "$_AVALON_ENV_VALUE" != *\" ]]; then
                printf '[Avalon env] Unclosed double quote at line %s.\n' "$_AVALON_ENV_LINE_NO" >&2
                return 1
            fi
            _AVALON_ENV_VALUE="${_AVALON_ENV_VALUE:1:${#_AVALON_ENV_VALUE}-2}"
        elif [[ "$_AVALON_ENV_VALUE" == \'* ]]; then
            if [[ ${#_AVALON_ENV_VALUE} -lt 2 || "$_AVALON_ENV_VALUE" != *\' ]]; then
                printf '[Avalon env] Unclosed single quote at line %s.\n' "$_AVALON_ENV_LINE_NO" >&2
                return 1
            fi
            _AVALON_ENV_VALUE="${_AVALON_ENV_VALUE:1:${#_AVALON_ENV_VALUE}-2}"
        else
            # Strip a trailing unquoted comment, but preserve # inside tokens.
            if [[ "$_AVALON_ENV_VALUE" == *" #"* ]]; then
                _AVALON_ENV_VALUE="${_AVALON_ENV_VALUE%% \#*}"
            fi
            _AVALON_ENV_VALUE="${_AVALON_ENV_VALUE%"${_AVALON_ENV_VALUE##*[![:space:]]}"}"
        fi

        # A non-empty value exported by the caller takes precedence over .env.
        # Empty inherited variables do not mask a valid local credential.
        if [[ -z "${!_AVALON_ENV_KEY:-}" ]]; then
            printf -v "$_AVALON_ENV_KEY" '%s' "$_AVALON_ENV_VALUE"
            export "$_AVALON_ENV_KEY"
        fi
    done < "$_AVALON_ENV_PATH"
    printf '[Avalon env] Loaded local settings from %s (values hidden).\n' "$_AVALON_ENV_PATH"
fi

unset _AVALON_ENV_ROOT _AVALON_ENV_PATH _AVALON_ENV_LINE_NO _AVALON_ENV_LINE
unset _AVALON_ENV_KEY _AVALON_ENV_VALUE
