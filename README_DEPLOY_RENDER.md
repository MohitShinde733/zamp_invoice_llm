# Deploy to Render (Docker)

This repo includes a Render Blueprint (`render.yaml`) and a production `Dockerfile` for the multi-module Spring Boot app (`invoice_ingestion_service`).

## What gets deployed

- **Web service (Docker):** builds the Maven multi-module project and runs `invoice_ingestion_service`
- **Postgres:** Render managed Postgres (free plan in the blueprint)

## Deploy with Blueprint

1. Push this repo to GitHub/GitLab.
2. In Render, create a new **Blueprint** instance and point it to this repo.
3. Render will create:
   - `invoice-db` (Postgres)
   - `zamp-invoice-ingestion` (Docker web service)

## Required environment variables

Set in Render (or via `render.yaml` sync vars):

- `OPENROUTER_API_KEY` - required when `APP_LLM_ACTIVE=openrouter` (default)
- `DATABASE_URL` - auto-injected by Render when using the blueprint database binding

Optional:

- `APP_LLM_ACTIVE` (default: `openrouter`, options: `openrouter|gemini|opencode`)
- `OPENROUTER_MODEL` (default: `openai/gpt-4o-mini`)
- `OPENROUTER_BASE_URL` (default: `https://openrouter.ai/api`)
- `GEMINI_API_KEY` / `GEMINI_MODEL` (if using Gemini)
- `OPENCODE_BASE_URL` / `OPENCODE_PROVIDER_ID` / `OPENCODE_MODEL_ID` (if using OpenCode)

## Notes

- The container entrypoint (`scripts/docker-entrypoint.sh`) converts Render's `postgres://...` `DATABASE_URL` into a JDBC URL and exports `SPRING_DATASOURCE_*` variables expected by `application.yaml`.
- Health check: `GET /actuator/health`
- Local uploads are stored at `/app/uploads` inside the container (ephemeral on Render free instances). For durable storage, switch to an external object store (S3-compatible) in a follow-up.
- Logs go to stdout and also to `/app/logs/app.log` (rolling) inside the container.

## Local Docker run

```bash
docker compose up --build
# app: http://localhost:8080
# swagger: http://localhost:8080/swagger-ui/index.html
```

To run with OpenRouter:

```bash
OPENROUTER_API_KEY=your_key docker compose up --build
```
