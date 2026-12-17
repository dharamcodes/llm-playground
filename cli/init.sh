# Native zsh/bash shell integration for llm-playground Resume CLI.
# Usage: source cli/init.sh [--url http://localhost:8080] [--user-id your-user]

if [[ -n "${ZSH_VERSION:-}" ]]; then
  _RESUME_CLI_DIR="$(cd "$(dirname "${(%):-%x}")" && pwd)"
else
  _RESUME_CLI_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
fi

_resume_cli_sync_env() {
  local tmp_env rc
  tmp_env="$(mktemp "${TMPDIR:-/tmp}/resume-cli-env.XXXXXX")"
  python3 "${_RESUME_CLI_DIR}/resume_cli.py" --export-env "${tmp_env}" "$@"
  rc=$?
  if [[ -f "${tmp_env}" ]]; then
    # shellcheck disable=SC1090
    source "${tmp_env}"
    rm -f "${tmp_env}"
  fi
  return "${rc}"
}

login() {
  _resume_cli_sync_env login "$@"
}

config() {
  _resume_cli_sync_env config "$@"
}

jd() {
  _resume_cli_sync_env jd "$@"
}

submit() {
  python3 "${_RESUME_CLI_DIR}/resume_cli.py" submit "$@"
}

show() {
  python3 "${_RESUME_CLI_DIR}/resume_cli.py" show "$@"
}

status() {
  python3 "${_RESUME_CLI_DIR}/resume_cli.py" status "$@"
}

list() {
  python3 "${_RESUME_CLI_DIR}/resume_cli.py" list "$@"
}

health() {
  python3 "${_RESUME_CLI_DIR}/resume_cli.py" health "$@"
}

rag-stats() {
  python3 "${_RESUME_CLI_DIR}/resume_cli.py" rag-stats "$@"
}

resume-help() {
  python3 "${_RESUME_CLI_DIR}/resume_cli.py" help
}

resume-logout() {
  unset RESUME_CLI_USER RESUME_CLI_URL RESUME_CLI_PROFILE RESUME_CLI_JD RESUME_CLI_JD_URL
  echo "Cleared RESUME_CLI_* environment variables from this terminal."
}

_resume_cli_bootstrap() {
  local init_url="" init_user="" skip_login=false
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --url)
        init_url="$2"
        shift 2
        ;;
      --user-id)
        init_user="$2"
        shift 2
        ;;
      --no-login)
        skip_login=true
        shift
        ;;
      *)
        shift
        ;;
    esac
  done

  if [[ -n "${init_url}" ]]; then
    export RESUME_CLI_URL="${init_url}"
  fi
  if [[ -n "${init_user}" ]]; then
    export RESUME_CLI_USER="${init_user}"
  fi

  if [[ "${skip_login}" != true ]]; then
    if [[ -n "${init_user}" ]]; then
      login --user-id "${init_user}"
    else
      login
    fi
  fi
}

_resume_cli_bootstrap "$@"
unset -f _resume_cli_bootstrap
