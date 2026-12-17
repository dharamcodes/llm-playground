#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
COMPOSE_FILE="${ROOT_DIR}/docker/docker-compose.yml"

ENV_FILE=""
AI_PROFILE="${AI_PROFILE:-google}"
WITH_OLLAMA=false
BUILD_FLAG="--build"
ACTION="up"

usage() {
  cat <<'EOF'
Usage: ./deploy.sh [options]

Deploys MongoDB, ChromaDB (:8000), MCP Coordinator (:8090), and the llm-playground API (:8080)
on Docker, loading secrets from secrets.env (or secret.env) and passing them as container env vars.

Options:
  --env-file <path>   Path to env file (default: ./secrets.env, fallback: ./secret.env)
  --profile <name>    Spring AI analysis profile: google | openai | ollama (default: google)
  --with-ollama       Also run containerized Ollama and pull the extraction model
  --no-build          Reuse existing local Docker image without rebuilding
  --down              Stop and remove the Docker Compose stack
  -h, --help          Show this help message
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --env-file)
      ENV_FILE="$2"
      shift 2
      ;;
    --profile)
      AI_PROFILE="$2"
      shift 2
      ;;
    --with-ollama)
      WITH_OLLAMA=true
      shift
      ;;
    --no-build)
      BUILD_FLAG=""
      shift
      ;;
    --down)
      ACTION="down"
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      usage
      exit 1
      ;;
  esac
done

# Locate Docker CLI (supports standard PATH and macOS Docker Desktop)
if ! command -v docker >/dev/null 2>&1; then
  if [[ -x "/Applications/Docker.app/Contents/Resources/bin/docker" ]]; then
    export PATH="/Applications/Docker.app/Contents/Resources/bin:${PATH}"
  else
    echo "Error: Docker CLI not found in PATH." >&2
    exit 1
  fi
fi

# Resolve secrets file (supports both secrets.env and secret.env)
if [[ -z "${ENV_FILE}" ]]; then
  if [[ -f "${ROOT_DIR}/secrets.env" ]]; then
    ENV_FILE="${ROOT_DIR}/secrets.env"
  elif [[ -f "${ROOT_DIR}/secret.env" ]]; then
    ENV_FILE="${ROOT_DIR}/secret.env"
  fi
fi

if [[ "${ACTION}" == "down" ]]; then
  echo "Stopping llm-playground Docker stack..."
  docker compose -f "${COMPOSE_FILE}" --profile app --profile ollama down
  echo "Stack stopped."
  exit 0
fi

# Read and export non-comment KEY=VALUE entries from env file without printing secret values
LOADED_KEYS=()
if [[ -n "${ENV_FILE}" ]]; then
  if [[ ! -f "${ENV_FILE}" ]]; then
    echo "Error: Specified env file not found: ${ENV_FILE}" >&2
    exit 1
  fi
  echo "Loading environment variables from: ${ENV_FILE}"
  while IFS= read -r raw_line || [[ -n "${raw_line}" ]]; do
    line="${raw_line%$'\r'}"
    # Trim leading/trailing whitespace
    line="${line#"${line%%[![:space:]]*}"}"
    line="${line%"${line##*[![:space:]]}"}"
    [[ -z "${line}" || "${line}" == \#* ]] && continue
    [[ "${line}" == export\ * ]] && line="${line#export }"
    if [[ "${line}" == *=* ]]; then
      key="${line%%=*}"
      val="${line#*=}"
      key="${key%"${key##*[![:space:]]}"}"
      val="${val#"${val%%[![:space:]]*}"}"
      # Strip matching single or double quotes
      if [[ "${val}" =~ ^\"(.*)\"$ ]]; then
        val="${BASH_REMATCH[1]}"
      elif [[ "${val}" =~ ^\'(.*)\'$ ]]; then
        val="${BASH_REMATCH[1]}"
      fi
      export "${key}=${val}"
      LOADED_KEYS+=("${key}")
    fi
  done < "${ENV_FILE}"
  echo "Exported ${#LOADED_KEYS[@]} variable(s): ${LOADED_KEYS[*]:-none}"
else
  echo "Warning: No secrets.env or secret.env found in ${ROOT_DIR}; continuing with current shell env."
fi

export AI_PROFILE

COMPOSE_ARGS=(-f "${COMPOSE_FILE}" --profile app)
if [[ -n "${ENV_FILE}" ]]; then
  COMPOSE_ARGS+=(--env-file "${ENV_FILE}")
fi

if [[ "${WITH_OLLAMA}" == true ]]; then
  export OLLAMA_BASE_URL="http://ollama:11434"
  COMPOSE_ARGS+=(--profile ollama)
else
  export OLLAMA_BASE_URL="${OLLAMA_BASE_URL:-http://host.docker.internal:11434}"
fi

# Build the Spring Boot fat JAR on the host (reuses warm Gradle cache, avoiding Docker VM network timeouts)
resolve_java27_home() {
  if [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/java" ]]; then
    if "${JAVA_HOME}/bin/java" -version 2>&1 | grep -q 'version "27\.'; then
      echo "${JAVA_HOME}"
      return 0
    fi
  fi
  local candidate
  for candidate in "${HOME}/.sdkman/candidates/java"/27*; do
    if [[ -x "${candidate}/bin/java" ]]; then
      echo "${candidate}"
      return 0
    fi
  done
  return 1
}

build_boot_jar() {
  local java27_home=""
  if java27_home="$(resolve_java27_home)"; then
    export JAVA_HOME="${java27_home}"
    export PATH="${JAVA_HOME}/bin:${PATH}"
  fi
  echo "Building application JAR on host (./gradlew bootJar -x test)..."
  (cd "${ROOT_DIR}" && ./gradlew bootJar -x test)
}

shopt -s nullglob
EXISTING_JARS=("${ROOT_DIR}"/build/libs/*-SNAPSHOT.jar)
shopt -u nullglob

if [[ -n "${BUILD_FLAG}" || ${#EXISTING_JARS[@]} -eq 0 ]]; then
  build_boot_jar
fi

shopt -s nullglob
BUILT_JARS=("${ROOT_DIR}"/build/libs/*-SNAPSHOT.jar)
shopt -u nullglob
if [[ ${#BUILT_JARS[@]} -eq 0 ]]; then
  echo "Error: No *-SNAPSHOT.jar found in ${ROOT_DIR}/build/libs after Gradle build." >&2
  exit 1
fi

echo "Deploying stack (profile=${AI_PROFILE}, ollama=${OLLAMA_BASE_URL})..."
if [[ -n "${BUILD_FLAG}" ]]; then
  docker compose "${COMPOSE_ARGS[@]}" up -d --build
else
  docker compose "${COMPOSE_ARGS[@]}" up -d
fi

if [[ "${WITH_OLLAMA}" == true ]]; then
  MODEL="${OLLAMA_EXTRACTION_MODEL:-gemma3:270m}"
  echo "Ensuring Ollama extraction model '${MODEL}' is pulled inside container..."
  docker exec llm-playground-ollama ollama pull "${MODEL}"
fi

wait_for_health() {
  local name="$1"
  local url="$2"
  local max_attempts=45
  echo -n "Waiting for ${name} (${url})..."
  for ((i = 1; i <= max_attempts; i++)); do
    if curl -sf "${url}" >/dev/null 2>&1; then
      echo " READY"
      return 0
    fi
    echo -n "."
    sleep 2
  done
  echo " TIMED OUT"
  echo "Check logs with: docker compose -f ${COMPOSE_FILE} logs ${name}" >&2
  return 1
}

wait_for_health "chromadb" "http://127.0.0.1:8000/api/v2/heartbeat"
wait_for_health "mcp-coordinator" "http://127.0.0.1:8090/actuator/health"
wait_for_health "app" "http://127.0.0.1:8080/actuator/health"

cat <<EOF

Deployment complete!
  - API Base URL:      http://localhost:8080
  - Swagger UI:        http://localhost:8080/swagger-ui.html
  - OpenAPI 3.1 Spec:  http://localhost:8080/api-docs/openapi.json
  - MCP Coordinator:   http://localhost:8090/mcp
  - ChromaDB (V2):     http://localhost:8000/api/v2/heartbeat
  - MongoDB:           mongodb://localhost:27017/llm_playground

Useful commands:
  - Follow logs:       docker compose -f docker/docker-compose.yml --profile app logs -f app
  - Run Bruno suite:   ./regression.sh
  - Stop stack:        ./deploy.sh --down
EOF
