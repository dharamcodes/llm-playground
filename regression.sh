#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_NAME="${1:-dev}"

if ! command -v bru >/dev/null 2>&1; then
  echo "Bruno CLI ('bru') is not installed. Install via: npm install -g @usebruno/cli" >&2
  exit 1
fi

cd "${ROOT_DIR}/bruno"
bru run regression-test -r --env "${ENV_NAME}" --sandbox developer
