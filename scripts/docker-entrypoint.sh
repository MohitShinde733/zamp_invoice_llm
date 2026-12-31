#!/usr/bin/env bash
# Container entrypoint. Render (and Neon/Supabase) hand out connection strings like
#   postgres://user:pass@host:5432/db?sslmode=require
# but the JDBC driver expects jdbc:postgresql://host:5432/db with separate credentials.
set -euo pipefail

url="${DATABASE_URL:-${SPRING_DATASOURCE_URL:-}}"
if [[ "$url" =~ ^postgres(ql)?:// ]]; then
  rest="${url#*://}"
  if [[ "$rest" == *@* ]]; then
    creds="${rest%@*}"
    rest="${rest##*@}"
    user="${creds%%:*}"
    pass=""
    [[ "$creds" == *:* ]] && pass="${creds#*:}"
    export SPRING_DATASOURCE_USERNAME="${SPRING_DATASOURCE_USERNAME:-$user}"
    export SPRING_DATASOURCE_PASSWORD="${SPRING_DATASOURCE_PASSWORD:-$pass}"
  fi
  jdbc_url="jdbc:postgresql://${rest}"
  export SPRING_DATASOURCE_URL="$jdbc_url"
  export DATABASE_URL="$jdbc_url"
fi

# Render sets PORT; Spring Boot reads server.port=${PORT:8080} from application.yaml.
export PORT="${PORT:-8080}"

if [ -z "${OPENROUTER_API_KEY:-}" ] && [ "${APP_LLM_ACTIVE:-openrouter}" = "openrouter" ]; then
  echo "WARNING: OPENROUTER_API_KEY is not set (APP_LLM_ACTIVE=openrouter). LLM extraction will fail until a key is provided." >&2
fi

exec java -jar /app/app.jar "$@"
